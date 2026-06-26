# Extract & Targeted-Fix EPMM PM Certify — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Materialize the EPMM PM Certify skeleton from `spring_boot_skeleton_epmm_v23_consolidated.md` into a real, compiling Maven project at the repo root, then apply four contract-preserving best-practice fixes.

**Architecture:** Layered Spring Boot 3.5 service (controller → service → repository → Oracle) with an `ApiResponse` envelope, AOP metrics, Caffeine cache, and Resilience4j. Extraction is done first to reach a green build; each fix then lands as its own reviewable, independently-buildable commit.

**Tech Stack:** Java 17, Spring Boot 3.5.0, Maven, Lombok, Spring Data JPA (Oracle), Micrometer/Prometheus, Resilience4j, springdoc-openapi. Tests: JUnit 5 + Mockito (via `spring-boot-starter-test`).

## Global Constraints

- **Java 17, Spring Boot 3.5.0** — do **not** change versions or add dependencies. The version upgrade is an out-of-scope follow-up.
- **Project root = repo root** `D:\Dev\epmm-pmcertify`: `pom.xml`, `Dockerfile`, `.dockerignore`, `k8s/` at root; Java under `src/main/java/com/tsmc/pmc/`; resources under `src/main/resources/`; tests under `src/test/java/com/tsmc/pmc/`.
- **Source of truth for verbatim file contents** is `spring_boot_skeleton_epmm_v23_consolidated.md`. Each `## NN. \`path\`` heading owns the code block beneath it. Copy block contents exactly except where a step says otherwise.
- **Preserve external contracts unchanged:** the `ApiResponse<T>` envelope shape `{success, result, err}`; the URL prefix `/rs/EpmmPmCertify/api/v1/...`; all endpoint request/response behavior.
- **Verification scope: compile + package only** (`mvn -B clean package`), not application boot — booting requires a live Oracle DB (`ddl-auto: validate`). All tests added here are plain Mockito/`SimpleMeterRegistry` unit tests with **no** Spring context and **no** DB.
- **Build command** (Windows): `mvn -B clean package`. Equivalent after Task 1 Step 5: `.\mvnw.cmd -B clean package`.
- **Every commit message must end with the two trailers** used in the baseline commit:
  ```
  Co-Authored-By: Claude Opus 4.8 <noreply@anthropic.com>
  Claude-Session: https://claude.ai/code/session_015on9kDVL5TYTaqZf2F6Dxk
  ```
- Work happens on the existing branch `spring-boot-best-practices-fixes`.

---

### Task 1: Extract the skeleton into a compiling Maven project

Materialize every artifact from the document into the repo-root Maven layout and reach `BUILD SUCCESS`. This task **includes fix F2** (the `import ... as ...` compile blocker) because the project cannot compile without it.

**Files:**
- Create: `pom.xml`, `Dockerfile`, `.dockerignore`, `k8s/*.yaml`, `src/main/resources/application.yaml`, `src/main/resources/logback-spring.xml`, and 41 `.java` files under `src/main/java/com/tsmc/pmc/` (mapping below).
- Modify (F2): `controller/ExamConfigController.java`, `controller/ExamResultController.java`, `controller/CertifiedUserController.java`.

**Interfaces:**
- Consumes: nothing (first task).
- Produces: a buildable project. Key types later tasks rely on — `service.ExamResultService` (ctor `(ExamResultRepository, SignOffClient, ExamMetrics)` *pre-refactor*), `service.ExamConfigService`, `service.CertifiedUserService`, `metrics.CatalogMetrics`, `metrics.QualificationMetrics`, `entity.ExamResultEntity` (Lombok `@Getter/@Setter`, `Integer score`, `String signOffStatus`, `Long id`), `dto.exam.ExamResultDto` (10-arg record), `dto.exam.ExamResultCreateRequest` (`(String tsmcAcctName, String gmpTypeName, String prdctyFunction, String formNo, Integer score, Instant examTime, String updateUser)`), `client.SignOffRequest`/`SignOffResponse`, `repository.ExamResultRepository.updateSignOffStatus(Long, String, Instant)`.

- [ ] **Step 1: Create the build/config/container files**

Copy each document section's code block verbatim into these paths:

| Target path (repo root) | Document section |
|---|---|
| `pom.xml` | §2 |
| `src/main/resources/application.yaml` | §3 |
| `src/main/resources/logback-spring.xml` | §4 |
| `Dockerfile` | §56 |
| `.dockerignore` | §57 |
| `k8s/configmap.yaml` | §58 |
| `k8s/deployment.yaml` | §59 |
| `k8s/service.yaml` | §60 |
| `k8s/virtualservice.yaml` | §61 |

- [ ] **Step 2: Create the 41 Java source files**

All paths are under `src/main/java/com/tsmc/pmc/`. Copy each section's code block verbatim:

| Target path (under `src/main/java/com/tsmc/pmc/`) | Section | | Target path | Section |
|---|---|---|---|---|
| `Application.java` | §5 | | `dto/examcfg/ExamConfigDto.java` | §37 |
| `client/SignOffClient.java` | §45 | | `dto/examcfg/ExamConfigCreateRequest.java` | §38 |
| `client/SignOffRequest.java` | §46 | | `dto/examcfg/ExamConfigBatchRequest.java` | §39 |
| `client/SignOffResponse.java` | §47 | | `dto/user/GroupCertification.java` | §42 |
| `common/ApiResponse.java` | §6 | | `dto/user/CertifiedUserRow.java` | §43 |
| `common/ApiResponseAdvice.java` | §7 | | `dto/user/GroupUserCertificationView.java` | §44 |
| `common/GlobalExceptionHandler.java` | §8 | | `entity/ExamConfigEntity.java` | §32 |
| `common/RequestLoggingFilter.java` | §9 | | `entity/ExamResultEntity.java` | §33 |
| `common/CharsetDecode.java` | §10 | | `exception/BusinessException.java` | §13 |
| `common/Us7AsciiCharsetCodec.java` | §11 | | `metrics/Tracked.java` | §48 |
| `common/RecordCharsetDecoder.java` | §12 | | `metrics/TrackedAspect.java` | §49 |
| `config/OpenApiConfig.java` | §14 | | `metrics/ServiceMetrics.java` | §50 |
| `config/HistogramBucketsConfig.java` | §15 | | `metrics/ExamMetrics.java` | §51 |
| `config/MeterTagFilterConfig.java` | §16 | | `metrics/CatalogMetrics.java` | §52 |
| `config/HttpFilterConfig.java` | §17 | | `metrics/QualificationMetrics.java` | §53 |
| `config/CacheConfig.java` | §18 | | `metrics/JdbcMetrics.java` | §54 |
| `config/AsyncConfig.java` | §19 | | `metrics/ReconcileLagMetrics.java` | §55 |
| `config/Resilience4jConfig.java` | §20 | | `repository/ExamConfigRepository.java` | §29 |
| `controller/InfoController.java` | §21 | | `repository/ExamResultRepository.java` | §30 |
| `controller/ExamConfigController.java` | §22 | | `repository/CertifiedUserRepository.java` | §31 |
| `controller/ExamResultController.java` | §23 | | `service/ExamConfigService.java` | §25 |
| `controller/CertifiedUserController.java` | §24 | | `service/ExamResultService.java` | §26 |
| `dto/PageResponse.java` | §34 | | `service/CertifiedUserService.java` | §27 |
| `dto/exam/ExamResultDto.java` | §40 | | `service/ReconcileService.java` | §28 |
| `dto/exam/ExamResultCreateRequest.java` | §41 | | | |
| `dto/examcfg/AvailableExamForm.java` | §35 | | | |
| `dto/examcfg/AvailableExamFormView.java` | §36 | | | |

- [ ] **Step 3: Apply fix F2 — remove invalid import aliasing in the three controllers**

In each of `controller/ExamConfigController.java`, `controller/ExamResultController.java`, and `controller/CertifiedUserController.java`:

1. **Delete** this import line (Java has no import aliasing — it does not compile):
   ```java
   import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;
   ```
2. **Replace every** annotation usage `@SwaggerApiResponse(` with the fully-qualified name:
   ```java
   @io.swagger.v3.oas.annotations.responses.ApiResponse(
   ```
   Leave the unqualified `ApiResponse` (our envelope, `com.tsmc.pmc.common.ApiResponse`) and the existing `import ...responses.ApiResponses;` untouched.

- [ ] **Step 4: Generate the Maven wrapper**

Run: `mvn -N wrapper:wrapper`
Expected: creates `mvnw`, `mvnw.cmd`, and `.mvn/wrapper/maven-wrapper.properties`. (Requires JDK 17 + Maven 3.9+ on PATH.)

- [ ] **Step 5: Build and reach BUILD SUCCESS**

Run: `mvn -B clean package`
Expected: `BUILD SUCCESS`; produces `target/epmm-pm-certify-1.0.0.jar`. No tests run yet (none exist).

The only intentional change from the verbatim document is the F2 fix in Step 3. If the compiler reports **other** errors, they originate from the verbatim source — fix each one minimally **without changing runtime behavior** (e.g., a stray unused import or an obvious typo) and list every such change in the Step 6 commit body. Do not make design changes here; if anything beyond a mechanical compile fix seems required, stop and surface it before continuing.

- [ ] **Step 6: Commit**

```bash
git add -A
git commit -m "chore: extract EPMM PM Certify skeleton into a compiling Maven project

Materialize all 41 Java files, resources, Dockerfile, and k8s manifests from
spring_boot_skeleton_epmm_v23_consolidated.md into the repo-root Maven layout.
Applies fix F2: replace the invalid 'import ... as SwaggerApiResponse' aliasing
in the three annotated controllers with fully-qualified Swagger annotations so
the project compiles."
# (append the two required trailers)
```

---

### Task 2: Fix F1 — extract `ExamResultWriter` and correct the transaction boundary

`ExamResultService.submit()` self-invokes `this.saveResult()` / `this.markSignOffStatus()` — both `protected` + `REQUIRES_NEW`. Self-invocation bypasses the Spring proxy and non-public `@Transactional` is ignored, so the new-transaction semantics never apply. Move both writes into a separate injected bean whose public methods are reached through the proxy.

**Files:**
- Create: `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java`
- Modify: `src/main/java/com/tsmc/pmc/service/ExamResultService.java` (full rewrite below)
- Test: `src/test/java/com/tsmc/pmc/service/ExamResultServiceTest.java`

**Interfaces:**
- Consumes: `ExamResultRepository.save(ExamResultEntity)`, `ExamResultRepository.updateSignOffStatus(Long, String, Instant)`, `ExamResultCreateRequest`, `ExamResultEntity` (Lombok setters/getters), `SignOffClient.requestSignOff(SignOffRequest)`, `SignOffResponse.success()/message()`, `ExamMetrics.signoffOutcome(String)`.
- Produces:
  - `ExamResultWriter` (`@Service`) with `public ExamResultEntity saveResult(ExamResultCreateRequest)` and `public void markSignOffStatus(Long, String)`, both `@Transactional(REQUIRES_NEW)`.
  - `ExamResultService` new constructor `(ExamResultRepository repo, ExamResultWriter writer, SignOffClient signOffClient, ExamMetrics examMetrics)`; `submit` is non-transactional and delegates through `writer`; read methods `list`/`get` carry `@Transactional(readOnly = true)`.

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/service/ExamResultServiceTest.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.client.SignOffClient;
import com.tsmc.pmc.client.SignOffRequest;
import com.tsmc.pmc.client.SignOffResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.metrics.ExamMetrics;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamResultServiceTest {

    @Mock ExamResultRepository repo;
    @Mock ExamResultWriter writer;
    @Mock SignOffClient signOffClient;
    @Mock ExamMetrics examMetrics;

    private ExamResultService service() {
        return new ExamResultService(repo, writer, signOffClient, examMetrics);
    }

    private ExamResultEntity entity(Long id, int score, String signOffStatus) {
        ExamResultEntity e = new ExamResultEntity();
        e.setId(id);
        e.setScore(score);
        e.setSignOffStatus(signOffStatus);
        return e;
    }

    private ExamResultCreateRequest request(int score, String acct) {
        return new ExamResultCreateRequest(acct, "GMP01", "F-LITHO-01", "FORM-A1",
                score, Instant.now(), acct);
    }

    @Test
    void submit_passingScore_attemptsSignOffThroughWriter() {
        when(writer.saveResult(any())).thenReturn(entity(1L, 85, "PENDING"));
        when(signOffClient.requestSignOff(any(SignOffRequest.class)))
                .thenReturn(new SignOffResponse(true, "ok"));

        service().submit(request(85, "ALICE"));

        verify(writer).saveResult(any());
        verify(signOffClient).requestSignOff(any(SignOffRequest.class));
        verify(writer).markSignOffStatus(1L, "SIGNED");
    }

    @Test
    void submit_failingScore_skipsSignOff() {
        when(writer.saveResult(any())).thenReturn(entity(2L, 50, "NOT_REQUIRED"));

        service().submit(request(50, "BOB"));

        verify(writer).saveResult(any());
        verifyNoInteractions(signOffClient);
        verify(writer, never()).markSignOffStatus(anyLong(), anyString());
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `mvn -B test -Dtest=ExamResultServiceTest`
Expected: **compilation failure** — `ExamResultWriter` does not exist and `ExamResultService` has no 4-arg constructor. (This is the red state.)

- [ ] **Step 3: Create `ExamResultWriter`**

Create `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Persistence collaborator for exam-result writes.
 *
 * Lives as a SEPARATE bean (not private methods on ExamResultService) so that
 * REQUIRES_NEW propagation is actually applied by the Spring proxy — self-invoked
 * and non-public @Transactional methods are silently ignored.
 */
@Service
public class ExamResultWriter {

    private static final int PASSING_SCORE = 80;

    private final ExamResultRepository repo;

    public ExamResultWriter(ExamResultRepository repo) {
        this.repo = repo;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExamResultEntity saveResult(ExamResultCreateRequest req) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(req.tsmcAcctName());
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setScore(req.score());
        e.setExamTime(req.examTime() != null ? req.examTime() : Instant.now());
        e.setSignOffStatus(req.score() >= PASSING_SCORE ? "PENDING" : "NOT_REQUIRED");
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return repo.save(e);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSignOffStatus(Long id, String status) {
        repo.updateSignOffStatus(id, status, Instant.now());
    }
}
```

- [ ] **Step 4: Rewrite `ExamResultService`**

Replace the entire contents of `src/main/java/com/tsmc/pmc/service/ExamResultService.java` with:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.client.SignOffClient;
import com.tsmc.pmc.client.SignOffRequest;
import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.dto.exam.ExamResultDto;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.ExamMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExamResultService {

    private static final Logger log = LoggerFactory.getLogger(ExamResultService.class);

    private final ExamResultRepository repo;
    private final ExamResultWriter writer;
    private final SignOffClient signOffClient;
    private final ExamMetrics examMetrics;

    public ExamResultService(ExamResultRepository repo,
                             ExamResultWriter writer,
                             SignOffClient signOffClient,
                             ExamMetrics examMetrics) {
        this.repo = repo;
        this.writer = writer;
        this.signOffClient = signOffClient;
        this.examMetrics = examMetrics;
    }

    @Tracked
    @Transactional(readOnly = true)
    public PageResponse<ExamResultDto> list(String acctName, String gmp, String func, Pageable pageable) {
        return PageResponse.of(repo.searchPaged(acctName, gmp, func, pageable).map(this::toDto));
    }

    @Tracked
    @Transactional(readOnly = true)
    public ExamResultDto get(Long id) {
        return repo.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new BusinessException(
                        "ExamResultService.get.failed.: not found id=" + id));
    }

    /**
     * Orchestration only — intentionally NOT @Transactional, so no DB transaction is
     * held across the external sign-off call. The actual writes run in their own
     * REQUIRES_NEW transactions inside ExamResultWriter (reached through the proxy).
     * A failed sign-off does not roll back the saved result; it stays PENDING for the
     * hourly ReconcileService to retry.
     */
    @Tracked
    public ExamResultDto submit(ExamResultCreateRequest req) {
        ExamResultEntity savedEntity = writer.saveResult(req);
        ExamResultDto saved = toDto(savedEntity);
        if ("PENDING".equals(saved.signOffStatus())) {
            attemptSignOff(saved);
        }
        return saved;
    }

    private void attemptSignOff(ExamResultDto saved) {
        try {
            var resp = signOffClient.requestSignOff(new SignOffRequest(
                    saved.id(),
                    saved.tsmcAcctName(),
                    saved.gmpTypeName(),
                    saved.prdctyFunction(),
                    saved.formNo()));
            if (resp.success()) {
                examMetrics.signoffOutcome("success");
                writer.markSignOffStatus(saved.id(), "SIGNED");
            } else {
                examMetrics.signoffOutcome("failed");
                log.warn("Sign-off rejected for id={}: {}", saved.id(), resp.message());
            }
        } catch (Exception e) {
            examMetrics.signoffOutcome("failed");
            log.warn("Sign-off failed for id={}: {} — reconcile will retry", saved.id(), e.getMessage());
            // Do NOT rethrow. The caller already has a successful save.
        }
    }

    private ExamResultDto toDto(ExamResultEntity e) {
        return new ExamResultDto(
                e.getId(),
                e.getTsmcAcctName(),
                e.getGmpTypeName(),
                e.getPrdctyFunction(),
                e.getFormNo(),
                e.getScore(),
                e.getExamTime(),
                e.getSignOffStatus(),
                e.getUpdateUser(),
                e.getUpdateTime());
    }
}
```

Behavior is identical to the original: sign-off is attempted exactly when score ≥ 80 (now keyed off the resulting `PENDING` status, which `ExamResultWriter` sets from the same threshold), runs outside any DB transaction, and a sign-off failure never rolls back the save.

- [ ] **Step 5: Run the test and full build to verify they pass**

Run: `mvn -B test -Dtest=ExamResultServiceTest`
Expected: PASS (2 tests).
Run: `mvn -B clean package`
Expected: `BUILD SUCCESS`.

- [ ] **Step 6: Commit**

```bash
git add -A
git commit -m "fix(F1): extract ExamResultWriter to make REQUIRES_NEW transactions apply

ExamResultService.submit() self-invoked protected @Transactional(REQUIRES_NEW)
methods, which the Spring proxy ignores. Move saveResult/markSignOffStatus into
a separate injected ExamResultWriter bean (public, REQUIRES_NEW); submit() is now
non-transactional orchestration and read methods carry method-level readOnly.
Adds a Mockito unit test for the submit orchestration. Behavior preserved."
# (append the two required trailers)
```

---

### Task 3: Fix F3 — remove high-cardinality `sect_id` metric tags

`CatalogMetrics` and `QualificationMetrics` tag timers/counters/summaries by `sect_id` (unbounded), a Micrometer cardinality anti-pattern. Drop the `sect_id` dimension; keep the bounded `outcome` tag. Per-method latency remains covered by the `@Tracked` `app.service.duration` timer.

**Files:**
- Modify: `src/main/java/com/tsmc/pmc/metrics/CatalogMetrics.java` (full rewrite below)
- Modify: `src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java` (full rewrite below)
- Modify: `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` (2 call sites)
- Modify: `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java` (3 call sites)
- Test: `src/test/java/com/tsmc/pmc/metrics/MetricsCardinalityTest.java`

**Interfaces:**
- Consumes: `io.micrometer.core.instrument.simple.SimpleMeterRegistry` (test only).
- Produces (new signatures later code calls):
  - `CatalogMetrics.queryTimer(String outcome)`, `CatalogMetrics.resultSize()`
  - `QualificationMetrics.queryTimer(String outcome)`, `QualificationMetrics.rowsReturned()`, `QualificationMetrics.groupsReturned()`

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/metrics/MetricsCardinalityTest.java`:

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

- [ ] **Step 2: Run the test to verify it fails**

Run: `mvn -B test -Dtest=MetricsCardinalityTest`
Expected: **compilation failure** — `queryTimer(String)` does not exist (current signature is `queryTimer(String, String)`).

- [ ] **Step 3: Rewrite `CatalogMetrics`**

Replace the entire contents of `src/main/java/com/tsmc/pmc/metrics/CatalogMetrics.java` with:

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * v23 §18 — dedicated metrics for the catalog query path.
 * SLO buckets: 250ms..8s — sized for actual catalog latency.
 * Note: tagged only by bounded dimensions (outcome). sect_id is intentionally NOT
 * a tag — it is unbounded and would explode metric cardinality (fix F3).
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

    public Timer queryTimer(String outcome) {
        return Timer.builder("app.catalog.query.duration")
                .description("Catalog query duration by outcome")
                .tag("outcome", outcome)
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public DistributionSummary resultSize() {
        return DistributionSummary.builder("app.catalog.result.size")
                .description("Catalog query result-set row count")
                .baseUnit("rows")
                .serviceLevelObjectives(50, 200, 500, 1000, 2000, 5000)
                .publishPercentileHistogram(true)
                .register(registry);
    }
}
```

- [ ] **Step 4: Rewrite `QualificationMetrics`**

Replace the entire contents of `src/main/java/com/tsmc/pmc/metrics/QualificationMetrics.java` with:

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

- [ ] **Step 5: Update the call sites**

In `src/main/java/com/tsmc/pmc/service/ExamConfigService.java`, inside `findCatalogBySect`:

- Change `catalogMetrics.resultSize(sectId).record(result.size());`
  to `catalogMetrics.resultSize().record(result.size());`
- Change `sample.stop(catalogMetrics.queryTimer(sectId, outcome));`
  to `sample.stop(catalogMetrics.queryTimer(outcome));`

In `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java`, inside `findGroupCertificationsForSection`:

- Change `qualMetrics.rowsReturned(sectId).increment(rows.size());`
  to `qualMetrics.rowsReturned().increment(rows.size());`
- Change `qualMetrics.groupsReturned(sectId).increment(result.size());`
  to `qualMetrics.groupsReturned().increment(result.size());`
- Change `sample.stop(qualMetrics.queryTimer(sectId, outcome));`
  to `sample.stop(qualMetrics.queryTimer(outcome));`

(`sectId` is still used elsewhere in both methods — for the repository calls — so its parameter stays.)

- [ ] **Step 6: Run the test and full build to verify they pass**

Run: `mvn -B test -Dtest=MetricsCardinalityTest`
Expected: PASS (2 tests).
Run: `mvn -B clean package`
Expected: `BUILD SUCCESS` (also re-runs `ExamResultServiceTest`).

- [ ] **Step 7: Commit**

```bash
git add -A
git commit -m "fix(F3): drop unbounded sect_id tag from catalog/qualification metrics

sect_id is high-cardinality; tagging timers, counters, and summaries by it
explodes the Micrometer/Prometheus time-series count. Remove the sect_id
dimension (keep bounded outcome tag); per-method latency is still captured by
the @Tracked app.service.duration timer. Updates the five service call sites."
# (append the two required trailers)
```

---

### Task 4: Fix F4 — remove the dead `ApiResponseAdvice`

Every controller already returns `ApiResponse<T>`, so `ApiResponseAdvice.beforeBodyWrite` is a no-op `ResponseBodyAdvice` that runs on every response. Remove it.

**Files:**
- Delete: `src/main/java/com/tsmc/pmc/common/ApiResponseAdvice.java`

**Interfaces:**
- Consumes: nothing. Produces: nothing (pure deletion; response bodies unchanged).

- [ ] **Step 1: Confirm nothing references it**

Search the codebase for `ApiResponseAdvice`.
Expected: the only match is the file itself (`common/ApiResponseAdvice.java`). If anything else references it, stop and surface it.

- [ ] **Step 2: Delete the file**

Run: `git rm src/main/java/com/tsmc/pmc/common/ApiResponseAdvice.java`

- [ ] **Step 3: Build to verify nothing breaks**

Run: `mvn -B clean package`
Expected: `BUILD SUCCESS`. All controllers still return the `ApiResponse` envelope (unchanged), and all prior tests still pass.

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "fix(F4): remove dead ApiResponseAdvice

Every controller already returns ApiResponse<T>, so this ResponseBodyAdvice's
beforeBodyWrite was a no-op executed on every response. Removing it has no
effect on response bodies."
# (append the two required trailers)
```

---

### Task 5: Update `CLAUDE.md` to reflect the extracted project

`CLAUDE.md` currently states the project exists only inside the consolidated `.md`. After Tasks 1–4 that is no longer true — update the guidance so future sessions build the real tree.

**Files:**
- Modify: `CLAUDE.md`

**Interfaces:** docs only.

- [ ] **Step 1: Replace the "Repository state" section**

Replace the section that begins `## Repository state — read this first` and its following paragraphs (down to, but not including, `## Commands (apply to the extracted project)`) with:

```markdown
## Repository state — read this first

The service now exists as a **real, buildable Maven project at the repo root**
(`pom.xml`, `src/main/java/com/tsmc/pmc/...`, `src/main/resources/`, `k8s/`,
`Dockerfile`), extracted from `spring_boot_skeleton_epmm_v23_consolidated.md`.
That consolidated document is retained as the **historical skeleton / design
reference** (its `## NN. \`path\`` sections map to the extracted files), but the
extracted tree is now the working source of truth — make code changes there.

Targeted best-practice fixes have been applied on top of the verbatim extraction
(see `docs/superpowers/specs/2026-06-27-spring-boot-best-practices-review-and-targeted-fixes-design.md`):
sign-off writes moved into `ExamResultWriter` so `REQUIRES_NEW` actually applies;
the invalid `import ... as` aliasing replaced; `sect_id` removed from metric tags;
the dead `ApiResponseAdvice` deleted.
```

- [ ] **Step 2: Update the Commands section note**

In the `## Commands (apply to the extracted project)` section, replace the closing paragraph that begins `The document references \`./mvnw\` everywhere, but the wrapper is not listed` with:

```markdown
The Maven wrapper (`mvnw` / `mvnw.cmd`) is generated and committed, so
`./mvnw -B clean package` works without a system Maven. Deploy/verify/rollback
runbooks remain in document sections 62–64.
```

- [ ] **Step 3: Commit**

```bash
git add CLAUDE.md
git commit -m "docs: update CLAUDE.md for the extracted, fixed project"
# (append the two required trailers)
```

---

## Self-Review

**1. Spec coverage** (against `2026-06-27-spring-boot-best-practices-review-and-targeted-fixes-design.md`):
- F1 (transaction boundary) → Task 2. ✓
- F2 (import compile blocker) → Task 1 Step 3. ✓
- F3 (metric cardinality) → Task 3. ✓
- F4 (dead advice) → Task 4. ✓
- F5/F6 (envelope, packaging) → no-change decisions; honored by "preserve contracts" constraint and by keeping package-by-layer during extraction. ✓
- F7 (version EOL) → explicitly out of scope; Global Constraints forbid version changes. ✓
- Extraction & verification plan (spec §6) → Task 1 + the `mvn -B clean package` gate on every task. ✓
- Acceptance criteria (spec §8) → real Maven project (T1), green build (all tasks), `ExamResultWriter` + non-transactional `submit` + no `protected @Transactional` (T2), no `import ... as` (T1 S3), no `sect_id` tag (T3), `ApiResponseAdvice` gone (T4), envelope/URLs/behavior unchanged (constraints). ✓
- Doc sync (CLAUDE.md) → Task 5 (beyond spec acceptance, but keeps guidance accurate after the structural change). ✓

**2. Placeholder scan:** No TBD/TODO/"handle errors"/"similar to". Task 1 Step 5's "fix residual compile errors" is bounded to mechanical, behavior-preserving fixes with a stop-and-surface clause — not a placeholder for unspecified work. ✓

**3. Type consistency:** `ExamResultWriter.saveResult` returns `ExamResultEntity` (consumed by `ExamResultService.submit` → `toDto`); constructor `(ExamResultRepository, ExamResultWriter, SignOffClient, ExamMetrics)` matches the test's `service()` helper; metric methods `queryTimer(String)`, `resultSize()`, `rowsReturned()`, `groupsReturned()` match the Task 3 call-site edits and the Task 3 test; `ExamResultCreateRequest` 7-arg constructor matches §41. ✓

No issues found.

---

## Execution Handoff

(Provided by the writing-plans skill after save — see chat.)
