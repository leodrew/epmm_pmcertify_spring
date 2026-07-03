-- examResultCatalog.sql  — NET-NEW per-examinee certification catalog (no repository counterpart yet)
-- Reviewed/fixed 2026-06-30. Structural bugs fixed; entity-authoritative names applied.
-- ⚠ BLOCKING CONFIRMS before this can run (no DDL in repo — verify against real Oracle):
--   1. Result table = EPMM_PM_CERTIFY_EXAM_RESULT (entity @Table; the file had EPMM_PM_CERTIFY_EXAM_RES).
--   2. Examinee column = TSMC_ACCT_NAME (entity column; the file had examinnee_user_acct — a non-existent name).
--   3. "Passed" = SCORE>=80 AND SIGN_OFF_STATUS='SIGNED' (entity has SCORE + SIGN_OFF_STATUS; NO STATUS column).
--   4. CertifiedExams reads PM_ORDER_NO, EQP_ID, FORM_SEQ, PM_ORDER_SEQ from the RESULT table, but
--      ExamResultEntity does NOT model these columns. CONFIRM they physically exist on the result table;
--      if not, CertifiedExams + the COALESCE(res...) logic must be redesigned (these live on the PM-order tables).
--   5. The original file's trailing UNION ALL had NO FROM (truncated). Reconstructed below as `FROM CertifiedExams`.
--   6. To actually use this you still need a projection/DTO + repository method + service + controller (net-new wiring).
-- ❓CONFIRM EPMS_PMS_GMP_EQP id column = EQP_ID; tool-info table = EPMM_TM_TOOL_INFO; PM-order table = EPMM_PM_ORDER.
WITH
CertifiedExams AS (
    SELECT exam.GMP_TYPE_NAME, exam.PRDCTY_FUNCTION, exam.FORM_NO,
           exam.PM_ORDER_NO, exam.EQP_ID, exam.FORM_SEQ, exam.PM_ORDER_SEQ,    -- ❓CONFIRM #4 (cols not on entity)
           'CERTIFIED' AS STATUS
    FROM EPMM_PM_CERTIFY_EXAM_RESULT exam                                      -- FIX: added alias + table name (#1)
    WHERE exam.SCORE >= 80 AND exam.SIGN_OFF_STATUS = 'SIGNED'                  -- FIX: was exam.STATUS='PASS' (#3)
      AND exam.TSMC_ACCT_NAME = :examineeAcct                                   -- FIX: was exam.examinnee_user_acct (#2)
      AND (:gmpTypeName    IS NULL OR exam.GMP_TYPE_NAME   = :gmpTypeName)      -- FIX: was seg.* undefined
      AND (:prdctyFunction IS NULL OR exam.PRDCTY_FUNCTION = :prdctyFunction)   -- FIX: was fo.* undefined
),
PmOrderDetails AS (
    SELECT o.PM_ORDER_SEQ, o.STATUS_ID, f.FORM_NO, o.EQP_ID, o.PM_ORDER_NO, f.FORM_SEQ,
           e.GMP_TYPE_NAME, tm.PRDCTY_FUNCTION
    FROM EPMM_PM_ORDER o                                                       -- FIX: was EPMM_PM_OEDER (typo)
    INNER JOIN PART_SECT               se ON o.SECT_NAME    = se.SECT_NAME
    INNER JOIN EPMM_PMORDER_FORM_VALUE fo ON o.PM_ORDER_SEQ = fo.PM_ORDER_SEQ
    INNER JOIN EPMM_FORM               f  ON fo.FORM_SEQ    = f.FORM_SEQ
    INNER JOIN EPMS_PMS_GMP_EQP        e  ON o.EQP_ID       = e.EQP_ID         -- FIX: was e.EQPID (cross-file disagreement)
    INNER JOIN EPMM_TM_TOOL_INFO       tm ON o.EQP_ID       = tm.PAIR_TOOL_ID
                                         AND se.DEPT_SHORT_NAME = tm.EE_DEPT_NAME  -- FIX: was fo.ee_dept_name (wrong alias; tm owns it)
    WHERE o.STATUS_ID IN ('OR01','OR02','OR03')
      AND se.SECT_ID = :sectId
),
CTE_GMP_FORMS AS (
    SELECT DISTINCT c.GMP_TYPE_NAME, f.FORM_NO
    FROM EPMM_PMITEM_CFG_GMP c
    INNER JOIN EPMS_PMS_GMP_EQP         e   ON c.GMP_TYPE_NAME = e.GMP_TYPE_NAME
    INNER JOIN EPMS_FAB_CIM_GMP_ENV_MAP m   ON e.GMP_ENV_ID    = m.GMP_ENV_ID
    INNER JOIN EPMS_FAB_CIM_MAP         cim ON m.FAB_CIM_ENV   = cim.FAB_CIM_ENV
    INNER JOIN PART_EQP                 p   ON cim.FAB_GROUP   = p.FAB_GROUP AND p.EQP_ID = e.EQP_ID
    INNER JOIN EPMM_PMITEM_TO_FORM      f   ON f.PM_ITEM_SEQ   = c.PM_ITEM_SEQ
    INNER JOIN EPMM_PM_ITEM             t   ON t.PM_ITEM_SEQ   = f.PM_ITEM_SEQ
    WHERE t.STATUS_ID IN ('IT05','IT06')
      AND (:gmpTypeName IS NULL OR c.GMP_TYPE_NAME = :gmpTypeName)             -- FIX: was seg.* undefined
      AND p.SECT_ID = :sectId
),
CTE_PRDCTY_FUNCTIONS AS (
    SELECT DISTINCT NVL(fo.PRDCTY_FUNCTION, 'EMPTY_PRDCTYFUNCTION') AS PRDCTY_FUNCTION
    FROM EPMM_PMITEM_CFG_GMP c
    INNER JOIN EPMS_PMS_GMP_EQP         e   ON c.GMP_TYPE_NAME = e.GMP_TYPE_NAME
    INNER JOIN EPMS_FAB_CIM_GMP_ENV_MAP m   ON e.GMP_ENV_ID    = m.GMP_ENV_ID
    INNER JOIN EPMS_FAB_CIM_MAP         cim ON m.FAB_CIM_ENV   = cim.FAB_CIM_ENV
    INNER JOIN PART_EQP                 p   ON cim.FAB_GROUP   = p.FAB_GROUP AND p.EQP_ID = e.EQP_ID
    INNER JOIN PART_SECT                s   ON p.SECT_ID       = s.SECT_ID
    INNER JOIN EPMM_TM_TOOL_INFO        fo  ON fo.PAIR_TOOL_ID = p.EQP_ID AND s.DEPT_SHORT_NAME = fo.EE_DEPT_NAME
    WHERE (:gmpTypeName    IS NULL OR e.GMP_TYPE_NAME    = :gmpTypeName)
      AND (:prdctyFunction IS NULL OR fo.PRDCTY_FUNCTION = :prdctyFunction)
      AND p.SECT_ID = :sectId
),
BASE_COMBINATIONS AS (
    SELECT g.GMP_TYPE_NAME, pf.PRDCTY_FUNCTION, g.FORM_NO,
           ec.IS_EXAM_FORM,                                                    -- FIX: expose for the IS_EXAM_FORM filter
           NVL(ec.STATUS,'INACTIVE') AS STATUS
    FROM CTE_GMP_FORMS g
    CROSS JOIN CTE_PRDCTY_FUNCTIONS pf
    LEFT JOIN EPMM_PM_CERTIFY_EXAM_CFG ec
           ON ec.GMP_TYPE_NAME   = g.GMP_TYPE_NAME
          AND ec.PRDCTY_FUNCTION = pf.PRDCTY_FUNCTION
          AND ec.FORM_NO         = g.FORM_NO
    -- FIX: removed redundant WHERE on undefined aliases e./fo.
),
CTE_RES_MAPPING AS (
    SELECT cg.GMP_TYPE_NAME, cg.PRDCTY_FUNCTION, cg.FORM_NO, pmd.PM_ORDER_NO, pmd.EQP_ID,
           COALESCE(res.PM_ORDER_SEQ, pmd.PM_ORDER_SEQ) AS PM_ORDER_SEQ,
           COALESCE(res.FORM_SEQ,     pmd.FORM_SEQ)     AS FORM_SEQ,
           CASE
             WHEN res.PM_ORDER_SEQ IS NOT NULL THEN 'CERTIFIED'
             WHEN pmd.PM_ORDER_SEQ IS NOT NULL THEN 'BEGIN_CERTIFIED'
             ELSE 'UNCERTIFIED'
           END AS STATUS
    FROM BASE_COMBINATIONS cg
    LEFT JOIN PmOrderDetails pmd
           ON cg.FORM_NO        = pmd.FORM_NO
          AND cg.GMP_TYPE_NAME  = pmd.GMP_TYPE_NAME
          AND cg.PRDCTY_FUNCTION = pmd.PRDCTY_FUNCTION
    LEFT JOIN EPMM_PM_CERTIFY_EXAM_RESULT res                                  -- FIX: table name (#1)
           ON cg.FORM_NO         = res.FORM_NO
          AND cg.GMP_TYPE_NAME   = res.GMP_TYPE_NAME                           -- FIX: was pmd.* (wrong correlation)
          AND cg.PRDCTY_FUNCTION = res.PRDCTY_FUNCTION                         -- FIX: was pmd.*
          AND res.TSMC_ACCT_NAME = :examineeAcct                              -- FIX: was res.examinnee_user_acct (#2)
          AND res.SCORE >= 80 AND res.SIGN_OFF_STATUS = 'SIGNED'              -- FIX: was res.status='PASS' (#3)
    WHERE cg.IS_EXAM_FORM = 'Y'                                              -- now resolvable; ❓CONFIRM Y/N vs 1/0 (Boolean entity)
      -- FIX: removed redundant WHERE on undefined aliases e./fo.
      AND NOT EXISTS (SELECT 1 FROM CertifiedExams ce
                       WHERE ce.GMP_TYPE_NAME   = cg.GMP_TYPE_NAME
                         AND ce.PRDCTY_FUNCTION = cg.PRDCTY_FUNCTION
                         AND ce.FORM_NO         = cg.FORM_NO)
)
SELECT GMP_TYPE_NAME, PRDCTY_FUNCTION, FORM_NO, PM_ORDER_NO, EQP_ID, PM_ORDER_SEQ, FORM_SEQ, STATUS
  FROM CTE_RES_MAPPING
UNION ALL
SELECT GMP_TYPE_NAME, PRDCTY_FUNCTION, FORM_NO, PM_ORDER_NO, EQP_ID, PM_ORDER_SEQ, FORM_SEQ, STATUS
  FROM CertifiedExams                          -- ⚠ RECONSTRUCTED FROM (#5); columns explicitly ordered to match branch 1
