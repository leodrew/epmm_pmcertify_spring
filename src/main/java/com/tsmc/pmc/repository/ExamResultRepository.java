package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamResultEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface ExamResultRepository extends JpaRepository<ExamResultEntity, Long> {

    @Query(value = """
            SELECT r
              FROM ExamResultEntity r
             WHERE (:acct IS NULL OR r.tsmcAcctName    = :acct)
               AND (:gmp  IS NULL OR r.gmpTypeName     = :gmp)
               AND (:func IS NULL OR r.prdctyFunction  = :func)
             ORDER BY r.examTime DESC
            """)
    Page<ExamResultEntity> searchPaged(@Param("acct") String acct,
                                       @Param("gmp") String gmp,
                                       @Param("func") String func,
                                       Pageable pageable);

    @Query(value = "SELECT COUNT(r) FROM ExamResultEntity r WHERE r.signOffStatus = :status")
    int countBySignOffStatus(@Param("status") String status);

    @Modifying
    @Query(value = """
            UPDATE ExamResultEntity r
               SET r.signOffStatus = :status,
                   r.updateTime    = :now
             WHERE r.id = :id
            """)
    int updateSignOffStatus(@Param("id") Long id,
                            @Param("status") String status,
                            @Param("now") Instant now);
}