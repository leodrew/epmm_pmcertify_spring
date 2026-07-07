# Monitoring — aspect timer, bounded cardinality, SLO buckets, actuator surface

One AOP annotation times any service method into a single Micrometer timer
(`app.service.duration`), tagged only by bounded dimensions (`class`, `method`,
`outcome`) — never by an id, user-input string, or other open-ended value. The
two heavy-query metrics beans (`CatalogMetrics`, `QualificationMetrics`) follow
the same bounded-tag discipline for their own dedicated timers, a regression
test asserts the unbounded tag (`sect_id`) is absent, `HistogramBucketsConfig`
sets per-metric SLO buckets via `MeterFilter`, and the actuator surface is
deliberately trimmed to four read-only endpoints with `uri` values normalized
before they ever reach a tag.

## Time service methods with one aspect

`@Tracked` marks a method (or a whole type) to be timed:

```java
package com.tsmc.pmc.metrics;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method to be timed by {@link TrackedAspect} and emit
 * {@code app.service.duration.seconds} with class + method tags.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Tracked {
    /** Optional override for the method tag. Defaults to actual method name. */
    String value() default "";
}
```

`TrackedAspect` is the single `@Around` advice that actually does the timing —
one aspect, applied via either `@within` (annotate the whole class) or
`@annotation` (annotate one method):

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Timer;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

@Aspect
@Component
public class TrackedAspect {

    private final ServiceMetrics serviceMetrics;

    public TrackedAspect(ServiceMetrics serviceMetrics) {
        this.serviceMetrics = serviceMetrics;
    }

    @Around("@within(com.tsmc.pmc.metrics.Tracked) || @annotation(com.tsmc.pmc.metrics.Tracked)")
    public Object timeAround(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Class<?> klass = sig.getDeclaringType();
        String method = sig.getName();
        Tracked anno = sig.getMethod().getAnnotation(Tracked.class);
        String methodTag = (anno != null && !anno.value().isBlank()) ? anno.value() : method;

        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            return pjp.proceed();
        } catch (Throwable t) {
            outcome = "failed";
            throw t;
        } finally {
            sample.stop(serviceMetrics.serviceTimer(klass.getSimpleName(), methodTag, outcome));
        }
    }
}
```

The tag set is exactly three values, all bounded: `klass.getSimpleName()` (one
of a fixed, small set of service classes), `methodTag` (one of a fixed, small
set of method names per class — either the actual method name or the
annotation's `value()` override), and `outcome` (`"success"` or `"failed"` —
two values, set in the `catch`/fall-through). `ServiceMetrics.serviceTimer(...)`
(not shown here — it's the meter-registration bean `TrackedAspect` is
constructor-injected with) is where those three strings actually become
Micrometer tags on `app.service.duration`. Nothing about the invocation's
arguments, return value, or any per-request identifier ever reaches a tag.
Because the advice wraps `pjp.proceed()` in a `try/catch` that rethrows after
recording `outcome = "failed"`, timing and outcome-tagging happen for both the
success and the exception path — the `finally` block runs either way, so the
timer is always stopped and the meter always recorded, whether or not the
underlying method threw.

## The bounded-cardinality law

**Rule:** never tag a metric with an id, user-supplied input, or any other
open-ended domain value. Every tag's value set must be small and fixed at
compile time — `outcome` (`success`/`failed`), a class name, a method name, an
HTTP status bucket. If a value could grow without bound as the system runs
(a section id, a user id, a free-text string), it does not belong on a tag —
each new value would make Micrometer register a brand-new time series, and an
unbounded number of time series is what "cardinality explosion" means: it can
take down the metrics backend.

`QualificationMetrics` is the exemplar the codebase already enforces this
with — its own doc comment calls out the specific id it deliberately leaves
off:

```java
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
```

`sect_id` is exactly the kind of value the rule above forbids: it is the
per-request section identifier driving the qualification-all query — an
open-ended, effectively-unbounded domain value — so it is deliberately kept
out of every tag on `app.qualification.query.duration`, leaving only `outcome`.
The sibling `CatalogMetrics` bean (`src/main/java/com/tsmc/pmc/metrics/CatalogMetrics.java`,
not reproduced here) applies the identical discipline to
`app.catalog.query.duration` — same doc comment, same one-tag (`outcome`)
shape, same `sect_id`-is-unbounded reasoning.

`MetricsCardinalityTest` is the regression guard that turns this rule from a
comment into something CI enforces — it asserts, for both query timers, that
the `outcome` tag is present and the `sect_id` tag is absent:

```java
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
```

If you add a new metric to a query path (or any other unbounded-input path),
add a case here (or a sibling test) that records against a fresh
`SimpleMeterRegistry` and asserts the id-shaped tag is `assertNull` — the same
shape both existing cases use. A metric that fails this shape (i.e. that
successfully records a `sect_id` — or any other id/user-input — tag) is a bug,
not a feature: it means the next production section will mint a brand-new time
series.

## Meter naming & SLO buckets

SLO (service-level-objective) histogram buckets are attached per metric name
via `MeterFilter` beans, not by annotating the code that records the metric.
`HistogramBucketsConfig` holds three such filters — one for the framework's
own `http.server.requests`, one for the `@Tracked` aspect's
`app.service.duration`, and one for the sign-off external call:

```java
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
     * v10 — HTTP server SLO buckets (10ms..3s).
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
     * v10 — generic @Tracked aspect timer (10ms..1s).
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
     * v10 — sign-off external call (100ms..30s).
     * Wider buckets — external service.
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
```

Each filter matches on `id.getName()` and only touches the one metric it
names — everything else passes through `config` unchanged. The buckets scale
with what's actually being measured: `http.server.requests` and
`app.service.duration` share the same "sub-second API" shape (10ms up to 1-3s)
because both are in-process/HTTP-layer timings, while `app.signoff.duration`
uses a much wider range (100ms..30s) because it's an external network call to
another service — a different latency regime gets a different bucket set,
attached by metric name, in one place.

`QualificationMetrics` and `CatalogMetrics` don't need a `MeterFilter` entry
here because they set their own `serviceLevelObjectives(BUCKETS)` directly on
the `Timer.builder(...)` call (see the `QualificationMetrics` listing above) —
two different mechanisms for the same goal (attach SLO buckets to a named
meter), chosen per call site: a `MeterFilter` for metrics whose registration
call site isn't owned by this codebase (`http.server.requests` comes from
Spring MVC's own instrumentation) or that are emitted from multiple call sites
via a shared bean (`app.service.duration`, `app.signoff.duration`), versus
inline `serviceLevelObjectives(...)` on the `Timer.builder(...)` for a
dedicated metrics bean that owns its one call site.

The `management.metrics.distribution` block in `application.yaml` is the other
half of exposing those buckets as histograms: it turns on
`percentiles-histogram` (the actual bucket boundaries, consumable by
Prometheus/Grafana's `histogram_quantile`) and client-side `percentiles`
(pre-computed summary percentiles) per metric name:

```yaml
  metrics:
    tags:
      application: ${spring.application.name}
      env: ${ENV:prod}
    distribution:
      percentiles-histogram:
        http.server.requests: true
        app.service.duration: true
        app.signoff.duration: true
        app.catalog.query.duration: true       # v23 §18
        app.qualification.query.duration: true # v23 §19
      percentiles:
        http.server.requests: 0.5, 0.95, 0.99
        app.service.duration: 0.5, 0.95, 0.99
        app.signoff.duration: 0.5, 0.95, 0.99
```

`percentiles-histogram` is enabled for all five timers in this service
(including the two query-specific ones whose buckets are set inline via
`serviceLevelObjectives(...)` rather than a `MeterFilter`), but client-side
`percentiles` is only configured for the three timers that also have a
`MeterFilter` bucket entry in `HistogramBucketsConfig` — `http.server.requests`,
`app.service.duration`, `app.signoff.duration`. `app.catalog.query.duration`
and `app.qualification.query.duration` rely on their own inline
`publishPercentileHistogram(true)` (visible in the `QualificationMetrics`
listing above) rather than this YAML `percentiles-histogram` map for their
histogram behavior — the YAML entry is there for discoverability/consistency,
but the bucket boundaries themselves come from each bean's own
`serviceLevelObjectives(BUCKETS)`, not from `HistogramBucketsConfig`.

## Actuator surface

**Rule:** never expose `env`, `heapdump`, `threaddump`, or any other
introspection/diagnostic endpoint beyond the trimmed set below without Spring
Security in front of actuator — those endpoints can leak environment
variables (including secrets), full heap contents, or thread state to anyone
who can reach `/actuator/**`. This service has no Spring Security dependency,
so the exposure list is deliberately minimal:

```yaml
# Actuator — root-level (no context-path) per v8
management:
  endpoints:
    web:
      base-path: /actuator
      exposure:
        include: health,info,prometheus,metrics
  endpoint:
    health:
      probes:
        enabled: true
      show-details: when_authorized
      group:
        liveness:
          include: livenessState,diskSpace
        readiness:
          include: readinessState,db
    metrics:
      enabled: true
    prometheus:
      enabled: true
```

Only four endpoints are on the include list — `health` (K8s liveness/readiness
probes, with `show-details: when_authorized` so an unauthenticated caller
doesn't see internal health details), `info`, `prometheus` (the scrape
endpoint), and `metrics`. `env`, `heapdump`, `threaddump`, `shutdown`,
`beans`, and every other actuator endpoint stay off `exposure.include` — they
are simply unreachable at any path, exposure list is the only gate, and there
is no security layer behind it to fall back on if the list is ever widened
carelessly. Widening this list without also adding Spring Security is exactly
the mistake the rule above exists to prevent.

`uri` is a default tag Spring Boot's web-metrics instrumentation puts on
`http.server.requests` — its raw value is a real request path (e.g. an actual
JWT-looking swagger asset path, or an actuator sub-path), which left alone
would create one time series per distinct path variant. `MeterTagFilterConfig`
collapses those into a small fixed set of buckets before they ever reach a
tag value, the same discipline the bounded-cardinality law describes above,
applied to a tag Spring itself populates rather than one this codebase
registers directly:

```java
package com.tsmc.pmc.config;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MeterTagFilterConfig {

    @Bean
    public MeterFilter normalizeUriTag() {
        return MeterFilter.replaceTagValues("uri", uri -> {
            if (uri == null) return "UNKNOWN";
            if (uri.startsWith("/actuator/")) return "/actuator/**";
            if (uri.startsWith("/rs/EpmmPmCertify/swagger-ui")) return "/swagger/**";
            if (uri.startsWith("/rs/EpmmPmCertify/v3/api-docs")) return "/api-docs/**";
            // Already-normalized Spring path templates (e.g. "/api/.../{id}") pass through.
            return uri;
        });
    }
}
```

`MeterFilter.replaceTagValues("uri", ...)` rewrites the tag value at
registration time, not the request path itself — three literal prefixes
(`/actuator/`, the swagger-ui path, the api-docs path) collapse to three fixed
bucket strings, a `null` uri becomes the literal `"UNKNOWN"`, and everything
else (ordinary controller endpoints) passes through unchanged because Spring
MVC's own instrumentation already reports those as their `@RequestMapping`
path template (e.g. `/rs/EpmmPmCertify/api/v1/exam-configs/{formNo}`) rather
than a raw, id-containing URL — so the "pass-through" case is already
bounded by the time this filter sees it. The result: `uri` on
`http.server.requests` stays a small, fixed set of values no matter how many
distinct swagger asset paths or actuator sub-paths a client happens to hit.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/metrics/Tracked.java`
  - `src/main/java/com/tsmc/pmc/metrics/TrackedAspect.java`
  - `src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java`
  - `src/main/java/com/tsmc/pmc/config/HistogramBucketsConfig.java`
  - `src/main/java/com/tsmc/pmc/config/MeterTagFilterConfig.java`
  - `src/main/resources/application.yaml` (the `management:` block, lines 100-136 at this commit)
  - `src/test/java/com/tsmc/pmc/metrics/MetricsCardinalityTest.java`
- Commit: `07baf1b9edeb01dda7f2c65e1be7a712abbf8a6d`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit;
  `./mvnw test -Dtest=MetricsCardinalityTest` re-verified green when this doc was written)
- Adapt: rename package `com.tsmc.pmc.*` → your base package; `app.service.duration`,
  `app.catalog.query.duration`, `app.qualification.query.duration`, and
  `app.signoff.duration` are this service's own metric names — pick names that
  fit your domain, but keep the same bounded-tag discipline (`outcome`, class,
  method — never an id or user-input string) and re-point
  `HistogramBucketsConfig`'s `id.getName().equals(...)` checks and the YAML
  `distribution` block's keys at whatever you rename them to.
