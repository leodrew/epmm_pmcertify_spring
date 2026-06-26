package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * v23 禮18 ??dedicated metrics for the catalog query path.
 * SLO buckets: 250ms..8s ??sized for actual catalog latency, not the generic 10ms..1s.
 */
@Component
public class CatalogMetrics {

    private static final Duration[] BUCKETS = {
            Duration.ofMillis(250),
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(4),
            Duration.ofSeconds(8)
    };

    private final MeterRegistry registry;

    public CatalogMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer queryTimer(String sectId, String outcome) {
        return Timer.builder("app.catalog.query.duration")
                .description("Catalog query duration by section and outcome")
                .tags(List.of(
                        Tag.of("sect_id", sectId),
                        Tag.of("outcome", outcome)
                ))
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public DistributionSummary resultSize(String sectId) {
        return DistributionSummary.builder("app.catalog.result.size")
                .description("Catalog query result-set row count by section")
                .baseUnit("rows")
                .tag("sect_id", sectId)
                .serviceLevelObjectives(50, 200, 500, 1000, 2000, 5000)
                .publishPercentileHistogram(true)
                .register(registry);
    }
}