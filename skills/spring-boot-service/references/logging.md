# Logging — request correlation, pattern, never-log list

Every request gets one correlation id (`traceId`) attached to the SLF4J MDC by a
servlet filter; every log line emitted while handling that request — from any
class, at any layer — carries the same id in the console pattern, and the
sanitized-500 advice (see `web-contract.md`) echoes it back to the client as
`(ref: <traceId>)`. That's the whole mechanism: one filter, one MDC key, one
pattern placeholder.

## Correlate every log line

`RequestLoggingFilter` runs before everything else in the chain
(`@Order(Ordered.HIGHEST_PRECEDENCE + 10)`). It reads an inbound `X-Request-Id`
header if present, otherwise mints a short UUID; puts it in the MDC under
`traceId`; logs one line per request on the way out (method, URI, query string,
status, elapsed ms); and always removes the MDC entry in `finally` so it can
never leak onto a pooled thread's next, unrelated request. Health/scrape/swagger
paths are excluded so they don't dominate the log:

```java
package com.tsmc.pmc.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);
    private static final String TRACE_ID = "traceId";

    @Override
    protected void doFilterInternal(HttpServletRequest req,
                                    HttpServletResponse res,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        String trace = req.getHeader("X-Request-Id");
        if (trace == null || trace.isBlank()) {
            trace = UUID.randomUUID().toString().substring(0, 8);
        }
        MDC.put(TRACE_ID, trace);
        try {
            chain.doFilter(req, res);
        } finally {
            long elapsed = System.currentTimeMillis() - start;
            String uri = req.getRequestURI();
            String qs = req.getQueryString();
            log.info("{} {}{} -> {} {}ms",
                    req.getMethod(),
                    uri,
                    qs == null ? "" : "?" + qs,
                    res.getStatus(),
                    elapsed);
            MDC.remove(TRACE_ID);
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        // skip noisy probes / scrape — they'd dominate the log otherwise
        String uri = req.getRequestURI();
        return uri.startsWith("/actuator/")
            || uri.startsWith("/rs/EpmmPmCertify/swagger-ui")
            || uri.startsWith("/rs/EpmmPmCertify/v3/api-docs");
    }
}
```

`RequestLoggingFilter` self-registers as a `@Component` and orders itself with
`@Order`, so it needs no `FilterRegistrationBean`. `HttpFilterConfig` is the
other filter-ordering mechanism in this service — it explicitly registers a
*different* filter (the response-caching `ShallowEtagHeaderFilter`, scoped to
the catalog endpoints only) via `FilterRegistrationBean` with an explicit
`setOrder(50)`:

```java
package com.tsmc.pmc.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

@Configuration
public class HttpFilterConfig {

    /**
     * v23 §15 — ETag for catalog responses.
     *
     * Scoped to /exam-configs/* only — ETag computation hashes the response body,
     * so applying it to all endpoints would waste CPU on responses that change every call.
     */
    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilterRegistration() {
        ShallowEtagHeaderFilter filter = new ShallowEtagHeaderFilter();
        FilterRegistrationBean<ShallowEtagHeaderFilter> reg = new FilterRegistrationBean<>(filter);
        reg.addUrlPatterns("/rs/EpmmPmCertify/api/v1/exam-configs/*");
        reg.setName("shallowEtagHeaderFilter");
        reg.setOrder(50);
        return reg;
    }
}
```

Two different registration mechanisms, same ordering intent: annotation-based
`@Order` for a filter that applies to every URL (`RequestLoggingFilter`), and an
explicit `FilterRegistrationBean` + `setOrder` for a filter scoped to a URL
pattern (`HttpFilterConfig`'s ETag filter). `RequestLoggingFilter`'s
`HIGHEST_PRECEDENCE + 10` guarantees `traceId` is in the MDC before any other
filter or controller code runs, so nothing downstream can log without it.

The rule that matters: the filter puts `traceId` in the MDC before
`chain.doFilter`, so every log statement anywhere in the request's call
stack — controller, service, repository, the exception advice — picks it up
via the console pattern below, with **zero per-call-site plumbing**. This is
also the same `traceId` that `GlobalExceptionHandler.traceRef()` reads back out
of the MDC to build `(ref: <traceId>)` on a sanitized 500 — see
`web-contract.md`'s "Sanitized 500s" section. One id, set once, read everywhere.

## Log pattern & levels

Verbatim from `application.yaml`:

```yaml
logging:
  level:
    root: INFO
    com.tsmc.pmc: INFO
    org.hibernate.SQL: INFO                    # bump to DEBUG to see SQL (v16)
    org.hibernate.orm.jdbc.bind: INFO          # bump to TRACE to see bound parameters (v16)
    org.hibernate.stat: INFO
    com.zaxxer.hikari: INFO
  pattern:
    console: "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%X{traceId:-},%X{spanId:-}] [%thread] %logger{36} - %msg%n"
```

- `org.hibernate.SQL` sits at `INFO` in steady state — bump it to `DEBUG` locally
  when you need to see the generated SQL; leave it at `INFO` in any shared
  environment (it's noisy and, per the never-log rule below, raw SQL isn't
  something you want in a shared log stream by default anyway).
- `org.hibernate.orm.jdbc.bind` is likewise `INFO`; bump to `TRACE` to see bound
  parameter values — the same "don't leave this on" caution applies, since bound
  parameters can carry the same data the never-log checklist tells you to keep
  out of logs.
- `com.zaxxer.hikari` (the connection pool) stays at `INFO` — pool
  acquire/leak-detection warnings are useful signal at that level; don't bump it
  globally to `DEBUG`, it's chatty per-connection.
- The console pattern's `[%X{traceId:-},%X{spanId:-}]` segment is where MDC
  correlation actually surfaces: `%X{traceId:-}` prints the `traceId` that
  `RequestLoggingFilter` set (empty if absent). The pattern also has a
  `%X{spanId:-}` slot, but nothing in this service populates a `spanId` MDC key
  — there's no distributed-tracing library (Sleuth/Micrometer Tracing/Brave)
  wired in, so that slot renders empty via its `:-` default. Don't assume a
  `spanId` value will show up until you actually add a tracing library that
  sets it.

## Never log

Authored guidance — not a source excerpt. Enforce this at every log call site,
not just the exception advice:

- **No secrets or credentials.** No DB passwords, API keys/tokens, `Authorization`
  header values, or the sign-off client's connection credentials — ever, at any
  level, including `DEBUG`/`TRACE`.
- **No PII beyond an account/user id.** Names (including the decoded MS950
  Chinese name from `charset-codec.md`), addresses, or other personal data don't
  belong in logs; an opaque account/user id is fine for correlation.
- **No raw SQL, driver text, or full stack traces in anything sent to a
  client.** Those stay in the server-side log only, correlated by `traceId`.
  This is exactly what `GlobalExceptionHandler` enforces: `handleDb` and
  `handleAny` log the exception's message *and* full stack (`log.error(...,
  ex)`) server-side, then return a generic message plus `(ref: <traceId>)` —
  never the exception's own message or class name — to the caller. See
  `web-contract.md`'s "Sanitized 500s" section for the exact handler code this
  pairs with.

The pattern to internalize: logs are for operators, who have the `traceId` to
`grep` with; API responses are for callers, who get a generic message and a
reference id. Nothing that would violate the "never log" list above should
cross that boundary in either direction — not "log the payload for debugging"
into shared logs, and not "put the internal error text" into the client
response.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/common/RequestLoggingFilter.java`
  - `src/main/java/com/tsmc/pmc/config/HttpFilterConfig.java`
  - `src/main/resources/application.yaml` (the `logging:` block, lines 188-197 at this commit)
- Commit: `0bdd7bffb09e82090aab2750927468d29a0f8b18`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit)
- Adapt: rename package `com.tsmc.pmc.*` → your base package; the `X-Request-Id`
  header name and MDC key `traceId` are conventions, not framework requirements —
  keep them if you want `(ref: <traceId>)` in `web-contract.md`'s advice to line
  up with this filter's MDC key without renaming either side.
