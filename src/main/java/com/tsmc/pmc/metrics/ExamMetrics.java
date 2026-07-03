package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class ExamMetrics {

    private final MeterRegistry registry;

    public ExamMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Counter signoffOutcome(String outcome) {
        return Counter.builder("app.exam.signoff.outcomes")
                .description("Sign-off batch outcomes")
                .tag("outcome", outcome)        // success / failed / ignored
                .register(registry);
    }
}