-- CertifiedUserRepository_qualification_all_perf.sql
-- Reference mirror of CertifiedUserRepository.findGroupCertificationsForSection (wired 2026-07-01).
-- Section-driven hierarchical certification view (the service groups the flat rows by (gmp, function)).
-- isCertified = the user has a passing, signed-off result for EVERY required form of that
--   (gmp, function) -- set containment via anti-join (user_incomplete), NOT a passed-count compare.
--   Required forms per (gmp, function) are the section's forms confirmed as ACTIVE exam forms in
--   EPMM_PM_CERTIFY_EXAM_CFG (IS_EXAM_FORM = 'Y'); a user is certified only if none are missing.
-- One row per (user, gmp, function) (no per-form duplicates), emitted 1/0 -> mapped to Boolean projection.
-- The EPMM_PM_CERTIFY_CERTIFIED_USER override UNION branch was intentionally DROPPED (table unknown to app).
-- ❓CONFIRM against real Oracle (no DDL in repo): EPMS_PMS_GMP_EQP.EQP_ID; EPMM_TM_TOOL_INFO;
--   IS_EXAM_FORM = 'Y' vs 1; PART_USER referenced unqualified (vs part.part_user); the PART_USER.SECT_NAME join.
WITH sect_eqp_gmp AS (
    SELECT /*+ MATERIALIZE */ DISTINCT
           p.SECT_ID, p.EQP_ID, p.FAB_GROUP, e.GMP_ENV_ID, e.GMP_TYPE_NAME
      FROM PART_EQP p
      INNER JOIN EPMS_FAB_CIM_MAP         cim ON p.FAB_GROUP     = cim.FAB_GROUP
      INNER JOIN EPMS_FAB_CIM_GMP_ENV_MAP m   ON cim.FAB_CIM_ENV = m.FAB_CIM_ENV
      INNER JOIN EPMS_PMS_GMP_EQP         e   ON m.GMP_ENV_ID    = e.GMP_ENV_ID
                                            AND p.EQP_ID         = e.EQP_ID
     WHERE p.SECT_ID = :sectId
),
Target_GMP_Types AS (
    SELECT DISTINCT GMP_TYPE_NAME FROM sect_eqp_gmp
),
related_sects AS (
    SELECT DISTINCT s.SECT_ID, s.SECT_NAME
      FROM PART_EQP p
      INNER JOIN EPMS_FAB_CIM_MAP         cim ON p.FAB_GROUP     = cim.FAB_GROUP
      INNER JOIN EPMS_FAB_CIM_GMP_ENV_MAP m   ON cim.FAB_CIM_ENV = m.FAB_CIM_ENV
      INNER JOIN EPMS_PMS_GMP_EQP         e   ON m.GMP_ENV_ID    = e.GMP_ENV_ID
                                            AND p.EQP_ID         = e.EQP_ID
      INNER JOIN Target_GMP_Types         tgt ON e.GMP_TYPE_NAME = tgt.GMP_TYPE_NAME
      INNER JOIN PART_SECT                s   ON p.SECT_ID       = s.SECT_ID
),
all_users AS (
    SELECT /*+ MATERIALIZE */ DISTINCT
           u.TSMC_ACCT_NAME, u.EMPL_ID, u.EMPL_CHNS_NAME, u.SECT_NAME
      FROM PART_USER u
      INNER JOIN related_sects rs ON rs.SECT_NAME = u.SECT_NAME
),
CTE_GMP_FORMS AS (
    SELECT DISTINCT seg.GMP_TYPE_NAME, f.FORM_NO
      FROM sect_eqp_gmp seg
      INNER JOIN EPMM_PMITEM_CFG_GMP c ON c.GMP_TYPE_NAME = seg.GMP_TYPE_NAME
      INNER JOIN EPMM_PMITEM_TO_FORM f ON f.PM_ITEM_SEQ   = c.PM_ITEM_SEQ
      INNER JOIN EPMM_PM_ITEM        t ON t.PM_ITEM_SEQ   = f.PM_ITEM_SEQ
     WHERE t.STATUS_ID IN ('IT05','IT06')
       AND (:gmpTypeName IS NULL OR seg.GMP_TYPE_NAME = :gmpTypeName)
),
CTE_PRDCTY_FUNCTIONS AS (
    SELECT DISTINCT fo.PRDCTY_FUNCTION
      FROM sect_eqp_gmp seg
      INNER JOIN PART_SECT         s  ON s.SECT_ID       = seg.SECT_ID
      INNER JOIN EPMM_TM_TOOL_INFO fo ON fo.PAIR_TOOL_ID = seg.EQP_ID
                                     AND fo.EE_DEPT_NAME  = s.DEPT_SHORT_NAME
     WHERE fo.PRDCTY_FUNCTION IS NOT NULL
       AND (:gmpTypeName    IS NULL OR seg.GMP_TYPE_NAME  = :gmpTypeName)
       AND (:prdctyFunction IS NULL OR fo.PRDCTY_FUNCTION = :prdctyFunction)
),
required_forms AS (
    SELECT DISTINCT g.GMP_TYPE_NAME, pf.PRDCTY_FUNCTION, g.FORM_NO
      FROM CTE_GMP_FORMS g
      CROSS JOIN CTE_PRDCTY_FUNCTIONS pf
      INNER JOIN EPMM_PM_CERTIFY_EXAM_CFG ec
             ON ec.GMP_TYPE_NAME   = g.GMP_TYPE_NAME
            AND ec.PRDCTY_FUNCTION = pf.PRDCTY_FUNCTION
            AND ec.FORM_NO         = g.FORM_NO
     WHERE ec.IS_EXAM_FORM = 'Y'
       AND ec.STATUS       = 'ACTIVE'
),
required_gmp_functions AS (
    SELECT DISTINCT GMP_TYPE_NAME, PRDCTY_FUNCTION FROM required_forms
),
user_passed_forms AS (
    -- distinct required forms each in-scope user has actually passed and signed off
    SELECT DISTINCT res.GMP_TYPE_NAME, res.PRDCTY_FUNCTION, res.TSMC_ACCT_NAME, res.FORM_NO
      FROM EPMM_PM_CERTIFY_EXAM_RESULT res
      INNER JOIN required_forms rf
             ON rf.GMP_TYPE_NAME   = res.GMP_TYPE_NAME
            AND rf.PRDCTY_FUNCTION = res.PRDCTY_FUNCTION
            AND rf.FORM_NO         = res.FORM_NO
      INNER JOIN all_users au ON au.TSMC_ACCT_NAME = res.TSMC_ACCT_NAME
     WHERE res.SCORE >= 80 AND res.SIGN_OFF_STATUS = 'SIGNED'
),
user_incomplete AS (
    -- (user, gmp, function) MISSING at least one required form: a required form for which
    -- the user has no passing, signed-off result. Anti-join; DISTINCT collapses the missing
    -- forms so there is at most one row per (user, gmp, function).
    SELECT DISTINCT au.TSMC_ACCT_NAME, rf.GMP_TYPE_NAME, rf.PRDCTY_FUNCTION
      FROM all_users au
      CROSS JOIN required_forms rf
      LEFT JOIN user_passed_forms upf
             ON upf.TSMC_ACCT_NAME  = au.TSMC_ACCT_NAME
            AND upf.GMP_TYPE_NAME   = rf.GMP_TYPE_NAME
            AND upf.PRDCTY_FUNCTION = rf.PRDCTY_FUNCTION
            AND upf.FORM_NO         = rf.FORM_NO
     WHERE upf.TSMC_ACCT_NAME IS NULL
)
SELECT gf.GMP_TYPE_NAME                       AS gmpTypeName,
       gf.PRDCTY_FUNCTION                     AS prdctyFunction,
       u.EMPL_ID                              AS emplId,
       u.TSMC_ACCT_NAME                       AS tsmcAcctName,
       UTL_RAW.CAST_TO_RAW(u.EMPL_CHNS_NAME)  AS emplChnsName,
       -- certified = passed EVERY required form for this (gmp, function),
       -- i.e. the user is NOT in the incomplete (missing-a-form) set
       CASE WHEN ui.TSMC_ACCT_NAME IS NULL
            THEN 1 ELSE 0 END                 AS isCertified
  FROM all_users u
  CROSS JOIN required_gmp_functions gf
  LEFT JOIN user_incomplete ui
         ON ui.GMP_TYPE_NAME   = gf.GMP_TYPE_NAME
        AND ui.PRDCTY_FUNCTION = gf.PRDCTY_FUNCTION
        AND ui.TSMC_ACCT_NAME  = u.TSMC_ACCT_NAME
 ORDER BY gmpTypeName, prdctyFunction, tsmcAcctName
