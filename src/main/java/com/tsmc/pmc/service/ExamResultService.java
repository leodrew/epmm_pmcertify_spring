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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@Transactional(readOnly = true)
public class ExamResultService {

    private static final Logger log = LoggerFactory.getLogger(ExamResultService.class);
    private static final int PASSING_SCORE = 80;

    private final ExamResultRepository repo;
    private final SignOffClient signOffClient;
    private final ExamMetrics examMetrics;

    public ExamResultService(ExamResultRepository repo,
                             SignOffClient signOffClient,
                             ExamMetrics examMetrics) {
        this.repo = repo;
        this.signOffClient = signOffClient;
        this.examMetrics = examMetrics;
    }

    @Tracked
    public PageResponse<ExamResultDto> list(String acctName, String gmp, String func, Pageable pageable) {
        return PageResponse.of(repo.searchPaged(acctName, gmp, func, pageable).map(this::toDto));
    }

    @Tracked
    public ExamResultDto get(Long id) {
        return repo.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new BusinessException(
                        "ExamResultService.get.failed.: not found id=" + id));
    }

    /**
     * Submit -> save in own transaction -> attempt sign-off in caller thread, but
     * outside the transaction (so a slow/failed sign-off doesn't hold a DB connection).
     */
    @Tracked
    public ExamResultDto submit(ExamResultCreateRequest req) {
        ExamResultDto saved = saveResult(req);
        if (saved.score() >= PASSING_SCORE) {
            attemptSignOff(saved);
        }
        return saved;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected ExamResultDto saveResult(ExamResultCreateRequest req) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(req.tsmcAcctName());
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setScore(req.score());
        e.setExamTime(req.examTime() != null ? req.examTime() : Instant.now());
        e.setSignOffStatus(req.score() >= PASSING_SCORE ? "PENDING" : "NOT_REQUIRED");
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return toDto(repo.save(e));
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
                markSignOffStatus(saved.id(), "SIGNED");
            } else {
                examMetrics.signoffOutcome("failed");
                log.warn("Sign-off rejected for id={}: {}", saved.id(), resp.message());
            }
        } catch (Exception e) {
            examMetrics.signoffOutcome("failed");
            log.warn("Sign-off failed for id={}: {} ??reconcile will retry", saved.id(), e.getMessage());
            // Do NOT rethrow. The caller already has a successful save.
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void markSignOffStatus(Long id, String status) {
        repo.updateSignOffStatus(id, status, Instant.now());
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