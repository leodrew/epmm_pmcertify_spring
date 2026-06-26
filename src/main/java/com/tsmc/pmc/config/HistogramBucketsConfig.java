package com.tsmc.pmc.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class HistogramBucketsConfig {

    /**
     * v10 ??HTTP server SLO buckets (10ms..3s).
     * Right for an HTTP API targeting sub-second user-perceived latency.
     */
    @Bean
    public MeterFilter httpServerSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("http.server.requests")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(10).toNanos(),
                                    Duration.ofMillis(30).toNanos(),
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos(),
                                    Duration.ofMillis(3000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }

    /**
     * v10 ??generic @Tracked aspect timer (10ms..1s).
     * Per-service-method execution duration.
     */
    @Bean
    public MeterFilter serviceDurationSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("app.service.duration")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(10).toNanos(),
                                    Duration.ofMillis(30).toNanos(),
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }

    /**
     * v10 ??sign-off external call (100ms..30s).
     * Wider buckets ??external service.
     */
    @Bean
    public MeterFilter signOffDurationSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("app.signoff.duration")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos(),
                                    Duration.ofMillis(3000).toNanos(),
                                    Duration.ofMillis(10000).toNanos(),
                                    Duration.ofMillis(30000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }
}