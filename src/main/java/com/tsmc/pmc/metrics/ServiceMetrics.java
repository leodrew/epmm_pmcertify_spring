package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ServiceMetrics {

    private final MeterRegistry registry;

    public ServiceMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer serviceTimer(String klass, String method, String outcome) {
        return Timer.builder("app.service.duration")
                .description("Per-service-method execution duration")
                .tags(List.of(
                        Tag.of("class", klass),
                        Tag.of("method", method),
                        Tag.of("outcome", outcome)
                ))
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public DistributionSummary batchSize(String klass, String method) {
        return DistributionSummary.builder("app.service.batch.size")
                .description("Row-count distribution of batch operations")
                .baseUnit("rows")
                .tags(List.of(
                        Tag.of("class", klass),
                        Tag.of("method", method)
                ))
                .register(registry);
    }
}