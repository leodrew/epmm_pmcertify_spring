package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamConfigEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class ExamConfigRepositoryJpaTest {

    @Autowired ExamConfigRepository repo;
    @Autowired TestEntityManager em;

    private ExamConfigEntity persist(String gmp, String func, String formNo, String status) {
        ExamConfigEntity e = new ExamConfigEntity();
        e.setGmpTypeName(gmp);
        e.setPrdctyFunction(func);
        e.setFormNo(formNo);
        e.setStatus(status);
        e.setIsExamForm(true);
        e.setUpdateUser("test");
        e.setUpdateTime(Instant.now());
        return em.persistAndFlush(e);
    }

    @Test
    void findByCompositeKey_presentAndAbsent() {
        persist("GMP01", "F1", "A1", "ACTIVE");
        assertThat(repo.findByCompositeKey("GMP01", "F1", "A1")).isPresent();
        assertThat(repo.findByCompositeKey("GMP01", "F1", "NOPE")).isEmpty();
    }

    @Test
    void findActiveInGroup_excludesInactive_andPages() {
        persist("GMP01", "F1", "A1", "ACTIVE");
        persist("GMP01", "F1", "A2", "ACTIVE");
        persist("GMP01", "F1", "A3", "INACTIVE");

        Page<ExamConfigEntity> page = repo.findActiveInGroup("GMP01", "F1", PageRequest.of(0, 1));
        assertThat(page.getTotalElements()).isEqualTo(2);   // INACTIVE excluded
        assertThat(page.getContent()).hasSize(1);            // page size respected
    }

    @Test
    void softDelete_setsInactive_andReportsAffectedRows() {
        persist("GMP01", "F1", "A1", "ACTIVE");

        int affected = repo.softDelete("GMP01", "F1", "A1", "bob", Instant.now());
        em.clear();   // @Modifying bypasses the persistence context — clear before re-reading

        assertThat(affected).isEqualTo(1);
        assertThat(repo.findByCompositeKey("GMP01", "F1", "A1"))
                .hasValueSatisfying(e -> {
                    assertThat(e.getStatus()).isEqualTo("INACTIVE");
                    assertThat(e.getUpdateUser()).isEqualTo("bob");
                });
    }
}
