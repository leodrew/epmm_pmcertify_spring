# Spring Boot Baseline, Adoption Guide & MS950 Encoder — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement `docs/superpowers/specs/2026-07-03-spring-boot-baseline-and-adoption-guide-design.md` — the strict MS950 write-path encoder completing the charset machinery, plus the two `docs/baseline/` documents other projects follow in their own repos.

**Architecture:** Encoder mirrors the existing decode machinery in `com.tsmc.pmc.common` (codec static method + annotation + reflective record processor). The baseline is documentation-only — no shared library, every rule cites a real file in this repo.

**Tech Stack:** Java 17, Spring Boot 3.5.16 (post-hardening), JUnit 5 + AssertJ.

## Global Constraints

- **PREREQUISITE: the hardening plan (`2026-07-03-spring-boot-35-hardening.md`) must be fully executed first**, on branch `chore/spring-boot-3.5-hardening`. The baseline docs describe the post-hardening state; do not write them against pre-fix code.
- Work continues on the same branch.
- `./mvnw -B clean package` green at the end of every task (Git Bash; on PowerShell use `.\mvnw.cmd`).
- Encoder is **strict**: unmappable characters throw — never silent `?` substitution.
- Error message convention `<ClassName>.<methodName>.failed.: <reason>` applies to the new code too.
- Every baseline rule must cite a file that exists in this repo at the time of writing — verify each citation.
- Java sources containing Chinese literals are UTF-8 (the build already sets `project.build.sourceEncoding=UTF-8`).

---

### Task 1: `Us7AsciiCharsetCodec.encode` — strict String → bytes (TDD)

The write-path mirror of `decode`: Java String → MS950 `byte[]`, for binding into `US7ASCII`-declared columns via `UTL_RAW.CAST_TO_VARCHAR2(:raw)`. Strict `CodingErrorAction.REPORT` — silent corruption is the bug class this machinery exists to prevent.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java`
- Modify: `src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java`

**Interfaces:**
- Produces: `public static byte[] encode(String value, String charsetName)` — `null → null`, `"" → new byte[0]`, unmappable input → `IllegalArgumentException`. Task 2's `RecordCharsetEncoder` calls it.

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java`:

```java
package com.tsmc.pmc.common;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Us7AsciiCharsetCodecTest {

    // --- existing read path (pin) ---

    @Test
    void decode_bytes_roundTripsKnownBig5Name() {
        byte[] big5 = "王小明".getBytes(Charset.forName("MS950"));
        assertThat(Us7AsciiCharsetCodec.decode(big5, "MS950")).isEqualTo("王小明");
    }

    @Test
    void decode_null_and_empty() {
        assertThat(Us7AsciiCharsetCodec.decode((byte[]) null, "MS950")).isNull();
        assertThat(Us7AsciiCharsetCodec.decode(new byte[0], "MS950")).isEmpty();
    }

    // --- new write path ---

    @Test
    void encode_roundTripsThroughDecode() {
        byte[] out = Us7AsciiCharsetCodec.encode("王小明", "MS950");
        assertThat(Us7AsciiCharsetCodec.decode(out, "MS950")).isEqualTo("王小明");
    }

    @Test
    void encode_producesRealBig5Bytes_notQuestionMarks() {
        byte[] out = Us7AsciiCharsetCodec.encode("王小明", "MS950");
        assertThat(out).isEqualTo("王小明".getBytes(Charset.forName("MS950")));
        for (byte b : out) {
            assertThat(b).isNotEqualTo((byte) '?');
        }
    }

    @Test
    void encode_unmappableCharacter_failsFast() {
        // U+1F680 (rocket emoji) has no MS950 mapping — must throw, never substitute '?'
        assertThatThrownBy(() -> Us7AsciiCharsetCodec.encode("王🚀", "MS950"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Us7AsciiCharsetCodec.encode.failed.");
    }

    @Test
    void encode_null_and_empty() {
        assertThat(Us7AsciiCharsetCodec.encode(null, "MS950")).isNull();
        assertThat(Us7AsciiCharsetCodec.encode("", "MS950")).isEmpty();
    }
}
```

- [ ] **Step 2: Run to verify failure**

Run: `./mvnw test -Dtest=Us7AsciiCharsetCodecTest`
Expected: COMPILE ERROR — `encode` does not exist yet (the two decode tests would pass).

- [ ] **Step 3: Implement `encode`**

In `src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java`, extend the imports and add the method after the second `decode`:

```java
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
```

```java
    /**
     * Write path — mirror of decode(byte[], charset): encode a Java String into
     * the named charset's bytes for binding into a US7ASCII-declared column via
     * UTL_RAW.CAST_TO_VARCHAR2(:raw) in native SQL (the inverse of CAST_TO_RAW).
     *
     * STRICT: unmappable/malformed input throws instead of silently writing '?'
     * bytes — silent corruption is exactly what this machinery exists to prevent.
     */
    public static byte[] encode(String value, String charsetName) {
        if (value == null) return null;
        if (value.isEmpty()) return new byte[0];
        CharsetEncoder encoder = Charset.forName(charsetName).newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            ByteBuffer buf = encoder.encode(CharBuffer.wrap(value));
            byte[] out = new byte[buf.remaining()];
            buf.get(out);
            return out;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException(
                    "Us7AsciiCharsetCodec.encode.failed.: value contains characters not mappable to "
                            + charsetName, e);
        }
    }
```

Also update the class javadoc's first lines to mention all three entry points:

```java
/**
 * Three entry points:
 *   decode(byte[], charset)  — v21 — preferred read path, SQL returned RAW bytes
 *   decode(String, charset)  — v19 — fallback read path (ISO-8859-1 survivors)
 *   encode(String, charset)  —       write path, String -> bytes for CAST_TO_VARCHAR2 binds
 *
 * All conversions target the named charset. encode() is strict (REPORT).
 */
```

- [ ] **Step 4: Run tests**

Run: `./mvnw test -Dtest=Us7AsciiCharsetCodecTest`
Expected: PASS, `Tests run: 6`.

- [ ] **Step 5: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java
git commit -m "feat(charset): strict MS950 write-path encoder (mirror of decode)"
```

---

### Task 2: `@CharsetEncode` + `RecordCharsetEncoder` (TDD)

Reflective mirror of `RecordCharsetDecoder`. Shape chosen for the write use case: `toParams(record)` returns an ordered `Map<String, Object>` of component name → value, with `@CharsetEncode`-annotated String components converted to `byte[]` — directly usable as named-parameter bindings for a native `INSERT`/`UPDATE`.

**Files:**
- Create: `src/main/java/com/tsmc/pmc/common/CharsetEncode.java`
- Create: `src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java`
- Create: `src/test/java/com/tsmc/pmc/common/RecordCharsetEncoderTest.java`

**Interfaces:**
- Consumes: `Us7AsciiCharsetCodec.encode(String, String)` from Task 1.
- Produces: `@CharsetEncode(String value)` annotation; `RecordCharsetEncoder.toParams(Object record) → Map<String, Object>`. The baseline doc (Task 3) cites both.

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/common/RecordCharsetEncoderTest.java`:

```java
package com.tsmc.pmc.common;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordCharsetEncoderTest {

    /** Example outbound write row — the shape an adopting project would define. */
    record WriteUserRow(String emplId, @CharsetEncode("MS950") String emplChnsName) {}

    private final RecordCharsetEncoder encoder = new RecordCharsetEncoder();

    @Test
    void annotatedComponent_isEncodedToBytes_othersPassThrough() {
        Map<String, Object> params = encoder.toParams(new WriteUserRow("T123456", "王小明"));

        assertThat(params).containsOnlyKeys("emplId", "emplChnsName");
        assertThat(params.get("emplId")).isEqualTo("T123456");
        assertThat(params.get("emplChnsName")).isInstanceOf(byte[].class);
        assertThat(Us7AsciiCharsetCodec.decode((byte[]) params.get("emplChnsName"), "MS950"))
                .isEqualTo("王小明");
    }

    @Test
    void nullAnnotatedComponent_staysNull() {
        Map<String, Object> params = encoder.toParams(new WriteUserRow("T123456", null));
        assertThat(params.get("emplChnsName")).isNull();
    }

    @Test
    void nonRecord_isRejected() {
        assertThatThrownBy(() -> encoder.toParams("not a record"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RecordCharsetEncoder.toParams.failed.");
    }

    @Test
    void unmappableCharacter_propagatesStrictFailure() {
        assertThatThrownBy(() -> encoder.toParams(new WriteUserRow("T1", "王🚀")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Us7AsciiCharsetCodec.encode.failed.");
    }
}
```

- [ ] **Step 2: Run to verify compile failure**

Run: `./mvnw test -Dtest=RecordCharsetEncoderTest`
Expected: COMPILE ERROR (`CharsetEncode`, `RecordCharsetEncoder` missing).

- [ ] **Step 3: Create the annotation**

Create `src/main/java/com/tsmc/pmc/common/CharsetEncode.java`:

```java
package com.tsmc.pmc.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a record component whose String value must be encoded into the named
 * charset's bytes before being bound to SQL — the write-path mirror of
 * {@link CharsetDecode}.
 *
 * Used with {@link RecordCharsetEncoder} to produce byte[] parameters for
 * native INSERT/UPDATE statements that write Oracle US7ASCII-declared columns
 * via UTL_RAW.CAST_TO_VARCHAR2(:param).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface CharsetEncode {

    /** Charset name as recognized by {@link java.nio.charset.Charset#forName(String)}. */
    String value();
}
```

- [ ] **Step 4: Create the encoder component**

Create `src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java`:

```java
package com.tsmc.pmc.common;

import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Reflective mirror of {@link RecordCharsetDecoder} for the WRITE path: walks an
 * outbound record's components and produces an ordered name -> value map suitable
 * for named-parameter binding in native SQL. Components annotated
 * {@link CharsetEncode} are converted String -> byte[] via the strict
 * {@link Us7AsciiCharsetCodec#encode}; all other components pass through unchanged.
 *
 * Per record class, components are resolved once and cached — subsequent calls
 * only invoke the pre-resolved accessors.
 */
@Component
public class RecordCharsetEncoder {

    private final ConcurrentMap<Class<?>, List<Spec>> cache = new ConcurrentHashMap<>();

    public Map<String, Object> toParams(Object source) {
        if (source == null || !source.getClass().isRecord()) {
            throw new IllegalArgumentException(
                    "RecordCharsetEncoder.toParams.failed.: source must be a non-null record, got "
                            + (source == null ? "null" : source.getClass().getName()));
        }
        List<Spec> specs = cache.computeIfAbsent(source.getClass(), RecordCharsetEncoder::resolve);
        Map<String, Object> out = new LinkedHashMap<>(specs.size());
        for (Spec spec : specs) {
            Object raw = read(source, spec);
            if (spec.charsetName() != null && raw instanceof String s) {
                out.put(spec.name(), Us7AsciiCharsetCodec.encode(s, spec.charsetName()));
            } else {
                out.put(spec.name(), raw);
            }
        }
        return out;
    }

    private static Object read(Object source, Spec spec) {
        try {
            return spec.accessor().invoke(source);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "RecordCharsetEncoder.read.failed.: " + spec.name()
                            + " on " + source.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    private static List<Spec> resolve(Class<?> type) {
        RecordComponent[] components = type.getRecordComponents();
        List<Spec> specs = new ArrayList<>(components.length);
        for (RecordComponent rc : components) {
            CharsetEncode ce = rc.getAnnotation(CharsetEncode.class);
            specs.add(new Spec(rc.getName(), rc.getAccessor(), ce == null ? null : ce.value()));
        }
        return specs;
    }

    private record Spec(String name, Method accessor, String charsetName) {}
}
```

- [ ] **Step 5: Run tests**

Run: `./mvnw test -Dtest=RecordCharsetEncoderTest`
Expected: PASS, `Tests run: 4`.

- [ ] **Step 6: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/common/CharsetEncode.java src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java src/test/java/com/tsmc/pmc/common/RecordCharsetEncoderTest.java
git commit -m "feat(charset): @CharsetEncode + RecordCharsetEncoder — annotation-driven write-path params"
```

---

### Task 3: `docs/baseline/spring-boot-baseline.md` — the rules

Documentation deliverable. **Before committing, verify every cited file path exists** (`ls` each one) — a rule citing a missing file is a plan failure. The content below is complete; adjust ONLY line-number-free citations if a filename changed during the hardening cycle.

**Files:**
- Create: `docs/baseline/spring-boot-baseline.md`

- [ ] **Step 1: Write the document**

Create `docs/baseline/spring-boot-baseline.md` with exactly this content:

````markdown
# EPMM Spring Boot Baseline

Rules every EPMM Spring Boot service follows, in its **own repository** (there is no shared
starter library — deliberately). This repo (`epmm-pm-certify`) is the canonical, working
reference implementation: every rule cites a real file here. Copy the reference classes and
adapt package names; prove compliance with the tests named in the
[adoption guide](adoption-migration-guide.md).

Rule format: **MUST/SHOULD** — why — reference — the mistake it prevents.

---

## 1. Error contract & exception advice

**1.1 (MUST)** Every endpoint returns the `{success, result, err}` envelope.
*Why:* one shape for every frontend consumer.
*Reference:* `src/main/java/com/tsmc/pmc/common/ApiResponse.java`.
*Prevents:* per-endpoint ad-hoc error shapes.

**1.2 (MUST)** Exactly one `@RestControllerAdvice` maps ALL exceptions to the envelope, with
these status semantics: **400** = request defects (body validation, param validation, missing
param, type mismatch, malformed JSON), **422** = business-rule failures (`BusinessException`
only), **500** = infrastructure failures (`DataAccessException`, anything unexpected).
*Reference:* `src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java`.
*Prevents:* raw Spring error pages; DB outages reported as client errors.

**1.3 (MUST)** Error messages follow `<ClassName>.<methodName>.failed.: <reason>`.
*Reference:* any `throw new BusinessException(...)` in `src/main/java/com/tsmc/pmc/service/`.
*Prevents:* unsearchable, inconsistent error text.

**1.4 (MUST)** 500 bodies never leak internals — no exception class names, no driver/SQL error
text, no raw messages. The body carries a generic message plus `(ref: <traceId>)`; full detail
goes to the server log correlated by the MDC `traceId` set by the request-logging filter.
*Reference:* `GlobalExceptionHandler.handleDb` / `handleAny` +
`src/main/java/com/tsmc/pmc/common/RequestLoggingFilter.java`.
*Prevents:* leaking schema/infra details to clients (information disclosure).

**1.5 (MUST NOT)** Wrap infrastructure exceptions in `BusinessException`. 422 is only for
genuine domain-rule violations.
*Reference:* the catch-rethrow blocks in
`src/main/java/com/tsmc/pmc/service/CertifiedUserService.java`.
*Prevents:* the 422-misclassification bug this repo fixed in its hardening cycle.

**1.6 (MUST)** Web-slice tests assert the envelope on success AND error, and assert that no
internal text appears in any 500 body.
*Reference:* `src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java`.

## 2. Metrics rules

**2.1 (MUST)** Time service methods with an aspect-driven timer (`@Tracked` →
`app.service.duration`) tagged ONLY by `class`, `method`, `outcome`.
*Reference:* `src/main/java/com/tsmc/pmc/metrics/Tracked.java`,
`src/main/java/com/tsmc/pmc/metrics/TrackedAspect.java`.
*Prevents:* hand-rolled, inconsistent timing code.

**2.2 (MUST — the bounded-cardinality law)** Never tag a meter with an unbounded value: no IDs,
no user input, no open-ended domain values (section IDs, account names, GMP types...). Each tag
value set must be small and fixed.
*Why:* every distinct tag value is a new time series in Prometheus; unbounded tags melt the
monitoring stack.
*Reference:* the `outcome`-only tags in `src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java`;
regression test `src/test/java/com/tsmc/pmc/metrics/MetricsCardinalityTest.java`.
*Prevents:* the `sect_id`-tag incident this repo removed twice.

**2.3 (SHOULD)** Name meters `app.<domain>.<thing>.duration` for timers; use
`DistributionSummary` for sizes; configure SLO buckets centrally.
*Reference:* `src/main/java/com/tsmc/pmc/config/HistogramBucketsConfig.java`.

**2.4 (MUST)** Normalize the `uri` tag for actuator/swagger noise and expose metrics via the
actuator Prometheus endpoint with a **minimal** endpoint surface:
`health,info,prometheus,metrics` — never `env`/`heapdump`/`threaddump` without Spring Security.
*Reference:* `src/main/java/com/tsmc/pmc/config/MeterTagFilterConfig.java`;
`management.endpoints.web.exposure.include` in `src/main/resources/application.yaml`.
*Prevents:* credential-adjacent actuator endpoints readable by anyone who reaches the pod.

## 3. Charset codec (Oracle US7ASCII / MS950 quirk)

Applies to Oracle columns declared `US7ASCII` that actually store MS950/Big5 bytes
(e.g. `part.part_user.empl_chns_name`). Symptom of a broken path: `?` / `????` instead of
Chinese text — an NLS conversion happened somewhere.

**3.1 (MUST — read path)** Wrap the column in `UTL_RAW.CAST_TO_RAW(col)` in native SQL so JDBC
returns raw `byte[]`; declare the projection getter as `byte[]`; decode with
`@CharsetDecode("MS950")` + `RecordCharsetDecoder` (or `Us7AsciiCharsetCodec.decode`).
*Reference:* `src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java` (the
`CAST_TO_RAW` select), `src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java`,
`src/main/java/com/tsmc/pmc/dto/user/CertifiedUserRow.java`.

**3.2 (MUST — write path)** Encode with `Us7AsciiCharsetCodec.encode(value, "MS950")` (or
`@CharsetEncode("MS950")` + `RecordCharsetEncoder.toParams(record)`) and bind the `byte[]`
through `UTL_RAW.CAST_TO_VARCHAR2(:param)` in native SQL — the exact inverse of the read path:

```sql
UPDATE part.part_user
   SET empl_chns_name = UTL_RAW.CAST_TO_VARCHAR2(:emplChnsName)
 WHERE empl_id = :emplId
```

❓CONFIRM: this write pattern is codec-tested here but not yet exercised against real Oracle —
the first adopting project that writes Chinese names validates it end-to-end.
*Reference:* `src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java` (`encode`),
`src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java`.

**3.3 (MUST)** Encoding is strict — unmappable characters fail fast; never allow silent `?`
substitution.
*Reference:* `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java` (round-trip +
unmappable tests).
*Prevents:* silently corrupting names in the database.

## 4. Core Spring rules

**4.1 (MUST)** Constructor injection only — no field injection, including `@Value` fields and
`@Configuration` classes. *Reference:* every class under `src/main/java/com/tsmc/pmc/`.
*Prevents:* untestable beans, hidden dependencies.

**4.2 (MUST)** Records for DTOs/requests; JPA entities never cross the service boundary;
`spring.jpa.open-in-view: false`. *Reference:* `src/main/java/com/tsmc/pmc/dto/`,
`application.yaml`. *Prevents:* lazy-loading in the view, over-exposed persistence models.

**4.3 (MUST)** Transactions: class-level `@Transactional(readOnly = true)` default with explicit
write overrides; `REQUIRES_NEW` only via a **separate injected bean** (self-invocation bypasses
the proxy and non-public `@Transactional` is ignored); never hold a DB transaction across a
network call. *Reference:* `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java` and the
orchestration comment in `ExamResultService.submit`.
*Prevents:* silent no-op transaction semantics; connections pinned during remote calls.

**4.4 (MUST)** Caching invariant: every mutation path of a cached read carries
`@CacheEvict(..., allEntries = true)`; cache configuration has exactly ONE source (prefer
`spring.cache.*` YAML). *Reference:* `src/main/java/com/tsmc/pmc/service/ExamConfigService.java`;
behavior pinned by `src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java`.
*Prevents:* stale reads after writes; two config sources drifting.

**4.5 (MUST)** Every external call is wrapped in resilience: circuit breaker + bulkhead + a REAL
timeout (client-level read timeout). `@TimeLimiter` MUST NOT be used on synchronous methods —
it only acts on `CompletionStage` returns and is silently inert otherwise.
*Reference:* `src/main/java/com/tsmc/pmc/client/SignOffClient.java`.
*Prevents:* the inert-annotation false sense of safety this repo removed.

**4.6 (MUST — the autocommit pairing)** If Hibernate is told
`hibernate.connection.provider_disables_autocommit: true`, the pool MUST set
`spring.datasource.hikari.auto-commit: false`. The two settings travel together — always.
Also: no `connection-test-query` with a JDBC4 driver; modest FIXED pool
(`maximum-pool-size` = `minimum-idle`); Oracle implicit statement cache + row prefetch tuned.
*Reference:* the `hikari:` block in `src/main/resources/application.yaml`.
*Prevents:* silently broken `@Transactional` rollback (the D1 defect this repo fixed).

**4.7 (MUST)** Validation everywhere at the edge: `@Valid` on request bodies AND constraint
annotations on query/path params (Spring 6.1+ built-in method validation — do NOT add
`@Validated` to controllers; handle `HandlerMethodValidationException` in the advice).
*Reference:* `src/main/java/com/tsmc/pmc/controller/CertifiedUserController.java`,
`GlobalExceptionHandler.handleParamValidation`.

**4.8 (MUST)** Prefer Boot-BOM-managed dependency versions; pin only what the BOM does not
manage; stay on an OSS-supported Boot line (check EOL dates every release cycle).
*Reference:* `pom.xml` properties block comment.
*Prevents:* mixed-module version conflicts (e.g. the Hibernate 6.4/6.6 mix this repo fixed).

**4.9 (SHOULD)** Graceful shutdown (`server.shutdown: graceful` + lifecycle timeout), K8s
startup/liveness/readiness probes on actuator root, API prefix baked into controller
`@RequestMapping` with NO `server.servlet.context-path` (so actuator stays at root).
*Reference:* `application.yaml` + `k8s/deployment.yaml`.

**4.10 (MUST)** A no-Docker test safety net exists and runs in plain `./mvnw test`:
full-context load, web slices asserting the envelope/error contract, JPQL repository tests on
H2, service unit tests. *Reference:* `src/test/java/com/tsmc/pmc/` and the `test` profile
`src/test/resources/application-test.yaml`.
*Prevents:* unverifiable "compliance" and unupgradeable services.
````

- [ ] **Step 2: Verify every cited path exists**

Run: `ls src/main/java/com/tsmc/pmc/common/ApiResponse.java src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java src/main/java/com/tsmc/pmc/common/RequestLoggingFilter.java src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java src/main/java/com/tsmc/pmc/metrics/Tracked.java src/main/java/com/tsmc/pmc/metrics/TrackedAspect.java src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java src/main/java/com/tsmc/pmc/config/HistogramBucketsConfig.java src/main/java/com/tsmc/pmc/config/MeterTagFilterConfig.java src/main/java/com/tsmc/pmc/service/ExamResultWriter.java src/main/java/com/tsmc/pmc/service/ExamConfigService.java src/main/java/com/tsmc/pmc/client/SignOffClient.java src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java src/test/resources/application-test.yaml`
Expected: every path listed, no "No such file". If any is missing, the hardening plan was not completed — STOP.

- [ ] **Step 3: Commit**

```bash
git add docs/baseline/spring-boot-baseline.md
git commit -m "docs(baseline): EPMM Spring Boot baseline — the rules other projects follow"
```

---

### Task 4: `docs/baseline/adoption-migration-guide.md` — the phased migration plan

**Files:**
- Create: `docs/baseline/adoption-migration-guide.md`

- [ ] **Step 1: Write the document**

Create `docs/baseline/adoption-migration-guide.md` with exactly this content:

````markdown
# Adopting the EPMM Spring Boot Baseline — Migration Guide

How an existing Spring Boot project migrates onto
[the baseline](spring-boot-baseline.md), in its own repository. Phases are independently
shippable; each ends with test evidence, so "compliant" is provable — not claimed.
Reference implementations live in `epmm-pm-certify` (this repo); copy classes and adapt
package names.

## Phase 0 — Assess

Copy this checklist into your repo (e.g. `docs/baseline-migration.md`) and score every rule:
**compliant / partial / missing**. Record your Spring Boot version and its OSS EOL date.

| Rule | Summary | Status | Notes |
|------|---------|--------|-------|
| 1.1 | `{success,result,err}` envelope everywhere | | |
| 1.2 | Single advice, 400/422/500 semantics | | |
| 1.3 | `<Class>.<method>.failed.: <reason>` messages | | |
| 1.4 | Sanitized 500s + traceId ref | | |
| 1.5 | No infrastructure→BusinessException wrapping | | |
| 1.6 | Envelope/error web-slice tests | | |
| 2.1 | Aspect-driven service timer | | |
| 2.2 | Bounded-cardinality tags only | | |
| 2.3 | Meter naming + SLO buckets | | |
| 2.4 | URI-tag normalization + minimal actuator | | |
| 3.1 | MS950 read path (CAST_TO_RAW + decoder) *if applicable* | | |
| 3.2 | MS950 write path (encoder + CAST_TO_VARCHAR2) *if applicable* | | |
| 3.3 | Strict encode (no silent `?`) *if applicable* | | |
| 4.1 | Constructor injection only | | |
| 4.2 | Records/DTOs at boundary, open-in-view false | | |
| 4.3 | Transaction rules (readOnly default, REQUIRES_NEW via bean) | | |
| 4.4 | Caching invariant + single config source | | |
| 4.5 | Resilience on external calls, no sync @TimeLimiter | | |
| 4.6 | Hikari/Hibernate autocommit pairing + pool contract | | |
| 4.7 | Body + param validation | | |
| 4.8 | BOM-managed versions, supported Boot line | | |
| 4.9 | Graceful shutdown + probes + prefix convention | | |
| 4.10 | No-Docker test safety net | | |

## Phase 1 — Foundations (rules 4.6, 4.8, 2.4-actuator, 4.9)

1. Upgrade to the latest patch of an OSS-supported Boot line (upgrade to latest current-minor
   FIRST, then the next major — per the official upgrade guidance).
2. Remove version pins the Boot BOM manages; keep explicit versions only for unmanaged
   artifacts (springdoc, resilience4j, ...).
3. Apply the datasource contract: `auto-commit: false` paired with
   `provider_disables_autocommit: true`; no `connection-test-query`; fixed modest pool.
4. Trim actuator exposure to `health,info,prometheus,metrics`; enable graceful shutdown.

**Exit evidence:** a context-load smoke test on H2 (copy `application-test.yaml` +
`ApplicationContextTest` from the reference repo) passes; `mvn dependency:tree` shows no
mixed-version module families.

## Phase 2 — Web contract (rules 1.1–1.6, 4.7)

1. Copy `ApiResponse`, `BusinessException`, `GlobalExceptionHandler`, `RequestLoggingFilter`;
   adapt packages. Convert controllers to return the envelope.
2. Sanitize 500 bodies (generic + traceId ref); reserve 422 for `BusinessException`.
3. Add `@Valid` to bodies, constraint annotations to params; handle
   `HandlerMethodValidationException`.

**Exit evidence:** a web-slice test class asserting: envelope on success; 400 for
missing/blank/mistyped params and malformed JSON; 422 for business failures; 500 bodies free
of internal text (copy `GlobalExceptionHandlerWebTest` as the template).

## Phase 3 — Observability (rules 2.1–2.3)

1. Copy `Tracked` + `TrackedAspect` (+ `spring-boot-starter-aop`); annotate services.
2. Audit every custom meter for unbounded tags; delete or re-tag violators.
3. Centralize SLO buckets; normalize the `uri` tag.

**Exit evidence:** a cardinality regression test (copy `MetricsCardinalityTest` as the
template) proving no meter carries an unbounded tag.

## Phase 4 — Data layer (rules 4.2–4.5, 4.10; 3.x only if you touch Big5-in-US7ASCII columns)

1. Enforce transaction rules; extract any `REQUIRES_NEW` into a separate injected bean.
2. Apply the caching invariant; single cache-config source; pin with a cache behavior test.
3. Wrap external calls in circuit breaker + bulkhead + client timeout; remove any sync
   `@TimeLimiter`.
4. If reading/writing MS950-in-US7ASCII columns: copy the charset package
   (`CharsetDecode`, `CharsetEncode`, `RecordCharsetDecoder`, `RecordCharsetEncoder`,
   `Us7AsciiCharsetCodec`) and follow rules 3.1–3.3.

**Exit evidence:** JPQL `@DataJpaTest`s on H2; cache behavior test; charset round-trip tests
(copy `Us7AsciiCharsetCodecTest` / `RecordCharsetEncoderTest` as templates). Full suite green
in plain `mvn test` with no Docker.

## Done

All Phase 0 rows "compliant", all exit-evidence tests green and running in CI. Re-run Phase 0
scoring after every Boot upgrade.
````

- [ ] **Step 2: Cross-check against the baseline doc**

Verify every rule number referenced in the Phase 0 table (1.1–4.10) exists in
`docs/baseline/spring-boot-baseline.md` and vice versa (no rule missing from the table).
Expected: 23 rules in both.

- [ ] **Step 3: Commit**

```bash
git add docs/baseline/adoption-migration-guide.md
git commit -m "docs(baseline): phased adoption/migration guide with provable per-phase exit evidence"
```

---

### Task 5: CLAUDE.md pointer + final verification

**Files:**
- Modify: `CLAUDE.md`

- [ ] **Step 1: Add the baseline pointer to CLAUDE.md**

In the charset-quirk paragraph of CLAUDE.md, extend the machinery list to include the write
path: change "The reusable machinery is `@CharsetDecode`, `RecordCharsetDecoder`, and
`Us7AsciiCharsetCodec` in `common/`" to
"The reusable machinery is `@CharsetDecode`/`RecordCharsetDecoder` (read) and
`@CharsetEncode`/`RecordCharsetEncoder`/`Us7AsciiCharsetCodec.encode` (write, strict) in
`common/`."

Add a short section after "## Deployment":

```markdown
## Baseline for other projects

`docs/baseline/spring-boot-baseline.md` holds the numbered rules other EPMM Spring Boot
services follow (in their own repos — no shared starter), with this repo as the reference
implementation; `docs/baseline/adoption-migration-guide.md` is the phased migration plan.
When changing exception advice, metrics, charset codec, or config contracts here, keep the
baseline doc in sync — every rule cites a file in this repo.
```

- [ ] **Step 2: Final verification**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`, all tests green (hardening suite + 10 new charset tests).

Run: `git log --oneline | head -8` — expect the five commits of this plan on top of the hardening commits.

- [ ] **Step 3: Commit**

```bash
git add CLAUDE.md
git commit -m "docs: point CLAUDE.md at the baseline docs; document write-path charset machinery"
```

---

## Plan Self-Review (completed at write time)

- **Spec coverage:** spec §5 encoder → Tasks 1-2 (strict encode, annotation, record processor, round-trip + failure tests); spec §3 baseline doc → Task 3 (four rule groups, rule format with why/reference/prevented mistake); spec §4 migration guide → Task 4 (Phases 0-4, per-phase exit evidence, copyable checklist); spec §6 verification (docs cite real files, checklist ↔ rules consistency) → Task 3 Step 2 + Task 4 Step 2; CLAUDE.md accuracy → Task 5.
- **Placeholder scan:** the single `❓CONFIRM` in the baseline doc §3.2 is a deliberate spec-mandated honesty marker (spec §5 "carries a ❓CONFIRM-style note until exercised"), not a plan placeholder.
- **Type consistency:** `encode(String, String)` defined Task 1, consumed Task 2 and cited Task 3; `toParams(Object) → Map<String,Object>` defined Task 2, cited Task 3 rule 3.2; rule numbers 1.1–4.10 (23 rules) match between Task 3 and Task 4's table.
