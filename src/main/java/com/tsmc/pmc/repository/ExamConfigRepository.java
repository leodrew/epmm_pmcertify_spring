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
     * v15: catalog as flat list.
     * The catalog source is a representative CTE ??replace `catalog_src` with your
     * real upstream view (e.g. equipment-derived (GMP, FUNCTION, FORM_NO) tuples).
     *
     * v23 禮11.2: explicit fetch_size override = 500 for this large-result query.
     */
    @Query(nativeQuery = true, value = """
            WITH catalog_src AS (
                SELECT DISTINCT
                       eqp.gmp_type_name    AS gmp_type_name,
                       eqp.prdcty_function  AS prdcty_function,
                       form.form_no         AS form_no
                  FROM epmm_equipment       eqp
                  JOIN epmm_pm_form         form
                    ON form.gmp_type_name   = eqp.gmp_type_name
                   AND form.prdcty_function = eqp.prdcty_function
                 WHERE eqp.sect_id = :sectId
            )
            SELECT cs.gmp_type_name                      AS gmpTypeName,
                   cs.prdcty_function                    AS prdctyFunction,
                   cs.form_no                            AS formNo,
                   CASE WHEN cfg.form_no IS NOT NULL
                          AND cfg.status = 'ACTIVE'
                        THEN 'Y' ELSE 'N' END            AS configuredFlag
              FROM catalog_src cs
              LEFT JOIN epmm_pm_certify_exam_cfg cfg
                ON cfg.gmp_type_name    = cs.gmp_type_name
               AND cfg.prdcty_function  = cs.prdcty_function
               AND cfg.form_no          = cs.form_no
             ORDER BY cs.gmp_type_name, cs.prdcty_function, cs.form_no
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<AvailableExamFormView> findCatalogBySect(@Param("sectId") String sectId);
}