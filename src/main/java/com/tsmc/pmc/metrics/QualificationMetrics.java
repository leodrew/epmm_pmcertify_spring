package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * v23 禮19 ??dedicated metrics for the qualification-all hierarchical query.
 * SLO buckets: 500ms..15s ??production-observed latency for large sections.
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

    public Timer queryTimer(String sectId, String outcome) {
        return Timer.builder("app.qualification.query.duration")
                .description("Qualification-all query duration by section and outcome")
                .tags(List.of(
                        Tag.of("sect_id", sectId),
                        Tag.of("outcome", outcome)
                ))
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public Counter rowsReturned(String sectId) {
        return Counter.builder("app.qualification.rows.returned")
                .description("Total user-rows returned by qualification-all per section")
                .tag("sect_id", sectId)
                .register(registry);
    }

    public Counter groupsReturned(String sectId) {
        return Counter.builder("app.qualification.groups.returned")
                .description("Total (gmp,function) groups returned by qualification-all per section")
                .tag("sect_id", sectId)
                .register(registry);
    }
}