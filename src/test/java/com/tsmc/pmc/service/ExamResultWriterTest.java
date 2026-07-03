package com.tsmc.pmc.service;

import com.tsmc.pmc.config.ExamProperties;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamResultWriterTest {

    @Mock ExamResultRepository repo;

    private ExamResultWriter writer() {
        return new ExamResultWriter(repo, new ExamProperties(80));
    }

    private ExamResultCreateRequest request(int score) {
        return new ExamResultCreateRequest("ALICE", "GMP01", "F-LITHO-01", "FORM-A1",
                score, Instant.now(), "ALICE");
    }

    @Test
    void scoreAtPassingThreshold_marksPending() {
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamResultEntity.class));
        ExamResultEntity saved = writer().saveResult(request(80));
        assertThat(saved.getSignOffStatus()).isEqualTo("PENDING");
    }

    @Test
    void scoreBelowPassingThreshold_marksNotRequired() {
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamResultEntity.class));
        ExamResultEntity saved = writer().saveResult(request(79));
        assertThat(saved.getSignOffStatus()).isEqualTo("NOT_REQUIRED");
    }
}
