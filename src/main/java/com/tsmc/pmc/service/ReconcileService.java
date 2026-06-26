package com.tsmc.pmc.service;

import com.tsmc.pmc.metrics.ReconcileLagMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconcileService {

    private static final Logger log = LoggerFactory.getLogger(ReconcileService.class);

    private final ExamResultRepository repo;
    private final ReconcileLagMetrics lagMetrics;
    // (SignOffClient is injectable here too; omitted for brevity. The reconcile path
    // would re-attempt sign-off for every PENDING row.)

    public ReconcileService(ExamResultRepository repo, ReconcileLagMetrics lagMetrics) {
        this.repo = repo;
        this.lagMetrics = lagMetrics;
    }

    /**
     * v23 禮21 ??every successful reconcile updates the lag gauge.
     * Cron: top of every hour.
     */
    @Tracked
    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void runReconcile() {
        long start = System.currentTimeMillis();
        try {
            int pending = repo.countBySignOffStatus("PENDING");
            log.info("Reconcile starting ??{} PENDING rows", pending);
            // Real implementation would iterate, retry sign-off, mark SIGNED/FAILED.
            // For this skeleton we just observe the count.
            doReconcile(pending);
            lagMetrics.recordSuccess();
            log.info("Reconcile complete in {}ms", System.currentTimeMillis() - start);
        } catch (Exception e) {
            lagMetrics.recordFailure();
            log.error("Reconcile failed: {}", e.getMessage(), e);
            throw e;
        }
    }

    protected void doReconcile(int pending) {
        // body intentionally minimal ??extension point
    }
}