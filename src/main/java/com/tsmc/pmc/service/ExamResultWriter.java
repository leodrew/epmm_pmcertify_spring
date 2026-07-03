package com.tsmc.pmc.service;

import com.tsmc.pmc.config.ExamProperties;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Persistence collaborator for exam-result writes.
 *
 * Lives as a SEPARATE bean (not private methods on ExamResultService) so that
 * REQUIRES_NEW propagation is actually applied by the Spring proxy — self-invoked
 * and non-public @Transactional methods are silently ignored.
 */
@Service
public class ExamResultWriter {

    private final ExamResultRepository repo;
    private final ExamProperties examProperties;

    public ExamResultWriter(ExamResultRepository repo, ExamProperties examProperties) {
        this.repo = repo;
        this.examProperties = examProperties;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExamResultEntity saveResult(ExamResultCreateRequest req) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(req.tsmcAcctName());
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setScore(req.score());
        e.setExamTime(req.examTime() != null ? req.examTime() : Instant.now());
        e.setSignOffStatus(req.score() >= examProperties.passingScore() ? "PENDING" : "NOT_REQUIRED");
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return repo.save(e);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSignOffStatus(Long id, String status) {
        repo.updateSignOffStatus(id, status, Instant.now());
    }
}
