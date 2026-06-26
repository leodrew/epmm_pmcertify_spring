package com.tsmc.pmc.service;

import com.tsmc.pmc.client.SignOffClient;
import com.tsmc.pmc.client.SignOffRequest;
import com.tsmc.pmc.client.SignOffResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.metrics.ExamMetrics;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamResultServiceTest {

    @Mock ExamResultRepository repo;
    @Mock ExamResultWriter writer;
    @Mock SignOffClient signOffClient;
    @Mock ExamMetrics examMetrics;

    private ExamResultService service() {
        return new ExamResultService(repo, writer, signOffClient, examMetrics);
    }

    private ExamResultEntity entity(Long id, int score, String signOffStatus) {
        ExamResultEntity e = new ExamResultEntity();
        e.setId(id);
        e.setScore(score);
        e.setSignOffStatus(signOffStatus);
        return e;
    }

    private ExamResultCreateRequest request(int score, String acct) {
        return new ExamResultCreateRequest(acct, "GMP01", "F-LITHO-01", "FORM-A1",
                score, Instant.now(), acct);
    }

    @Test
    void submit_passingScore_attemptsSignOffThroughWriter() {
        when(writer.saveResult(any())).thenReturn(entity(1L, 85, "PENDING"));
        when(signOffClient.requestSignOff(any(SignOffRequest.class)))
                .thenReturn(new SignOffResponse(true, "ok"));

        service().submit(request(85, "ALICE"));

        verify(writer).saveResult(any());
        verify(signOffClient).requestSignOff(any(SignOffRequest.class));
        verify(writer).markSignOffStatus(1L, "SIGNED");
    }

    @Test
    void submit_failingScore_skipsSignOff() {
        when(writer.saveResult(any())).thenReturn(entity(2L, 50, "NOT_REQUIRED"));

        service().submit(request(50, "BOB"));

        verify(writer).saveResult(any());
        verifyNoInteractions(signOffClient);
        verify(writer, never()).markSignOffStatus(anyLong(), anyString());
    }
}
