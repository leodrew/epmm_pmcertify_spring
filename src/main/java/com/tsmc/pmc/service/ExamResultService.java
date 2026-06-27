package com.tsmc.pmc.service;

import com.tsmc.pmc.client.SignOffClient;
import com.tsmc.pmc.client.SignOffRequest;
import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.dto.exam.ExamResultDto;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.ExamMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExamResultService {

    private static final Logger log = LoggerFactory.getLogger(ExamResultService.class);

    private final ExamResultRepository repo;
    private final ExamResultWriter writer;
    private final SignOffClient signOffClient;
    private final ExamMetrics examMetrics;

    public ExamResultService(ExamResultRepository repo,
                             ExamResultWriter writer,
                             SignOffClient signOffClient,
                             ExamMetrics examMetrics) {
        this.repo = repo;
        this.writer = writer;
        this.signOffClient = signOffClient;
        this.examMetrics = examMetrics;
    }

    @Tracked
    @Transactional(readOnly = true)
    public PageResponse<ExamResultDto> list(String acctName, String gmp, String func, Pageable pageable) {
        return PageResponse.of(repo.searchPaged(acctName, gmp, func, pageable).map(this::toDto));
    }

    @Tracked
    @Transactional(readOnly = true)
    public ExamResultDto get(Long id) {
        return repo.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new BusinessException(
                        "ExamResultService.get.failed.: not found id=" + id));
    }

    /**
     * Orchestration only — intentionally NOT @Transactional, so no DB transaction is
     * held across the external sign-off call. The actual writes run in their own
     * REQUIRES_NEW transactions inside ExamResultWriter (reached through the proxy).
     * A failed sign-off does not roll back the saved result; it stays PENDING for the
     * hourly ReconcileService to retry.
     */
    @Tracked
    public ExamResultDto submit(ExamResultCreateRequest req) {
        ExamResultEntity savedEntity = writer.saveResult(req);
        ExamResultDto saved = toDto(savedEntity);
        if ("PENDING".equals(saved.signOffStatus())) {
            attemptSignOff(saved);
        }
        return saved;
    }

    private void attemptSignOff(ExamResultDto saved) {
        try {
            var resp = signOffClient.requestSignOff(new SignOffRequest(
                    saved.id(),
                    saved.tsmcAcctName(),
                    saved.gmpTypeName(),
                    saved.prdctyFunction(),
                    saved.formNo()));
            if (resp.success()) {
                examMetrics.signoffOutcome("success");
                writer.markSignOffStatus(saved.id(), "SIGNED");
            } else {
                examMetrics.signoffOutcome("failed");
                log.warn("Sign-off rejected for id={}: {}", saved.id(), resp.message());
            }
        } catch (Exception e) {
            examMetrics.signoffOutcome("failed");
            log.warn("Sign-off failed for id={}: {} — reconcile will retry", saved.id(), e.getMessage());
            // Do NOT rethrow. The caller already has a successful save.
        }
    }

    private ExamResultDto toDto(ExamResultEntity e) {
        return new ExamResultDto(
                e.getId(),
                e.getTsmcAcctName(),
                e.getGmpTypeName(),
                e.getPrdctyFunction(),
                e.getFormNo(),
                e.getScore(),
                e.getExamTime(),
                e.getSignOffStatus(),
                e.getUpdateUser(),
                e.getUpdateTime());
    }
}
