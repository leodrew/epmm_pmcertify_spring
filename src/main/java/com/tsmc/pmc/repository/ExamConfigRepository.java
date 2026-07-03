package com.tsmc.pmc.repository;

import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.entity.ExamConfigEntity.ExamConfigId;
import org.hibernate.annotations.QueryHints;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ExamConfigRepository extends JpaRepository<ExamConfigEntity, ExamConfigId> {

    @Query(value = """
            SELECT e
              FROM ExamConfigEntity e
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.formNo         = :formNo
            """)
    Optional<ExamConfigEntity> findByCompositeKey(@Param("gmp") String gmp,
                                                  @Param("func") String func,
                                                  @Param("formNo") String formNo);

    @Query(value = """
            SELECT e
              FROM ExamConfigEntity e
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.status         = 'ACTIVE'
            """)
    Page<ExamConfigEntity> findActiveInGroup(@Param("gmp") String gmp,
                                             @Param("func") String func,
                                             Pageable pageable);

    @Modifying
    @Query(value = """
            UPDATE ExamConfigEntity e
               SET e.status     = 'INACTIVE',
                   e.updateUser = :user,
                   e.updateTime = :now
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.formNo         = :formNo
            """)
    int softDelete(@Param("gmp") String gmp,
                   @Param("func") String func,
                   @Param("formNo") String formNo,
                   @Param("user") String user,
                   @Param("now") Instant now);

    /**
     * Flat catalog for the {@code ?sectId=} list mode: every (GMP, function, form) tuple derived
     * from the section's equipment, each tagged with configuredFlag ('Y'/'N') from
     * EPMM_PM_CERTIFY_EXAM_CFG. Maps to {@link AvailableExamFormView} by column alias; the service
     * turns configuredFlag into the boolean 'configured'.
     *
     * The section's equipment to GMP-env to GMP-type chain is materialized once (sect_eqp_gmp) and
     * reused by both derivation CTEs. fetch_size override = 500 for this large result (see below).
     *
     * Real TSMC table/column names (PART_EQP, EPMS_*, EPMM_PMITEM_*, EPMM_TM_TOOL_INFO,
     * EPMS_PMS_GMP_EQP.EQP_ID) are not verifiable against repo DDL; confirm on first run.
     * Reference: examConfigCataLog.sql at repo root.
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
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<AvailableExamFormView> findCatalogBySect(@Param("sectId") String sectId);
}