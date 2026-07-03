-- examConfigCataLog.sql  — reference mirror of ExamConfigRepository.findCatalogBySect (wired 2026-07-01).
-- Flat catalog for the ?sectId= list mode: every (GMP, function, form) tuple derived from the section's
-- equipment, tagged configuredFlag 'Y'/'N' from EPMM_PM_CERTIFY_EXAM_CFG. Maps to AvailableExamFormView.
-- Section-only: the optional gmp/function filters were dropped (that path is the paged findActiveInGroup).
-- ❓CONFIRM against real Oracle (no DDL in repo): EPMS_PMS_GMP_EQP.EQP_ID; tool-info table EPMM_TM_TOOL_INFO.
WITH sect_eqp_gmp AS (                               -- ⚡ build the section's eqp/GMP-type map ONCE
    SELECT /*+ MATERIALIZE */ DISTINCT
           p.SECT_ID, p.EQP_ID, p.FAB_GROUP, e.GMP_ENV_ID, e.GMP_TYPE_NAME
      FROM PART_EQP p
      INNER JOIN EPMS_FAB_CIM_MAP         cim ON p.FAB_GROUP     = cim.FAB_GROUP
      INNER JOIN EPMS_FAB_CIM_GMP_ENV_MAP m   ON cim.FAB_CIM_ENV = m.FAB_CIM_ENV
      INNER JOIN EPMS_PMS_GMP_EQP         e   ON m.GMP_ENV_ID    = e.GMP_ENV_ID
                                            AND p.EQP_ID         = e.EQP_ID
     WHERE p.SECT_ID = :sectId
),
CTE_GMP_FORMS AS (
    SELECT DISTINCT seg.GMP_TYPE_NAME, f.FORM_NO
      FROM sect_eqp_gmp seg
      INNER JOIN EPMM_PMITEM_CFG_GMP c ON c.GMP_TYPE_NAME = seg.GMP_TYPE_NAME
      INNER JOIN EPMM_PMITEM_TO_FORM f ON f.PM_ITEM_SEQ   = c.PM_ITEM_SEQ
      INNER JOIN EPMM_PM_ITEM        t ON t.PM_ITEM_SEQ   = f.PM_ITEM_SEQ
     WHERE t.STATUS_ID IN ('IT05','IT06')
),
CTE_PRDCTY_FUNCTIONS AS (
    SELECT DISTINCT NVL(fo.PRDCTY_FUNCTION, 'EMPTY_PRDCTYFUNCTION') AS PRDCTY_FUNCTION
      FROM sect_eqp_gmp seg
      INNER JOIN PART_SECT         s  ON s.SECT_ID       = seg.SECT_ID
      INNER JOIN EPMM_TM_TOOL_INFO fo ON fo.PAIR_TOOL_ID = seg.EQP_ID
                                     AND fo.EE_DEPT_NAME  = s.DEPT_SHORT_NAME
)
SELECT g.GMP_TYPE_NAME                                    AS gmpTypeName,
       pf.PRDCTY_FUNCTION                                 AS prdctyFunction,
       g.FORM_NO                                          AS formNo,
       CASE WHEN ec.FORM_NO IS NOT NULL AND ec.STATUS = 'ACTIVE'
            THEN 'Y' ELSE 'N' END                         AS configuredFlag
  FROM CTE_GMP_FORMS g
  CROSS JOIN CTE_PRDCTY_FUNCTIONS pf
  LEFT JOIN EPMM_PM_CERTIFY_EXAM_CFG ec
         ON ec.GMP_TYPE_NAME   = g.GMP_TYPE_NAME
        AND ec.PRDCTY_FUNCTION = pf.PRDCTY_FUNCTION
        AND ec.FORM_NO         = g.FORM_NO
 ORDER BY gmpTypeName, prdctyFunction, formNo
