package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * v23 §20 — estimated JDBC fetch round trips.
 *
 * Standard Hibernate metrics don't expose round-trip count directly. Compute it
 * from result row count + fetch size: trips = ceil(rows / fetch_size).
 *
 * Used by callers (e.g. ExamConfigService.findCatalogBySect) to confirm that
 * fetch_size tuning (v23 §11.2) actually took effect.
 */
@Component
public class JdbcMetrics {

    private final Counter roundTrips;

    public JdbcMetrics(MeterRegistry registry) {
        this.roundTrips = Counter.builder("app.jdbc.fetch.roundtrips")
                .description("Estimated JDBC fetch round trips (rows / fetch_size)")
                .register(registry);
    }

    public void recordFetch(long rowCount, int fetchSize) {
        if (fetchSize <= 0) return;
        long trips = (rowCount + fetchSize - 1) / fetchSize;     // ceil
        roundTrips.increment(trips);
    }
}