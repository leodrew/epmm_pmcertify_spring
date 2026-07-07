# `spring-boot-service` Skill Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Package the EPMM Spring Boot baseline as a self-contained, reusable Claude Code skill (`spring-boot-service`) with copy-ready snippets traced from this reference repo, and migrate the repo's one divergence (`SignOffClient` RestTemplate→WebClient) so every rule stays backed by working code.

**Architecture:** A skill directory `skills/spring-boot-service/` = a lean `SKILL.md` router (two-mode: greenfield vs migration) + 9 progressive-disclosure reference files. Each reference file inlines *verbatim* source extracted from this repo (self-contained — no dependency on this repo at consume time) with a provenance footer. Phase 1 migrates `SignOffClient` to WebClient (real TDD, build+test green) so `external-calls.md` extracts Tier-1 code. Phase 3 syncs the baseline docs + CLAUDE.md.

**Tech Stack:** Java 17, Spring Boot 3.5.16 (Maven wrapper `./mvnw`), Spring WebFlux `WebClient` + Reactor Netty (added), Resilience4j 2.3.0, Micrometer/Prometheus, Caffeine, Oracle ojdbc11, JUnit 5 / AssertJ. Skill files are Markdown.

## Global Constraints

- **Java version:** 17 (`pom.xml` `<java.version>17</java.version>`) — do not use 21-only syntax.
- **Spring Boot:** 3.5.16, inherited from `spring-boot-starter-parent`. Prefer BOM-managed dependency versions; pin only what the BOM does not manage (springdoc, resilience4j).
- **Build/test commands:** `./mvnw -q -DskipTests package` (compile), `./mvnw test` (full no-Docker suite). Both must be green before any commit that touches `src/`.
- **Rule 4.5 preservation:** `@TimeLimiter` MUST NOT be added to the synchronous `SignOffClient` — it is inert on non-reactive returns. The effective timeout is the Reactor Netty `responseTimeout` + a `.block(Duration)` ceiling.
- **Skill self-containment:** every code snippet in a reference file is inlined verbatim (not cited by path) and carries a provenance footer. Consumers copy the code and rename `com.tsmc.pmc.*` → their base package.
- **Message convention:** business errors read `<ClassName>.<methodName>.failed.: <reason>`.
- **URL convention:** the `/rs/EpmmPmCertify/api/v1/...` prefix lives in each `@RequestMapping`; there is deliberately NO `server.servlet.context-path`. Do not introduce one.
- **Skill name is fixed:** `spring-boot-service`. Reference-file set is fixed at the 9 listed below.

### Provenance footer template (append to every reference file)

```markdown
---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `<repo-relative-source-path>`
- Commit: `<sha of the green build these snippets were extracted from>`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit)
  <!-- mark any research-backed prose block as "Tier 2 (research-backed): <source url>" -->
- Adapt: rename package `com.tsmc.pmc.*` → your base package; bean/property names noted inline.
```

### How to read the reference-file tasks (not a placeholder convention)

Reference files inline *existing source from this repo*. The tasks below give the **exact source paths to extract**, the **section skeleton**, and the **verification** — they do NOT re-transcribe hundreds of lines of source into this plan (that would duplicate the source and drift the instant it changes). "Inline verbatim from `<path>`" is a precise, executable instruction: open that file, copy the cited class/method into the doc, adjust nothing but the package note. Authored (non-extracted) content — SKILL.md, the throw-don't-handle example, the reactive-native optional block — is written out in full in the relevant task.

---

## File Structure

**Created (skill):**
- `skills/spring-boot-service/SKILL.md` — router: mode detection, rule index, "which file for X"
- `skills/spring-boot-service/references/web-contract.md` — envelope, single advice, 400/422/500, sanitized 500s, message convention, **throw-don't-handle**, edge validation
- `skills/spring-boot-service/references/logging.md` — MDC traceId filter, log pattern/levels, what never to log
- `skills/spring-boot-service/references/monitoring.md` — `@Tracked` aspect, bounded-cardinality law, meter naming/SLO buckets, actuator trim, uri normalization
- `skills/spring-boot-service/references/database.md` — Hikari/Hibernate autocommit pairing, fixed pool, transactions, JPA boundary, open-in-view false, ddl validate
- `skills/spring-boot-service/references/external-calls.md` — WebClient (mandated) + Resilience4j; reactive `@TimeLimiter` nuance
- `skills/spring-boot-service/references/caching.md` — Caffeine invariant, single config source
- `skills/spring-boot-service/references/server-resources.md` — JVM/container memory, graceful shutdown, probes, prefix convention, BOM deps, injection, records
- `skills/spring-boot-service/references/charset-codec.md` — MS950/US7ASCII read+write, strict encode (conditional)
- `skills/spring-boot-service/references/testing.md` — no-Docker H2 safety net

**Modified (reference repo migration + doc sync):**
- `pom.xml` — add `spring-boot-starter-webflux`
- `src/main/java/com/tsmc/pmc/client/SignOffClient.java` — RestTemplate → WebClient
- `src/main/resources/application.yaml` — add `app.signoff.max-connections`
- `src/test/java/com/tsmc/pmc/client/SignOffClientTest.java` — **new** test (JDK HttpServer)
- `docs/baseline/spring-boot-baseline.md` — rule 4.5 cites WebClient; add throw-don't-handle rule
- `CLAUDE.md` — external-call description references WebClient

---

## Task 1: Migrate `SignOffClient` RestTemplate → WebClient

**Files:**
- Modify: `pom.xml` (add dependency)
- Modify: `src/main/java/com/tsmc/pmc/client/SignOffClient.java` (full rewrite)
- Modify: `src/main/resources/application.yaml:181-184` (add `max-connections`)
- Test: `src/test/java/com/tsmc/pmc/client/SignOffClientTest.java` (new)

**Interfaces:**
- Consumes: `SignOffRequest(Long examResultId, String tsmcAcctName, String gmpTypeName, String prdctyFunction, String formNo)`, `SignOffResponse(boolean success, String message)` (unchanged).
- Produces: `SignOffClient.requestSignOff(SignOffRequest) -> SignOffResponse` — **signature unchanged** so `ExamResultService` (`src/main/java/com/tsmc/pmc/service/ExamResultService.java:73`) needs no edit. Bean stays `@Component`, CB/bulkhead instance name `signOff`, timer `app.signoff.duration`.

- [ ] **Step 1: Add the WebFlux starter to `pom.xml`**

Insert after the `spring-boot-starter-web` dependency block (around `pom.xml:35`):

```xml
        <!-- WebClient (external HTTP calls) — brings spring-webflux + reactor-netty.
             App stays a SERVLET/Tomcat app: with spring-boot-starter-web also present,
             Boot deduces WebApplicationType.SERVLET (DispatcherServlet wins). -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-webflux</artifactId>
        </dependency>
```

- [ ] **Step 2: Add the bounded-pool property to `application.yaml`**

Under `app.signoff:` (`application.yaml:181`), add `max-connections` beneath `read-timeout`:

```yaml
  signoff:
    base-url: ${SIGNOFF_URL:https://signoff-svc:8443/api/v1}
    connect-timeout: 3s
    read-timeout: 8s
    max-connections: 20                        # bounded Reactor Netty connection pool
```

- [ ] **Step 3: Write the failing test** — `src/test/java/com/tsmc/pmc/client/SignOffClientTest.java`

```java
package com.tsmc.pmc.client;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives the migrated WebClient adapter against a JDK-builtin HTTP server
 * (no extra test dependency). @CircuitBreaker/@Bulkhead aspects are NOT exercised
 * here (no Spring proxy on a directly-constructed instance) — this pins the
 * adapter's mapping, null-body fallback, and connector timeout.
 */
class SignOffClientTest {

    private HttpServer server;
    private SignOffClient client;
    private volatile int status = 200;
    private volatile String body = "{\"success\":true,\"message\":\"ok\"}";
    private volatile long delayMillis = 0;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sign-off", exchange -> {
            if (delayMillis > 0) {
                try { Thread.sleep(delayMillis); } catch (InterruptedException ignored) { }
            }
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (out.length == 0) {
                exchange.sendResponseHeaders(status, -1);          // no body
            } else {
                exchange.sendResponseHeaders(status, out.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new SignOffClient(WebClient.builder(), new SimpleMeterRegistry(),
                baseUrl, Duration.ofSeconds(1), Duration.ofMillis(500), 5);
    }

    @AfterEach
    void tearDown() { server.stop(0); }

    private SignOffRequest req() {
        return new SignOffRequest(1L, "acct", "gmp", "fn", "F1");
    }

    @Test
    void returnsResponseOnSuccess() {
        var resp = client.requestSignOff(req());
        assertThat(resp.success()).isTrue();
        assertThat(resp.message()).isEqualTo("ok");
    }

    @Test
    void mapsNullBodyToFailureFallback() {
        body = "";                              // empty 200 → bodyToMono completes empty → null
        var resp = client.requestSignOff(req());
        assertThat(resp.success()).isFalse();
        assertThat(resp.message()).contains("null response");
    }

    @Test
    void throwsWhenServiceIsSlowerThanResponseTimeout() {
        delayMillis = 2000;                     // > 500ms responseTimeout
        assertThatThrownBy(() -> client.requestSignOff(req()))
                .isInstanceOf(RuntimeException.class);
    }
}
```

- [ ] **Step 4: Run the test to verify it fails to compile/pass**

Run: `./mvnw test -Dtest=SignOffClientTest`
Expected: FAIL — `SignOffClient` constructor still takes `RestTemplateBuilder` (5 args, no `int maxConnections`), so the test does not compile.

- [ ] **Step 5: Rewrite `SignOffClient` as a blocking WebClient adapter**

Replace the entire contents of `src/main/java/com/tsmc/pmc/client/SignOffClient.java`:

```java
package com.tsmc.pmc.client;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

@Component
public class SignOffClient {

    private static final Logger log = LoggerFactory.getLogger(SignOffClient.class);
    private static final String CB_NAME = "signOff";

    private final WebClient webClient;
    private final Timer timer;
    private final Duration blockCeiling;

    public SignOffClient(WebClient.Builder builder,
                         MeterRegistry registry,
                         @Value("${app.signoff.base-url}") String baseUrl,
                         @Value("${app.signoff.connect-timeout:3s}") Duration connectTimeout,
                         @Value("${app.signoff.read-timeout:8s}") Duration readTimeout,
                         @Value("${app.signoff.max-connections:20}") int maxConnections) {
        ConnectionProvider pool = ConnectionProvider.builder("signoff")
                .maxConnections(maxConnections)
                .pendingAcquireTimeout(Duration.ofSeconds(5))
                .build();
        HttpClient httpClient = HttpClient.create(pool)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) connectTimeout.toMillis())
                .responseTimeout(readTimeout);     // real per-request transport timeout
        this.webClient = builder
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
        // Belt-and-suspenders upper bound on the blocking wait, above responseTimeout.
        this.blockCeiling = readTimeout.plusSeconds(2);
        this.timer = Timer.builder("app.signoff.duration")
                .description("External sign-off service call duration")
                .register(registry);
    }

    @CircuitBreaker(name = CB_NAME)
    @Bulkhead(name = CB_NAME)
    // No @TimeLimiter: it only acts on reactive/CompletionStage returns. This adapter
    // deliberately blocks to stay synchronous for the MVC/transaction layer, so the
    // effective timeout is the Reactor Netty responseTimeout above plus the .block()
    // ceiling below. A reactive variant returning Mono<T> could use @TimeLimiter.
    public SignOffResponse requestSignOff(SignOffRequest req) {
        Timer.Sample sample = Timer.start();
        try {
            log.debug("SignOff request id={} acct={}", req.examResultId(), req.tsmcAcctName());
            SignOffResponse resp = webClient.post()
                    .uri("/sign-off")
                    .bodyValue(req)
                    .retrieve()
                    .bodyToMono(SignOffResponse.class)
                    .block(blockCeiling);
            return resp == null
                    ? new SignOffResponse(false, "null response from sign-off service")
                    : resp;
        } finally {
            sample.stop(timer);
        }
    }
}
```

- [ ] **Step 6: Run the new test to verify it passes**

Run: `./mvnw test -Dtest=SignOffClientTest`
Expected: PASS (3 tests green).

- [ ] **Step 7: Run the full suite to verify no regression**

Run: `./mvnw test`
Expected: BUILD SUCCESS — every existing test still green (context still loads as a servlet app with webflux on the classpath; `ApplicationContextTest` is the guard).

- [ ] **Step 8: Commit**

```bash
git add pom.xml src/main/java/com/tsmc/pmc/client/SignOffClient.java src/main/resources/application.yaml src/test/java/com/tsmc/pmc/client/SignOffClientTest.java
git commit -m "refactor(signoff): migrate SignOffClient RestTemplate->WebClient (blocking adapter)"
```

---

## Task 2: Scaffold the skill and write `SKILL.md`

**Files:**
- Create: `skills/spring-boot-service/SKILL.md`

**Interfaces:**
- Produces: the router every reference-file task links into. Reference files live under `skills/spring-boot-service/references/`.

- [ ] **Step 1: Create `SKILL.md` with frontmatter + router**

Write `skills/spring-boot-service/SKILL.md`:

```markdown
---
name: spring-boot-service
description: Use when building a new Spring Boot service or bringing an existing one onto the EPMM baseline. Provides copy-ready patterns for the {success,result,err} response envelope, centralized exception advice (throw, don't handle), logging/traceId, Micrometer metrics with bounded cardinality, Hikari/JPA/transactions, WebClient + Resilience4j external calls, Caffeine caching, server-resource tuning, MS950/US7ASCII charset handling, and a no-Docker H2 test safety net.
---

# Spring Boot Service (EPMM baseline)

Build or migrate a Spring Boot service onto the EPMM baseline. Every rule ships
with copy-ready code; copy it and rename the package to yours.

## Pick your mode

- **Greenfield** — new service: apply in dependency order → `server-resources.md`
  (deps + wiring) → `web-contract.md` → `logging.md` → `monitoring.md` →
  `database.md` → `external-calls.md` / `caching.md` / `charset-codec.md` as needed
  → `testing.md`.
- **Migration** — existing service: score each rule compliant/partial/missing, then
  fix in phases, each ending in a passing test. Phase order:
  1. Foundations — `server-resources.md`, `database.md` (autocommit pairing, pool)
  2. Web contract — `web-contract.md`
  3. Observability — `monitoring.md`, `logging.md`
  4. Data & integration — `caching.md`, `external-calls.md`, `charset-codec.md`
  Prove each phase with the matching test in `testing.md`.

## Rule index → reference file

| Concern | File |
|---------|------|
| Response envelope, single advice, 400/422/500, sanitized 500s, throw-don't-handle, edge validation | `references/web-contract.md` |
| MDC traceId filter, log pattern/levels, what never to log | `references/logging.md` |
| `@Tracked` timer, bounded-cardinality law, meter naming, actuator trim | `references/monitoring.md` |
| Hikari/Hibernate autocommit pairing, pool, transactions, JPA boundary | `references/database.md` |
| WebClient for external calls, circuit breaker + bulkhead + timeout | `references/external-calls.md` |
| Caffeine caching invariant, single config source | `references/caching.md` |
| JVM/container memory, graceful shutdown, probes, prefix convention, deps, injection | `references/server-resources.md` |
| MS950/US7ASCII read+write, strict encode (only if you have such columns) | `references/charset-codec.md` |
| No-Docker H2 safety net (context, web slice, @DataJpaTest, unit) | `references/testing.md` |

## Non-negotiables (the whole point)

- One `@RestControllerAdvice` owns ALL error→envelope mapping. Business logic throws;
  it never builds an error response. (`web-contract.md`)
- Never tag a meter with an unbounded value (IDs, user input, domain values). (`monitoring.md`)
- `@TimeLimiter` is inert on synchronous methods — don't use it there. (`external-calls.md`)
- If Hibernate `provider_disables_autocommit: true`, Hikari `auto-commit: false` — always paired. (`database.md`)
- Every mutation of a cached read carries `@CacheEvict(allEntries = true)`. (`caching.md`)
```

- [ ] **Step 2: Verify frontmatter parses**

Run: `head -3 skills/spring-boot-service/SKILL.md`
Expected: the `---` / `name:` / `description:` lines print (valid frontmatter delimiters).

- [ ] **Step 3: Commit**

```bash
git add skills/spring-boot-service/SKILL.md
git commit -m "feat(skill): scaffold spring-boot-service skill router (SKILL.md)"
```

---

## Task 3: `web-contract.md` (+ throw-don't-handle rule)

**Files:**
- Create: `skills/spring-boot-service/references/web-contract.md`

**Extract verbatim from (in this order):**
- `src/main/java/com/tsmc/pmc/common/ApiResponse.java` — the envelope record + factory methods
- `src/main/java/com/tsmc/pmc/exception/BusinessException.java` — the 422 marker
- `src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java` — the single `@RestControllerAdvice` (all handlers, incl. `handleParamValidation`, `handleDb`, `handleAny` with `(ref: traceId)`)
- `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` — a controller showing `@Valid @RequestBody` (`create` line 140; `batchUpsert`/`batchSoftDelete` 146/152) AND `@PathVariable @NotBlank` params (159–161), envelope return, prefix `@RequestMapping`
- `src/main/java/com/tsmc/pmc/controller/CertifiedUserController.java` — the query-param constraint case: `@RequestParam @NotBlank String sectId` (line 52), envelope return
- `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` — the real direct `throw new BusinessException(...)` guards matching the message convention: `findCatalogBySect` (over-cap), `get` (`orElseThrow` not-found), `create` (duplicate composite key). NOTE: no catch→`BusinessException` translation exists anywhere in `src/main` — a prior merged commit (`60e26d6`) removed it to comply with rule 1.5, so do NOT look for one; the message-convention snippet is a direct validation throw.

- [ ] **Step 1: Write the doc skeleton with extracted snippets**

Create `skills/spring-boot-service/references/web-contract.md` with these sections, each followed by the verbatim snippet from the path above:
1. `## The envelope` — `ApiResponse<T>` (from ApiResponse.java) + rule: every endpoint returns it.
2. `## One advice maps everything` — GlobalExceptionHandler.java verbatim + the 400/422/500 table (400 = body/param validation, missing param, type mismatch, malformed JSON; 422 = `BusinessException` only; 500 = `DataAccessException`/unexpected).
3. `## Sanitized 500s` — the `handleDb`/`handleAny` snippet + rule: generic message + `(ref: <traceId>)`, full detail only in logs (traceId from the logging filter — link `logging.md`).
4. `## Message convention` — `<ClassName>.<methodName>.failed.: <reason>` with a real direct `throw new BusinessException(...)` from `ExamConfigService.java` (use the `create` duplicate-key guard and/or the `findCatalogBySect` over-cap guard).
5. `## Edge validation` — the `@Valid @RequestBody` handlers from `ExamConfigController.java` (`create`/`batchUpsert`) AND the param-constraint cases (`@PathVariable @NotBlank` in `ExamConfigController`, `@RequestParam @NotBlank sectId` in `CertifiedUserController`); note Spring 6.1 built-in method validation (do NOT add `@Validated` to controllers; `handleParamValidation` handles `HandlerMethodValidationException`).
6. `## Throw, don't handle` — the authored rule + example in Step 2.

- [ ] **Step 2: Write the authored "throw, don't handle" section**

Append this section to `web-contract.md` verbatim:

````markdown
## Throw, don't handle

Business logic **raises** exceptions; it never builds an error response or swallows
one. Every exception propagates to the single `@RestControllerAdvice`, the only place
that turns an exception into the envelope + HTTP status. The **only** sanctioned
`catch` is a deliberate domain translation into `BusinessException`.

```java
// GOOD — throw a domain error; the advice maps it to 422 + envelope.
public GroupCertification qualificationAll(String sectId) {
    if (sectId == null || sectId.isBlank()) {
        throw new BusinessException(
            "CertifiedUserService.qualificationAll.failed.: sectId is required");
    }
    ... // let any DataAccessException propagate untouched → advice maps it to 500
}

// GOOD — the ONLY sanctioned catch: translate a low-level condition to a domain error.
try {
    return externalParser.parse(payload);
} catch (ParseException e) {
    throw new BusinessException(
        "CertifiedUserService.qualificationAll.failed.: malformed payload");
}
```

```java
// BAD — per-endpoint error body. Duplicates the advice; drifts from the envelope.
try {
    return service.qualificationAll(sectId);
} catch (Exception e) {
    return ApiResponse.error("something went wrong");   // ❌ never do this
}

// BAD — swallow-and-null hides the failure from the advice and the client.
try {
    return service.qualificationAll(sectId);
} catch (DataAccessException e) {
    log.error("db error", e);
    return null;                                          // ❌
}
```

This governs the **throw site**, complementing "one advice maps everything." It does
not contradict "never wrap infrastructure exceptions in `BusinessException`": you only
translate genuine domain conditions to 422; `DataAccessException` and the unexpected
stay untouched and become 500. This is not hypothetical — the reference repo once
caught every `RuntimeException` in a service and wrapped it into `BusinessException`,
mis-reporting DB failures (e.g. `ORA-00942`) as 422; that catch was removed so infra
errors surface as 500. In current code, services throw `BusinessException` only via
**direct validation guards** (see `ExamConfigService`), never from a catch.
````

> The two GOOD snippets above are authored illustrations of the pattern (not extracted
> from a single file). The real, extractable direct-throw form is `ExamConfigService`'s
> guards; keep these illustrations verbatim as written.

- [ ] **Step 3: Append the provenance footer**

Use the template from Global Constraints, listing all six source paths above (ApiResponse, BusinessException, GlobalExceptionHandler, ExamConfigController, CertifiedUserController, ExamConfigService) and the current HEAD sha (`git rev-parse HEAD`).

- [ ] **Step 4: Verify snippet fidelity**

For each extracted snippet, open the cited source file and confirm the inlined code matches line-for-line (only the package line may differ, per the adapt note). Run `./mvnw -q -DskipTests compile` — confirms the sources the snippets came from still compile.
Expected: snippets match; compile is green.

- [ ] **Step 5: Commit**

```bash
git add skills/spring-boot-service/references/web-contract.md
git commit -m "docs(skill): web-contract reference (envelope, advice, throw-dont-handle)"
```

---

## Task 4: `logging.md`

**Files:**
- Create: `skills/spring-boot-service/references/logging.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/common/RequestLoggingFilter.java` — MDC `traceId`/`spanId` set per request
- `src/main/java/com/tsmc/pmc/config/HttpFilterConfig.java` — filter registration/order
- `src/main/resources/application.yaml:187-196` — `logging.level.*` + `logging.pattern.console` (the `%X{traceId}` pattern)

- [ ] **Step 1: Write the doc**

Create `skills/spring-boot-service/references/logging.md`:
1. `## Correlate every log line` — RequestLoggingFilter.java + HttpFilterConfig.java verbatim; rule: the filter sets MDC `traceId` so the advice's `(ref: <traceId>)` and every log line share one id.
2. `## Log pattern & levels` — the `application.yaml` logging block verbatim; note `org.hibernate.SQL: INFO` (bump to DEBUG to see SQL), Hikari at INFO.
3. `## Never log` — authored checklist (no secrets/credentials, no PII beyond acct id, no raw SQL/driver text or full stack traces to clients — those go to server logs only, correlated by traceId). Cross-link `web-contract.md` sanitized-500s.

- [ ] **Step 2: Provenance footer** — template + the 3 source paths + HEAD sha.

- [ ] **Step 3: Verify** — open each source path, confirm the inlined snippet matches; confirm `application.yaml` lines quoted are current.
Expected: match.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/logging.md
git commit -m "docs(skill): logging reference (MDC traceId, pattern, never-log)"
```

---

## Task 5: `monitoring.md`

**Files:**
- Create: `skills/spring-boot-service/references/monitoring.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/metrics/Tracked.java` and `TrackedAspect.java` — the aspect timer
- `src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java` — `outcome`-only tags (bounded-cardinality exemplar)
- `src/main/java/com/tsmc/pmc/config/HistogramBucketsConfig.java` — SLO buckets
- `src/main/java/com/tsmc/pmc/config/MeterTagFilterConfig.java` — `uri`-tag normalization
- `src/main/resources/application.yaml:100-135` — actuator exposure + distribution/percentiles
- `src/test/java/com/tsmc/pmc/metrics/MetricsCardinalityTest.java` — the regression test

- [ ] **Step 1: Write the doc**
1. `## Time service methods with one aspect` — Tracked.java + TrackedAspect.java verbatim; `app.service.duration` tagged only `class`/`method`/`outcome`.
2. `## The bounded-cardinality law` — QualificationMetrics.java verbatim + rule: never tag with IDs/user input/open-ended domain values; MetricsCardinalityTest.java verbatim as the guard.
3. `## Meter naming & SLO buckets` — HistogramBucketsConfig.java + the `application.yaml` distribution block.
4. `## Actuator surface` — the `management.endpoints.web.exposure.include: health,info,prometheus,metrics` line + rule: never expose `env`/`heapdump`/`threaddump` without Spring Security; MeterTagFilterConfig.java for uri normalization.

- [ ] **Step 2: Provenance footer** — template + the source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match sources; `./mvnw test -Dtest=MetricsCardinalityTest` green (proves the quoted guard passes).
Expected: match; test green.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/monitoring.md
git commit -m "docs(skill): monitoring reference (aspect timer, cardinality law, actuator)"
```

---

## Task 6: `database.md`

**Files:**
- Create: `skills/spring-boot-service/references/database.md`

**Extract verbatim from:**
- `src/main/resources/application.yaml:40-80` — the `hikari:` block and the `jpa.properties.hibernate.connection` block (autocommit pairing, fixed pool, no test-query, Oracle prefetch/statement cache)
- `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java` — the `REQUIRES_NEW` separate bean
- `src/main/java/com/tsmc/pmc/service/ExamResultService.java` — the orchestration comment (writes delegated; sign-off outside tx)
- `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` — class-level `@Transactional(readOnly = true)`
- `src/main/resources/application.yaml:59-62` — `open-in-view: false`, `ddl-auto: validate`

- [ ] **Step 1: Write the doc**
1. `## The autocommit pairing` — the two lines quoted together + rule: `hibernate.connection.provider_disables_autocommit: true` ⇔ `hikari.auto-commit: false`, always paired (else `@Transactional` rollback silently breaks).
2. `## Pool contract` — fixed pool (`maximum-pool-size == minimum-idle`), no `connection-test-query` (JDBC4 driver), Oracle `implicitStatementCacheSize`/`defaultRowPrefetch`.
3. `## Transactions` — class-level readOnly default (ExamConfigService), `REQUIRES_NEW` via separate injected bean (ExamResultWriter) + the self-invocation-bypasses-proxy note, never hold a tx across a network call (ExamResultService comment).
4. `## JPA boundary` — entities never cross the service layer; records at the boundary; `open-in-view: false`; `ddl-auto: validate`.

- [ ] **Step 2: Provenance footer** — template + source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match; `application.yaml` line ranges current.
Expected: match.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/database.md
git commit -m "docs(skill): database reference (autocommit pairing, pool, transactions, JPA boundary)"
```

---

## Task 7: `external-calls.md` (uses Task 1's migrated client)

**Files:**
- Create: `skills/spring-boot-service/references/external-calls.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/client/SignOffClient.java` — the **migrated** WebClient adapter (Tier 1 after Task 1)
- `src/main/resources/application.yaml:154-184` — the `resilience4j` (circuitbreaker + bulkhead `signOff`) and `app.signoff` blocks

- [ ] **Step 1: Write the doc**
1. `## Use WebClient, not RestTemplate` — rule + one-line why (RestTemplate in maintenance since Spring Framework 6.1). Mark this sentence **Tier 2 (research-backed)** in the footer.
2. `## The blocking adapter (default)` — SignOffClient.java verbatim; call out: connector `responseTimeout` + `.block(ceiling)` = the real timeout; `@CircuitBreaker`+`@Bulkhead` under one instance name; bounded `ConnectionProvider`; **no `@TimeLimiter`** (inert here).
3. `## Resilience config` — the resilience4j + app.signoff YAML verbatim.
4. `## Optional: reactive-native (when `@TimeLimiter` becomes real)` — the authored block in Step 2.

- [ ] **Step 2: Write the authored reactive-native section**

Append verbatim:

````markdown
## Optional: reactive-native (when `@TimeLimiter` becomes real)

The default adapter blocks, so `@TimeLimiter` stays off (it is inert on a method that
returns a plain value). If a service is genuinely reactive, return `Mono<T>` and add
`resilience4j-reactor` — now `@TimeLimiter` **fires**, because the return is a reactive
type, and the call timeout can live in the annotation instead of `.block(...)`:

```java
// pom.xml (only for the reactive variant)
// <dependency>
//   <groupId>io.github.resilience4j</groupId>
//   <artifactId>resilience4j-reactor</artifactId>
//   <version>${resilience4j.version}</version>
// </dependency>

@CircuitBreaker(name = "signOff")
@Bulkhead(name = "signOff")
@TimeLimiter(name = "signOff")   // effective: return type is reactive
public Mono<SignOffResponse> requestSignOff(SignOffRequest req) {
    return webClient.post().uri("/sign-off")
            .bodyValue(req)
            .retrieve()
            .bodyToMono(SignOffResponse.class)
            .defaultIfEmpty(new SignOffResponse(false, "null response from sign-off service"));
}
```

```yaml
resilience4j:
  timelimiter:
    instances:
      signOff:
        timeout-duration: 8s
        cancel-running-future: true
```

Use this only when the caller consumes the `Mono` reactively. In a classic MVC service,
prefer the blocking adapter above and keep `@TimeLimiter` off.
````
Mark this whole section **Tier 2 (research-backed)** in the footer (cite the Resilience4j + Spring WebClient docs).

- [ ] **Step 3: Provenance footer** — template; SignOffClient.java + application.yaml as Tier 1; the RestTemplate-maintenance sentence and the reactive-native section as Tier 2 with source URLs.

- [ ] **Step 4: Verify** — SignOffClient.java snippet matches the file migrated in Task 1; `./mvnw test -Dtest=SignOffClientTest` green.
Expected: match; test green.

- [ ] **Step 5: Commit**

```bash
git add skills/spring-boot-service/references/external-calls.md
git commit -m "docs(skill): external-calls reference (WebClient + resilience, TimeLimiter nuance)"
```

---

## Task 8: `caching.md`

**Files:**
- Create: `skills/spring-boot-service/references/caching.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` — `CATALOG_BY_SECT` constant, `@Cacheable` read, `@CacheEvict(allEntries = true)` on every mutation
- `src/main/resources/application.yaml:82-87` — the single `spring.cache.caffeine` config source
- `src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java` — the behavior guard

- [ ] **Step 1: Write the doc**
1. `## Cache reads, evict on every write` — ExamConfigService.java snippets; rule: every mutation path carries `@CacheEvict(..., allEntries = true)`.
2. `## One config source` — the `application.yaml` cache block; rule: cache config in YAML only (no competing `CacheConfig` bean); cache-name constant on the service.
3. `## Pin the behavior` — ExamConfigServiceCacheTest.java verbatim.

- [ ] **Step 2: Provenance footer** — template + source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match; `./mvnw test -Dtest=ExamConfigServiceCacheTest` green.
Expected: match; test green.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/caching.md
git commit -m "docs(skill): caching reference (evict-all invariant, single config source)"
```

---

## Task 9: `server-resources.md`

**Files:**
- Create: `skills/spring-boot-service/references/server-resources.md`

**Extract verbatim from:**
- `src/main/resources/application.yaml:1-33` — `server.tomcat.threads`, `server.shutdown: graceful`, `spring.lifecycle.timeout-per-shutdown-phase`
- `k8s/deployment.yaml` — startup/liveness/readiness probes on actuator; `JAVA_TOOL_OPTIONS` `MaxRAMPercentage=70`
- `src/main/resources/application.yaml:100-116` — actuator health probes/groups
- `pom.xml:5-28` — Boot parent (BOM) + the "not managed by BOM" properties comment
- `src/main/java/com/tsmc/pmc/controller/InfoController.java` (or any controller) — the `/rs/EpmmPmCertify/api/v1` prefix in `@RequestMapping`, no context-path

- [ ] **Step 1: Write the doc**
1. `## Container memory` — `JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=70` from k8s; rule: size the heap to the container, not the host.
2. `## Graceful shutdown` — `server.shutdown: graceful` + lifecycle timeout; drain in-flight requests.
3. `## Probes & prefix convention` — the actuator probe groups + k8s probes; the API prefix lives in `@RequestMapping`, NO `server.servlet.context-path` (so `/actuator/**` stays at root).
4. `## Threads & pool sizing` — `server.tomcat.threads.max` sized to load; cross-link `database.md` pool.
5. `## Dependencies & wiring` — Boot-BOM-managed versions (pin only unmanaged: springdoc, resilience4j); constructor injection only (no field/`@Value` injection); records at the boundary.

- [ ] **Step 2: Provenance footer** — template + source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match; confirm k8s/deployment.yaml probe + JAVA_TOOL_OPTIONS lines are current.
Expected: match.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/server-resources.md
git commit -m "docs(skill): server-resources reference (memory, shutdown, probes, deps, injection)"
```

---

## Task 10: `charset-codec.md` (conditional rule)

**Files:**
- Create: `skills/spring-boot-service/references/charset-codec.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/common/CharsetDecode.java`, `CharsetEncode.java` — the annotations
- `src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java`, `RecordCharsetEncoder.java` — the reflective transformers
- `src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java` — `decode`/`encode` (strict)
- `src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java` — the `UTL_RAW.CAST_TO_RAW(...)` select
- `src/main/java/com/tsmc/pmc/dto/user/CertifiedUserRow.java` — `byte[]` projection + `""` normalization
- `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java` — round-trip + unmappable tests

- [ ] **Step 1: Write the doc** — lead with a **`> Conditional:`** callout: only apply if you have Oracle `US7ASCII` columns storing MS950/Big5 bytes (symptom of a broken path: `?`/`????`).
1. `## Read path` — `CAST_TO_RAW` select + `byte[]` getter + `@CharsetDecode("MS950")` / `RecordCharsetDecoder` (CertifiedUserRepository.java, CertifiedUserRow.java, Us7AsciiCharsetCodec.decode).
2. `## Write path` — `Us7AsciiCharsetCodec.encode(value,"MS950")` / `@CharsetEncode` / `RecordCharsetEncoder` + `UTL_RAW.CAST_TO_VARCHAR2(:param)`; note the ❓CONFIRM (codec-tested, not yet run against real Oracle).
3. `## Strict encode` — Us7AsciiCharsetCodecTest.java verbatim; unmappable chars fail fast, never silent `?`.

- [ ] **Step 2: Provenance footer** — template + source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match; `./mvnw test -Dtest=Us7AsciiCharsetCodecTest` green.
Expected: match; test green.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/charset-codec.md
git commit -m "docs(skill): charset-codec reference (MS950 read/write, strict encode)"
```

---

## Task 11: `testing.md`

**Files:**
- Create: `skills/spring-boot-service/references/testing.md`

**Extract verbatim from:**
- `src/test/java/com/tsmc/pmc/ApplicationContextTest.java` — context-load smoke
- `src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java` — envelope/error web slice (asserts no internal text in 500s)
- `src/test/java/com/tsmc/pmc/repository/ExamConfigRepositoryJpaTest.java` — JPQL `@DataJpaTest` on H2
- `src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java` — a service unit test
- `src/test/resources/application-test.yaml` — the H2 test profile

- [ ] **Step 1: Write the doc**
1. `## The no-Docker safety net` — rule: full-context load + web slices + JPQL `@DataJpaTest` + service units, all green in plain `./mvnw test`.
2. `## Context load` — ApplicationContextTest.java + application-test.yaml verbatim.
3. `## Web slice (the contract)` — GlobalExceptionHandlerWebTest.java verbatim; asserts envelope on success/error and no internal text in 500 bodies.
4. `## Repository slice` — ExamConfigRepositoryJpaTest.java verbatim (JPQL only — native Oracle queries can't run on H2; note this boundary).
5. `## Service unit` — ExamConfigServiceTest.java verbatim.
6. `## Migration exit evidence` — table mapping each phase (from SKILL.md) → its proving test.

- [ ] **Step 2: Provenance footer** — template + source paths + HEAD sha.

- [ ] **Step 3: Verify** — snippets match; `./mvnw test` green (whole suite).
Expected: match; BUILD SUCCESS.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/testing.md
git commit -m "docs(skill): testing reference (no-Docker H2 safety net)"
```

---

## Task 12: Sync baseline docs + CLAUDE.md

**Files:**
- Modify: `docs/baseline/spring-boot-baseline.md`
- Modify: `CLAUDE.md`

**Interfaces:**
- Consumes: the final `SignOffClient` (Task 1) and the skill (Tasks 2–11).

- [ ] **Step 1: Update baseline rule 4.5 to cite WebClient**

In `docs/baseline/spring-boot-baseline.md`, rule **4.5**: change the reference from `RestTemplate` read-timeout to the WebClient connector `responseTimeout` + `.block(ceiling)`; keep the "no synchronous `@TimeLimiter`" clause. Reference stays `SignOffClient.java` (now WebClient). Add one clause: external HTTP uses **WebClient**, not `RestTemplate` (maintenance mode since Spring Framework 6.1).

- [ ] **Step 2: Add the throw-don't-handle rule to the baseline**

In `docs/baseline/spring-boot-baseline.md` section 1, add rule **1.7 (MUST)**: business logic throws; it never builds an error response or swallows exceptions — all exceptions reach the single advice; the only sanctioned catch is a domain translation to `BusinessException`. Reference: `skills/spring-boot-service/references/web-contract.md` and `CertifiedUserService.java`.

- [ ] **Step 2b: Add the records-both-ways + real-Swagger-examples rule to the baseline**

In `docs/baseline/spring-boot-baseline.md` section 4, add rule **4.11 (MUST)**: controller request AND response bodies are Java `record` types (immutable boundary types, never the entity), Bean-Validated at the edge via `@Valid` + constraint annotations on the components; every component carries a real-value `@Schema(example=…)` AND operations provide realistic example payloads via `@ExampleObject` (on the relevant request or response `@Content` — this repo demonstrates it on the `list` GET's 200 response) — so Swagger/OpenAPI renders concrete payloads, not empty schemas. Reference: `skills/spring-boot-service/references/web-contract.md`; `src/main/java/com/tsmc/pmc/dto/exam/ExamResultCreateRequest.java`, `ExamResultDto.java`, `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` (`@ExampleObject` on the `list` response).

- [ ] **Step 3: Update CLAUDE.md external-call description**

In `CLAUDE.md`, the Resilience section: replace "the effective call timeout is the RestTemplate read-timeout" with the WebClient connector `responseTimeout` + `.block(ceiling)` wording; note `SignOffClient` now uses WebClient. Add a one-line pointer to `skills/spring-boot-service/` under "Baseline for other projects".

- [ ] **Step 4: Verify consistency**

Run: `grep -rn "RestTemplate" docs/baseline/spring-boot-baseline.md CLAUDE.md src/main`
Expected: no stale `RestTemplate` reference remains in rule 4.5 / CLAUDE resilience section / `src/main` (only historical skeleton `.md` may still mention it).
Run: `./mvnw test`
Expected: BUILD SUCCESS.

- [ ] **Step 5: Commit**

```bash
git add docs/baseline/spring-boot-baseline.md CLAUDE.md
git commit -m "docs(baseline): rule 4.5 cites WebClient; add throw-dont-handle rule; point to skill"
```

---

## Task 13: Extend `web-contract.md` — records both ways + real Swagger examples

**Execution order:** run AFTER Task 11, BEFORE Task 12 (so Task 12's baseline sync references the finalized skill). Added 2026-07-08 per user request.

**Files:**
- Modify: `skills/spring-boot-service/references/web-contract.md`

**Extract verbatim from:**
- `src/main/java/com/tsmc/pmc/dto/exam/ExamResultCreateRequest.java` — a REQUEST record with Bean Validation (`@NotBlank`, `@NotNull @Min(0) @Max(100)`) + `@Schema`
- `src/main/java/com/tsmc/pmc/dto/exam/ExamResultDto.java` — a RESPONSE record with real `@Schema(example=…)` on every component
- `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` — the `@ExampleObject` named request-body examples (the `examples = { @ExampleObject(...) }` block, around lines 58–80)

- [ ] **Step 1: Add the section**

Append to `skills/spring-boot-service/references/web-contract.md` a new section `## Records both ways + real Swagger examples`:
1. Rule: controller request AND response bodies are `record` types (immutable boundary types, never the entity), Bean-Validated at the edge via `@Valid`; every component carries a real-value `@Schema(example=…)`, and request bodies with realistic scenarios use `@ExampleObject` — so Swagger renders concrete payloads.
2. Inline `ExamResultCreateRequest.java` verbatim (request record + validation constraints).
3. Inline `ExamResultDto.java` verbatim (response record + real `@Schema(example=…)` values).
4. Inline the `@ExampleObject` block from `ExamConfigController.java` verbatim (the operation's `@RequestBody` `content`/`examples`).
5. A **Tier-2 (research-backed)** note: records are the recommended Spring Boot 3 DTO shape (immutable, Jackson-native, validate-at-boundary); pair field-level `@Schema(example=…)` with operation-level `@ExampleObject` for complete real-value docs. Cite: Baeldung "Documenting a Spring REST API Using OpenAPI 3.0", springdoc FAQ, BellSoft "Ultimate Guide to Using DTOs with Spring Boot".

- [ ] **Step 2: Update the provenance footer**

Add the three new source paths to `web-contract.md`'s existing provenance footer; mark the new inlines Tier 1 and the best-practice note Tier 2 (with URLs); bump the commit sha to current HEAD (`git rev-parse HEAD`).

- [ ] **Step 3: Verify**

Re-open the three sources; confirm the inlined snippets match line-for-line. Run `./mvnw -q -DskipTests compile` — green.

- [ ] **Step 4: Commit**

```bash
git add skills/spring-boot-service/references/web-contract.md
git commit -m "docs(skill): web-contract — records both ways + real Swagger examples (@Schema/@ExampleObject)"
```

---

## Self-Review (completed by plan author)

**Spec coverage:** §1 identity/self-containment → Tasks 2–11 (inlined snippets + provenance). §2 two-mode → SKILL.md (Task 2). §3 nine reference files → Tasks 3–11 (1:1). §3a throw-don't-handle → Task 3 Step 2 + baseline rule 1.7 (Task 12). §4 WebClient specifics → Task 1 (code) + Task 7 (doc, both patterns). §5 verification tiers → every reference task's Verify step + provenance footer; Tier-3 gap closed by Task 1. §6 scope (skill + SignOffClient migration + doc sync) → Tasks 1/12. §7 success criteria → the `./mvnw test` gates + the grep in Task 12 Step 4. All covered.

**Placeholder scan:** authored content (SKILL.md, throw-don't-handle example, reactive-native block) is written in full. "Inline verbatim from `<path>`" is a concrete extraction instruction against named files, not a TODO (see "How to read" note). No "handle edge cases"/"add validation" placeholders.

**Type consistency:** `requestSignOff(SignOffRequest) -> SignOffResponse` unchanged across Task 1 and the ExamResultService call site (`:73`); `SignOffResponse(boolean success, String message)` matches the test JSON `{"success":..,"message":..}`; CB/bulkhead instance name `signOff` consistent in code + YAML + docs; timer `app.signoff.duration` unchanged.
