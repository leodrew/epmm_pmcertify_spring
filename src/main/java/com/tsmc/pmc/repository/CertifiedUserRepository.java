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
     * v18 — section-driven hierarchical certification view, flat output.
     * v21 — emplChnsName wrapped in UTL_RAW.CAST_TO_RAW so JDBC delivers raw bytes
     *        (bypasses NLS conversion). The receiving projection's getter returns byte[].
     *
     * Caller is responsible for grouping by (gmp, function) — done in the service.
     *
     * The CTEs:
     *   gmp_type_names_cte — distinct GMP types of equipment in :sectId
     *   sect_ids_cte       — every section that contains equipment of any of those GMP types
     *   user_cte           — every user assigned to any equipment in any of those sections
     *   form_cte           — every (gmp,function,formNo) configured as ACTIVE in EPMM_PM_CERTIFY_EXAM_CFG
     *                        (filtered by optional :gmpTypeName / :prdctyFunction)
     *   certified_cte      — every (acct, gmp, function, formNo) with a passing exam result + sign-off
     *
     * The final SELECT joins users ? forms cartesian, LEFT JOINs certified, builds isCertified.
     */
    @Query(nativeQuery = true, value = """
            WITH gmp_type_names_cte AS (
                SELECT DISTINCT eqp.gmp_type_name AS gmp_type_name
                  FROM epmm_equipment eqp
                 WHERE eqp.sect_id = :sectId
            ),
            sect_ids_cte AS (
                SELECT DISTINCT eqp.sect_id AS sect_id
                  FROM epmm_equipment eqp
                  JOIN gmp_type_names_cte gtc
                    ON gtc.gmp_type_name = eqp.gmp_type_name
            ),
            user_cte AS (
                SELECT DISTINCT
                       u.empl_id         AS empl_id,
                       u.tsmc_acct_name  AS tsmc_acct_name,
                       u.empl_chns_name  AS empl_chns_name
                  FROM part.part_user u
                  JOIN epmm_user_section us ON us.tsmc_acct_name = u.tsmc_acct_name
                  JOIN sect_ids_cte sic     ON sic.sect_id = us.sect_id
            ),
            form_cte AS (
                SELECT cfg.gmp_type_name,
                       cfg.prdcty_function,
                       cfg.form_no
                  FROM epmm_pm_certify_exam_cfg cfg
                 WHERE cfg.status = 'ACTIVE'
                   AND cfg.gmp_type_name IN (SELECT gmp_type_name FROM gmp_type_names_cte)
                   AND (:gmpTypeName    IS NULL OR cfg.gmp_type_name    = :gmpTypeName)
                   AND (:prdctyFunction IS NULL OR cfg.prdcty_function  = :prdctyFunction)
            ),
            certified_cte AS (
                SELECT DISTINCT
                       r.tsmc_acct_name,
                       r.gmp_type_name,
                       r.prdcty_function,
                       r.form_no
                  FROM epmm_pm_certify_exam_result r
                 WHERE r.score >= 80
                   AND r.sign_off_status = 'SIGNED'
            )
            SELECT  fc.gmp_type_name                                        AS gmpTypeName,
                    fc.prdcty_function                                      AS prdctyFunction,
                    uc.empl_id                                              AS emplId,
                    uc.tsmc_acct_name                                       AS tsmcAcctName,
                    UTL_RAW.CAST_TO_RAW(uc.empl_chns_name)                  AS emplChnsName,
                    CASE WHEN cc.tsmc_acct_name IS NULL THEN 0 ELSE 1 END   AS isCertified
              FROM  user_cte uc
              CROSS JOIN form_cte fc
              LEFT JOIN certified_cte cc
                ON  cc.tsmc_acct_name   = uc.tsmc_acct_name
               AND  cc.gmp_type_name    = fc.gmp_type_name
               AND  cc.prdcty_function  = fc.prdcty_function
             ORDER BY fc.gmp_type_name, fc.prdcty_function, uc.tsmc_acct_name
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<GroupUserCertificationView> findGroupCertificationsForSection(
            @Param("sectId") String sectId,
            @Param("gmpTypeName") String gmpTypeName,
            @Param("prdctyFunction") String prdctyFunction);
}