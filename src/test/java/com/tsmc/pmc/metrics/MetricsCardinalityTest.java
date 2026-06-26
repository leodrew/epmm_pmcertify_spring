package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MetricsCardinalityTest {

    @Test
    void catalogQueryTimer_hasOutcomeButNoSectIdTag() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        CatalogMetrics metrics = new CatalogMetrics(reg);

        metrics.queryTimer("success").record(Duration.ofMillis(1));

        Timer t = reg.find("app.catalog.query.duration").timer();
        assertNull(t.getId().getTag("sect_id"));
        assertEquals("success", t.getId().getTag("outcome"));
    }

    @Test
    void qualificationQueryTimer_hasOutcomeButNoSectIdTag() {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        QualificationMetrics metrics = new QualificationMetrics(reg);

        metrics.queryTimer("success").record(Duration.ofMillis(1));

        Timer t = reg.find("app.qualification.query.duration").timer();
        assertNull(t.getId().getTag("sect_id"));
        assertEquals("success", t.getId().getTag("outcome"));
    }
}
