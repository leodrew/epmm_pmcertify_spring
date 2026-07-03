package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamResultEntity;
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
class ExamResultRepositoryJpaTest {

    @Autowired ExamResultRepository repo;
    @Autowired TestEntityManager em;

    private ExamResultEntity persist(String acct, String gmp, int score,
                                     String signOffStatus, Instant examTime) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(acct);
        e.setGmpTypeName(gmp);
        e.setPrdctyFunction("F1");
        e.setFormNo("A1");
        e.setScore(score);
        e.setExamTime(examTime);
        e.setSignOffStatus(signOffStatus);
        e.setUpdateUser("test");
        e.setUpdateTime(Instant.now());
        return em.persistAndFlush(e);
    }

    @Test
    void searchPaged_nullFilters_returnAll_newestFirst() {
        persist("ALICE", "GMP01", 90, "SIGNED", Instant.parse("2026-01-01T00:00:00Z"));
        persist("BOB", "GMP02", 70, "NOT_REQUIRED", Instant.parse("2026-02-01T00:00:00Z"));

        Page<ExamResultEntity> page = repo.searchPaged(null, null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent().get(0).getTsmcAcctName()).isEqualTo("BOB"); // examTime DESC
    }

    @Test
    void searchPaged_filtersByAccount() {
        persist("ALICE", "GMP01", 90, "SIGNED", Instant.now());
        persist("BOB", "GMP02", 70, "NOT_REQUIRED", Instant.now());

        Page<ExamResultEntity> page = repo.searchPaged("ALICE", null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getTsmcAcctName()).isEqualTo("ALICE");
    }

    @Test
    void countBySignOffStatus_counts() {
        persist("ALICE", "GMP01", 90, "PENDING", Instant.now());
        persist("BOB", "GMP01", 95, "PENDING", Instant.now());
        persist("CARL", "GMP01", 60, "NOT_REQUIRED", Instant.now());

        assertThat(repo.countBySignOffStatus("PENDING")).isEqualTo(2);
    }

    @Test
    void updateSignOffStatus_updatesRow() {
        ExamResultEntity e = persist("ALICE", "GMP01", 90, "PENDING", Instant.now());

        int affected = repo.updateSignOffStatus(e.getId(), "SIGNED", Instant.now());
        em.clear();

        assertThat(affected).isEqualTo(1);
        assertThat(repo.findById(e.getId()))
                .hasValueSatisfying(r -> assertThat(r.getSignOffStatus()).isEqualTo("SIGNED"));
    }
}
