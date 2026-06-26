package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * v23 §19 — dedicated metrics for the qualification-all hierarchical query.
 * SLO buckets: 500ms..15s — production-observed latency for large sections.
 * Note: tagged only by bounded dimensions (outcome). sect_id is intentionally NOT
 * a tag — it is unbounded and would explode metric cardinality (fix F3).
 */
@Component
public class QualificationMetrics {

    private static final Duration[] BUCKETS = {
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(5),
            Duration.ofSeconds(10),
            Duration.ofSeconds(15)
    };

    private final MeterRegistry registry;

    public QualificationMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer queryTimer(String outcome) {
        return Timer.builder("app.qualification.query.duration")
                .description("Qualification-all query duration by outcome")
                .tag("outcome", outcome)
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public Counter rowsReturned() {
        return Counter.builder("app.qualification.rows.returned")
                .description("Total user-rows returned by qualification-all")
                .register(registry);
    }

    public Counter groupsReturned() {
        return Counter.builder("app.qualification.groups.returned")
                .description("Total (gmp,function) groups returned by qualification-all")
                .register(registry);
    }
}
