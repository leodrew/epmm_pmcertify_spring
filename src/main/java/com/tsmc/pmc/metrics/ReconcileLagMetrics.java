package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * v23 §21 — emits two gauges so the dashboard can answer:
 *   - app.reconcile.lag.seconds — time since last successful reconcile
 *   - app.reconcile.last.outcome — 1 if last reconcile succeeded, else 0
 *
 * Until recordSuccess() is called, lag reads as "seconds since UNIX epoch" — a
 * huge number that immediately fires any sensible alert. Correct: a fresh pod
 * that hasn't reconciled yet IS in the alarm state.
 */
@Component
public class ReconcileLagMetrics {

    private final AtomicReference<Instant> lastSuccess = new AtomicReference<>(Instant.EPOCH);
    private final AtomicReference<Boolean> lastOutcome = new AtomicReference<>(true);

    public ReconcileLagMetrics(MeterRegistry registry) {
        registry.gauge("app.reconcile.lag.seconds", this,
                m -> Instant.now().getEpochSecond() - m.lastSuccess.get().getEpochSecond());

        registry.gauge("app.reconcile.last.outcome", this,
                m -> m.lastOutcome.get() ? 1.0 : 0.0);
    }

    public void recordSuccess() {
        lastSuccess.set(Instant.now());
        lastOutcome.set(true);
    }

    public void recordFailure() {
        lastOutcome.set(false);
    }
}