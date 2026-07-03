package com.tsmc.pmc.repository;

import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.entity.ExamConfigEntity.ExamConfigId;
import org.hibernate.annotations.QueryHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Reuses ExamConfigEntity ID type for type discipline; CertifiedUserRepository
 * is read-only — no entity write paths. The mapping is via projection only.
 */
@Repository
public interface CertifiedUserRepository extends JpaRepository<ExamConfigEntity, ExamConfigId> {

    /**
     * Section-driven hierarchical certification view, flat output (the service groups by
     * (gmp, function)). emplChnsName is wrapped in UTL_RAW.CAST_TO_RAW so JDBC delivers raw MS950
     * bytes (the projection getter returns byte[]); the service decodes them.
     *
     * Performance form: the section's equipment to GMP-env to GMP-type map is materialized once
     * (sect_eqp_gmp) and reused; correlated lookups are expressed as joins.
     *
     * CTEs:
     *   sect_eqp_gmp         - the section's equipment with GMP env/type (materialized)
     *   Target_GMP_Types     - distinct GMP types of equipment in :sectId
     *   related_sects        - every section holding equipment of any of those GMP types
     *   all_users            - users in those sections (joined by PART_USER.SECT_NAME)
     *   CTE_GMP_FORMS        - (gmp, formNo) reachable from the section's equipment (active PM items)
     *   CTE_PRDCTY_FUNCTIONS - production functions from EPMM_TM_TOOL_INFO for those equipment
     *   required_forms         - configured ACTIVE exam forms for those (gmp, function, formNo)
     *   required_gmp_functions - distinct (gmp, function) pairs that have any required form
     *   user_passed_forms      - per (user, gmp, function) the required forms actually passed + signed off
     *   user_incomplete        - (user, gmp, function) missing at least one required form (anti-join)
     *
     * isCertified = the user has a passing, signed-off result for EVERY required form of that
     * (gmp, function) -- set containment expressed as an anti-join (absence from user_incomplete),
     * not a passed-count compare. Emitted as 1/0 and mapped to the projection's Boolean. One row per
     * (user, gmp, function) (no per-form duplicates).
     *
     * Real TSMC table/column names are not verifiable against repo DDL; the
     * EPMM_PM_CERTIFY_CERTIFIED_USER override branch in the reference SQL was intentionally dropped.
     * Reference: CertifiedUserRepository_qualification_all_perf.sql at repo root.
     */
    @Query(nativeQuery = true, value = """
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
                SELECT DISTINCT res.GMP_TYPE_NAME, res.PRDCTY_FUNCTION, res.TSMC_ACCT_NAME, res.FORM_NO
                  FROM EPMM_PM_CERTIFY_EXAM_RESULT res
                  INNER JOIN required_forms rf
                         ON rf.GMP_TYPE_NAME   = res.GMP_TYPE_NAME
                        AND rf.PRDCTY_FUNCTION = res.PRDCTY_FUNCTION
                        AND rf.FORM_NO         = res.FORM_NO
                  INNER JOIN all_users au ON au.TSMC_ACCT_NAME = res.TSMC_ACCT_NAME
                 WHERE res.SCORE >= :passingScore AND res.SIGN_OFF_STATUS = 'SIGNED'
            ),
            user_incomplete AS (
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
                   CASE WHEN ui.TSMC_ACCT_NAME IS NULL
                        THEN 1 ELSE 0 END                 AS isCertified
              FROM all_users u
              CROSS JOIN required_gmp_functions gf
              LEFT JOIN user_incomplete ui
                     ON ui.GMP_TYPE_NAME   = gf.GMP_TYPE_NAME
                    AND ui.PRDCTY_FUNCTION = gf.PRDCTY_FUNCTION
                    AND ui.TSMC_ACCT_NAME  = u.TSMC_ACCT_NAME
             ORDER BY gmpTypeName, prdctyFunction, tsmcAcctName
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<GroupUserCertificationView> findGroupCertificationsForSection(
            @Param("sectId") String sectId,
            @Param("gmpTypeName") String gmpTypeName,
            @Param("prdctyFunction") String prdctyFunction,
            @Param("passingScore") int passingScore);
}