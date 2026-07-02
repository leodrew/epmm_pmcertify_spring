# Spring Boot 3.5 Hardening & App-Side DB Tuning — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement `docs/superpowers/specs/2026-07-02-spring-boot-3.5-hardening-and-db-tuning-design.md` — bump to Boot 3.5.16, fix the Hikari/Hibernate autocommit contract bug, right-size the pool, sanitize the error contract, remove dead/inert code, and build a no-Docker test suite.

**Architecture:** Existing layered Spring MVC service (controller → service → Spring Data JPA → Oracle) at repo root. All changes are in-place; no new modules. Tests run against in-memory H2 under a `test` profile that bypasses HikariCP (`SimpleDriverDataSource`) so Oracle-only pool/driver settings never touch H2.

**Tech Stack:** Java 17, Spring Boot 3.5.16, Spring Data JPA (Hibernate 6.6.x via BOM), Caffeine, Resilience4j 2.3.0, springdoc 2.8.9, H2 (test only), JUnit 5 + Mockito + MockMvc.

## Global Constraints

- The `{success, result, err}` envelope shape, all URL prefixes (`/rs/EpmmPmCertify/api/v1/...`), and **success-path response bodies are byte-for-byte unchanged**. Only error bodies change, per spec §4.3.
- Error message convention stays `<ClassName>.<methodName>.failed.: <reason>`.
- No `server.servlet.context-path` — actuator must stay at root.
- `./mvnw -B clean package` must be green at the end of every task (run from repo root in Git Bash; on PowerShell use `.\mvnw.cmd`).
- Java 17 syntax only. Constructor injection only — never field injection.
- Every mutation on the catalog keeps `@CacheEvict(value = CATALOG_BY_SECT, allEntries = true)`.
- Commit after every task with the message given in the task. Never amend, never skip hooks.
- The two native TSMC queries are **never executed by tests** (Oracle-only SQL, unverified schema).

---

### Task 1: Commit in-flight work and create the hardening branch

The working tree on `fix/qualification-all-cert-all-forms` holds the finished catalog-query wiring (modified `src/main/java/com/tsmc/pmc/repository/ExamConfigRepository.java`, `CLAUDE.md`, plus untracked reference files `examConfigCataLog.sql` and `examResultCatalog.sql`). Spec §4 says this commits first, then hardening branches from it.

**Files:**
- No source edits. Git only.

- [ ] **Step 1: Verify the expected dirty state**

Run: `git status --short`
Expected (exactly these four paths, no others):
```
 M CLAUDE.md
 M src/main/java/com/tsmc/pmc/repository/ExamConfigRepository.java
?? examConfigCataLog.sql
?? examResultCatalog.sql
```
If anything else appears, STOP and ask the user.

- [ ] **Step 2: Commit the in-flight work on the current branch**

```bash
git add CLAUDE.md src/main/java/com/tsmc/pmc/repository/ExamConfigRepository.java examConfigCataLog.sql examResultCatalog.sql
git commit -m "feat(catalog): wire findCatalogBySect to real TSMC tables; add reference SQL"
```

- [ ] **Step 3: Verify the build still compiles**

Run: `./mvnw -B clean package -DskipTests`
Expected: `BUILD SUCCESS`

- [ ] **Step 4: Create the hardening branch**

```bash
git checkout -b chore/spring-boot-3.5-hardening
```
Expected: `Switched to a new branch 'chore/spring-boot-3.5-hardening'`

---

### Task 2: Test infrastructure — H2 test profile + context-load smoke test

The single highest-leverage test: boot the whole Spring context (AOP, cache, resilience, scheduling, actuator wiring) without Oracle. H2 is test-scope only. The `test` profile uses `SimpleDriverDataSource` so none of the Hikari/Oracle settings in the main YAML (pool, `oracle.jdbc.*` data-source-properties) are applied to H2, and overrides `provider_disables_autocommit` to `false` so Hibernate manages autocommit normally on H2.

**Files:**
- Modify: `pom.xml` (add H2 test dependency, after the `spring-boot-starter-test` block at lines 112-116)
- Create: `src/test/resources/application-test.yaml`
- Create: `src/test/java/com/tsmc/pmc/ApplicationContextTest.java`

**Interfaces:**
- Produces: the `test` profile — every later `@SpringBootTest`/`@DataJpaTest` in this plan uses `@ActiveProfiles("test")`.

- [ ] **Step 1: Add the H2 dependency (version managed by the Boot BOM — no `<version>` tag)**

In `pom.xml`, immediately after the `spring-boot-starter-test` dependency block:

```xml
        <dependency>
            <groupId>com.h2database</groupId>
            <artifactId>h2</artifactId>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 2: Create the test profile**

Create `src/test/resources/application-test.yaml`:

```yaml
# Test profile: in-memory H2, no HikariCP, no Oracle.
# - SimpleDriverDataSource bypasses ALL spring.datasource.hikari.* settings
#   (the main YAML's oracle.jdbc.* data-source-properties would break H2).
# - provider_disables_autocommit is reset to false: on H2 there is no pool
#   turning autocommit off, so Hibernate must manage it itself.
# - ddl-auto create-drop: schema generated from the two owned entities.
#   The native TSMC queries are never executed under this profile.
spring:
  datasource:
    url: jdbc:h2:mem:epmm;DB_CLOSE_DELAY=-1
    username: sa
    password: ""
    driver-class-name: org.h2.Driver
    type: org.springframework.jdbc.datasource.SimpleDriverDataSource
  jpa:
    hibernate:
      ddl-auto: create-drop
    properties:
      hibernate:
        dialect: org.hibernate.dialect.H2Dialect
        connection:
          provider_disables_autocommit: false

app:
  signoff:
    base-url: http://localhost:1/api/v1   # unreachable on purpose; never called in tests
```

- [ ] **Step 3: Write the context-load smoke test**

Create `src/test/java/com/tsmc/pmc/ApplicationContextTest.java`:

```java
package com.tsmc.pmc;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Boots the entire application context against in-memory H2 (test profile).
 * Catches broken bean wiring, invalid configuration properties, AOP/cache/
 * resilience misconfiguration — without needing Oracle.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationContextTest {

    @Test
    void contextLoads() {
        // passes if the ApplicationContext starts
    }
}
```

- [ ] **Step 4: Run it — expect failure or success, then diagnose**

Run: `./mvnw test -Dtest=ApplicationContextTest`
Expected: `BUILD SUCCESS`, `Tests run: 1, Failures: 0, Errors: 0`.
If the context fails to start, read the first `***************************  APPLICATION FAILED TO START` cause. Likely causes and fixes: a property placeholder without default (`${DB_USER}` — must be shadowed by the test profile's `username: sa`; check the test YAML landed under `src/test/resources/`), or dialect mismatch (check `H2Dialect` override took effect).

- [ ] **Step 5: Run the whole suite and the packaging**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`; existing tests (`ExamResultServiceTest`, `MetricsCardinalityTest`) plus the new one all pass: `Tests run: 5`.

- [ ] **Step 6: Commit**

```bash
git add pom.xml src/test/resources/application-test.yaml src/test/java/com/tsmc/pmc/ApplicationContextTest.java
git commit -m "test: H2 test profile + full context-load smoke test (no Docker)"
```

---

### Task 3: Dependency currency — 3.5.16, unpin BOM-managed artifacts, bump springdoc/resilience4j

Spec §4.1. The Boot BOM (inherited from `spring-boot-starter-parent`) manages `caffeine`, `lombok`, `org.hibernate.orm:*`, and `com.oracle.database.jdbc:ojdbc11` — local pins are dropped so the BOM decides (this fixes the Hibernate 6.4.4/6.6.x module mixing, defect D6). springdoc and resilience4j are NOT BOM-managed — they get explicit compatible versions.

**Files:**
- Modify: `pom.xml`

- [ ] **Step 1: Bump the parent version (line 8)**

```xml
        <version>3.5.16</version>
```

- [ ] **Step 2: Replace the properties block (lines 19-30)**

```xml
    <properties>
        <java.version>17</java.version>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>

        <!-- Not managed by the Boot BOM — explicit versions required.
             springdoc 2.8.x is the Boot 3.4/3.5-compatible line. -->
        <springdoc.version>2.8.9</springdoc.version>
        <resilience4j.version>2.3.0</resilience4j.version>
    </properties>
```

(`caffeine.version`, `lombok.version`, `oracle.jdbc.version`, `hibernate-micrometer.version` are deleted — `${lombok.version}` used by the compiler plugin still resolves, because `spring-boot-dependencies` defines that property.)

- [ ] **Step 3: Remove the `<version>` tags from BOM-managed dependencies**

- `caffeine` (was `<version>${caffeine.version}</version>`) — delete the version line.
- `hibernate-micrometer` (was `<version>${hibernate-micrometer.version}</version>`) — delete the version line.
- `ojdbc11` (was `<version>${oracle.jdbc.version}</version>`) — delete the version line.
- `lombok` (was `<version>${lombok.version}</version>`) — delete the version line, keep `<scope>provided</scope>`.
- Keep `${lombok.version}` inside the `maven-compiler-plugin` `annotationProcessorPaths` — it now resolves from the parent BOM property.

- [ ] **Step 4: Verify resolution of the previously-pinned artifacts**

Run: `./mvnw -q dependency:tree -Dincludes=org.hibernate.orm,com.oracle.database.jdbc,com.github.ben-manes.caffeine`
Expected: `hibernate-core` and `hibernate-micrometer` at the SAME 6.6.x version; `ojdbc11` resolved at the BOM's 23.x version; caffeine 3.x.
Fallback: if `ojdbc11` fails to resolve without a version (BOM not managing it), restore the pin exactly as before (`<oracle.jdbc.version>23.3.0.23.09</oracle.jdbc.version>` + the `<version>` tag) and note it in the commit body — that keeps behavior identical, which is acceptable.

- [ ] **Step 5: Full build**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`, `Tests run: 5`. If springdoc 2.8.9 shows API breakage at compile (it should not — `@ParameterObject` and `GroupedOpenApi` are stable), report the exact error rather than downgrading silently.

- [ ] **Step 6: Commit**

```bash
git add pom.xml
git commit -m "build: Boot 3.5.16; drop BOM-managed pins; springdoc 2.8.9, resilience4j 2.3.0"
```

---

### Task 4: Database-side config fixes (D1 autocommit bug, pool right-sizing)

Spec §4.2. Pure YAML change; verified by the context test (config binding) and eyeball diff. The autocommit line is the one true defect: `provider_disables_autocommit: true` without `hikari.auto-commit: false` silently breaks `@Transactional` rollback.

**Files:**
- Modify: `src/main/resources/application.yaml:40-56` (hikari block)

- [ ] **Step 1: Replace the `hikari:` block (lines 40-56) with**

```yaml
    hikari:                                    # v23 §9
      pool-name: epmm-hikari
      auto-commit: false                       # REQUIRED pair of hibernate.connection.provider_disables_autocommit=true
      maximum-pool-size: 20                    # fixed, right-sized: read-heavy + cached service
      minimum-idle: 20                         # = max ⇒ fixed pool (no resize latency)
      connection-timeout: 5000
      idle-timeout: 600000
      max-lifetime: 1800000
      keepalive-time: 300000                   # defends Oracle idle reaper; < max-lifetime
      validation-timeout: 3000
      leak-detection-threshold: 30000          # v23 §10 — log warning on long-held conns
      # NO connection-test-query: ojdbc11 is JDBC4 — Hikari uses the cheaper Connection.isValid()
      data-source-properties:
        oracle.jdbc.implicitStatementCacheSize: 50    # v23 §11.3
        oracle.jdbc.defaultRowPrefetch: 100           # v23 §11.2
        oracle.net.CONNECT_TIMEOUT: 5000
        oracle.net.READ_TIMEOUT: 30000
        oracle.jdbc.J2EE13Compliant: "true"
```

(Changes vs. before: added `auto-commit: false`; `maximum-pool-size` 60→20; `minimum-idle` 10→20; `keepalive-time` 60000→300000; removed `connection-test-query: SELECT 1 FROM DUAL`.)

- [ ] **Step 2: Build + tests**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`, `Tests run: 5`.

- [ ] **Step 3: Commit**

```bash
git add src/main/resources/application.yaml
git commit -m "fix(db): pair hikari auto-commit=false with provider_disables_autocommit; fixed pool 20; drop test query"
```

---

### Task 5: Error contract — sanitize 500 bodies, map the missing 400s (TDD)

Spec §4.3 items D2. Also closes a latent gap found during planning: `MissingServletRequestParameterException`, `MethodArgumentTypeMismatchException`, and `HttpMessageNotReadableException` currently fall into the `Exception` catch-all → **500** instead of 400. `RequestLoggingFilter` puts `traceId` into the MDC and is included in `@WebMvcTest` slices (it is a `jakarta.servlet.Filter` bean), so the `(ref: <traceId>)` suffix is testable.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java`
- Modify: `src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java`

**Interfaces:**
- Produces: error bodies `db.failed.: internal database error (ref: <traceId>)` and `unhandled.failed.: internal error (ref: <traceId>)`; new 400 mappings. Task 8 and Task 13 web tests rely on these exact strings.

- [ ] **Step 1: Write the failing web-slice test**

Create `src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java`:

```java
package com.tsmc.pmc.common;

import com.tsmc.pmc.controller.CertifiedUserController;
import com.tsmc.pmc.controller.ExamResultController;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.service.CertifiedUserService;
import com.tsmc.pmc.service.ExamResultService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({ExamResultController.class, CertifiedUserController.class})
class GlobalExceptionHandlerWebTest {

    @Autowired MockMvc mvc;
    @MockitoBean ExamResultService examResultService;
    @MockitoBean CertifiedUserService certifiedUserService;

    @Test
    void businessException_maps_to_422_with_original_message() throws Exception {
        when(examResultService.get(anyLong()))
                .thenThrow(new BusinessException("ExamResultService.get.failed.: not found id=9"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err").value("ExamResultService.get.failed.: not found id=9"));
    }

    @Test
    void dataAccessException_maps_to_500_without_leaking_oracle_text() throws Exception {
        when(examResultService.get(anyLong())).thenThrow(
                new org.springframework.dao.DataRetrievalFailureException(
                        "ORA-00942: table or view does not exist"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("db.failed.: internal database error (ref: ")))
                .andExpect(jsonPath("$.err", not(containsString("ORA-00942"))))
                .andExpect(jsonPath("$.err", not(containsString("DataRetrievalFailureException"))));
    }

    @Test
    void unexpectedException_maps_to_500_without_leaking_message() throws Exception {
        when(examResultService.get(anyLong()))
                .thenThrow(new IllegalStateException("secret internal detail"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("unhandled.failed.: internal error (ref: ")))
                .andExpect(jsonPath("$.err", not(containsString("secret"))));
    }

    @Test
    void missingRequiredParam_maps_to_400_envelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/certified-users/qualification-all"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.: missing required parameter 'sectId'")));
    }

    @Test
    void typeMismatch_maps_to_400_envelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.: parameter 'id'")));
    }

    @Test
    void malformedJsonBody_maps_to_400_envelope() throws Exception {
        mvc.perform(post("/rs/EpmmPmCertify/api/v1/exam-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ this is not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err").value("validation.failed.: malformed request body"));
    }
}
```

- [ ] **Step 2: Run to verify failures**

Run: `./mvnw test -Dtest=GlobalExceptionHandlerWebTest`
Expected: FAIL — `dataAccessException...` and `unexpectedException...` fail on body content (current handler echoes internals); `missingRequiredParam`, `typeMismatch`, `malformedJsonBody` fail with status 500 instead of 400. `businessException...` passes already.

- [ ] **Step 3: Rewrite `GlobalExceptionHandler`**

Replace the full contents of `src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java` with:

```java
package com.tsmc.pmc.common;

import com.tsmc.pmc.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

/**
 * Single advice mapping every exception into the {success,result,err} envelope.
 * Status semantics: 400 = request defects, 422 = business-rule failures
 * (BusinessException only), 500 = infrastructure failures.
 *
 * 500 bodies are deliberately generic: internals (driver/SQL error text, class
 * names, raw messages) stay in the server log, correlated by the MDC traceId
 * that RequestLoggingFilter sets; the client gets "(ref: <traceId>)" to quote
 * when reporting the problem.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadArg(IllegalArgumentException ex,
                                                          HttpServletRequest req) {
        log.warn("400 [{}] {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex,
                                                              HttpServletRequest req) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("400 [{}] validation: {}", req.getRequestURI(), msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: " + msg));
    }

    /** Constraint violations on @Validated components outside controllers. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException ex,
                                                              HttpServletRequest req) {
        log.warn("400 [{}] constraint: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage()));
    }

    /** Spring 6.1+ built-in method validation on controller params (@NotBlank etc.). */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleParamValidation(HandlerMethodValidationException ex,
                                                                   HttpServletRequest req) {
        String msg = ex.getAllErrors().stream()
                .map(MessageSourceResolvable::getDefaultMessage)
                .collect(Collectors.joining("; "));
        log.warn("400 [{}] param validation: {}", req.getRequestURI(), msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: " + msg));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex,
                                                                HttpServletRequest req) {
        log.warn("400 [{}] missing param: {}", req.getRequestURI(), ex.getParameterName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(
                        "validation.failed.: missing required parameter '" + ex.getParameterName() + "'"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                                HttpServletRequest req) {
        log.warn("400 [{}] type mismatch: {}", req.getRequestURI(), ex.getName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(
                        "validation.failed.: parameter '" + ex.getName() + "' has an invalid value"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex,
                                                              HttpServletRequest req) {
        log.warn("400 [{}] unreadable body: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: malformed request body"));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex,
                                                            HttpServletRequest req) {
        log.warn("422 [{}] business: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleDb(DataAccessException ex,
                                                      HttpServletRequest req) {
        // full detail (root cause, stack) stays server-side, keyed by traceId
        log.error("500 [{}] db: {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("db.failed.: internal database error (ref: " + traceRef() + ")"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAny(Exception ex, HttpServletRequest req) {
        log.error("500 [{}] {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("unhandled.failed.: internal error (ref: " + traceRef() + ")"));
    }

    private static String traceRef() {
        String t = MDC.get("traceId");
        return (t == null || t.isBlank()) ? "n/a" : t;
    }
}
```

- [ ] **Step 4: Run the web test — all green**

Run: `./mvnw test -Dtest=GlobalExceptionHandlerWebTest`
Expected: PASS, `Tests run: 6`.

- [ ] **Step 5: Full build**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`, `Tests run: 11`.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java
git commit -m "fix(web): sanitize 500 bodies (traceId ref); map missing-param/type-mismatch/bad-json to 400"
```

---

### Task 6: Stop wrapping infrastructure failures as 422 (TDD)

Spec §4.3 item D3. Both `CertifiedUserService.findGroupCertificationsForSection` and `ExamConfigService.findCatalogBySect` currently wrap **every** `RuntimeException` into `BusinessException` (→ 422). Change: record the `failed` metric outcome, then rethrow the original exception; `DataAccessException` reaches the handler as 500.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/service/CertifiedUserServiceTest.java`
- Modify: `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java:87-93`
- Modify: `src/main/java/com/tsmc/pmc/service/ExamConfigService.java:68-74`

**Interfaces:**
- Consumes: `QualificationMetrics`, `JdbcMetrics`, `RecordCharsetDecoder` — real instances (no mocks) built on `SimpleMeterRegistry`.
- Produces: `CertifiedUserServiceTest` — Task 11 modifies its constructor calls (adds `ExamProperties`); the test class is written here WITHOUT that param and updated in Task 11.

- [ ] **Step 1: Write the failing unit test**

Create `src/test/java/com/tsmc/pmc/service/CertifiedUserServiceTest.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.common.RecordCharsetDecoder;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.QualificationMetrics;
import com.tsmc.pmc.repository.CertifiedUserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;

import java.nio.charset.Charset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CertifiedUserServiceTest {

    @Mock CertifiedUserRepository repo;

    private CertifiedUserService service() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        return new CertifiedUserService(repo,
                new RecordCharsetDecoder(),
                new QualificationMetrics(registry),
                new JdbcMetrics(registry));
    }

    /** Simple stub of the native-query interface projection. */
    private static GroupUserCertificationView view(String gmp, String func, String emplId,
                                                   String acct, String chnsName, boolean certified) {
        byte[] ms950 = chnsName.getBytes(Charset.forName("MS950"));
        return new GroupUserCertificationView() {
            @Override public String getGmpTypeName() { return gmp; }
            @Override public String getPrdctyFunction() { return func; }
            @Override public String getEmplId() { return emplId; }
            @Override public String getTsmcAcctName() { return acct; }
            @Override public byte[] getEmplChnsName() { return ms950; }
            @Override public Boolean getIsCertified() { return certified; }
        };
    }

    @Test
    void groupsRowsByGmpAndFunction_andDecodesMs950Name() {
        when(repo.findGroupCertificationsForSection(any(), any(), any()))
                .thenReturn(List.of(
                        view("GMP01", "F-LITHO-01", "T1", "ALICE", "王小明", true),
                        view("GMP01", "F-LITHO-01", "T2", "BOB", "李大同", false),
                        view("GMP02", "F-ETCH-01", "T1", "ALICE", "王小明", true)));

        List<GroupCertification> result =
                service().findGroupCertificationsForSection("S1", null, null);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).gmpTypeName()).isEqualTo("GMP01");
        assertThat(result.get(0).userList()).hasSize(2);
        assertThat(result.get(0).userList().get(0).emplChnsName()).isEqualTo("王小明");
        assertThat(result.get(0).userList().get(1).isCertified()).isFalse();
        assertThat(result.get(1).gmpTypeName()).isEqualTo("GMP02");
    }

    @Test
    void infrastructureFailure_propagatesAsDataAccessException_not422Business() {
        when(repo.findGroupCertificationsForSection(any(), any(), any()))
                .thenThrow(new DataRetrievalFailureException("ORA-00942"));

        assertThatThrownBy(() -> service().findGroupCertificationsForSection("S1", null, null))
                .isInstanceOf(DataAccessException.class)
                .isNotInstanceOf(BusinessException.class);
    }
}
```

- [ ] **Step 2: Run to verify the second test fails**

Run: `./mvnw test -Dtest=CertifiedUserServiceTest`
Expected: `groupsRowsByGmpAndFunction...` PASSES; `infrastructureFailure...` FAILS (a `BusinessException` is thrown instead of `DataAccessException`).

- [ ] **Step 3: Fix `CertifiedUserService` (lines 87-93)**

Replace the `catch` block:

```java
        } catch (RuntimeException e) {
            outcome = "failed";
            throw e;   // infrastructure failures must surface as 500, not 422 (spec D3)
        } finally {
            sample.stop(qualMetrics.queryTimer(outcome));
        }
```

(The `BusinessException` import stays — Task 7 does not use it here, but leave the import only if still referenced; if the compiler flags it unused, remove `import com.tsmc.pmc.exception.BusinessException;`.)

- [ ] **Step 4: Fix `ExamConfigService.findCatalogBySect` (lines 68-74) the same way**

```java
        } catch (RuntimeException e) {
            outcome = "failed";
            throw e;   // infrastructure failures must surface as 500, not 422 (spec D3)
        } finally {
            sample.stop(catalogMetrics.queryTimer(outcome));
        }
```

- [ ] **Step 5: Run tests**

Run: `./mvnw test -Dtest=CertifiedUserServiceTest`
Expected: PASS, `Tests run: 2`.

- [ ] **Step 6: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/service/CertifiedUserService.java src/main/java/com/tsmc/pmc/service/ExamConfigService.java src/test/java/com/tsmc/pmc/service/CertifiedUserServiceTest.java
git commit -m "fix(service): infrastructure failures propagate as 500, not BusinessException 422"
```

---

### Task 7: Catalog max-rows cap (TDD)

Spec §4.3 item D4. Flat-list contract stays; a configurable cap fails fast with 422 (a genuine business-limit violation → `BusinessException`) instead of streaming an unbounded list.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java`
- Modify: `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` (constructor + `findCatalogBySect`)
- Modify: `src/main/resources/application.yaml` (add `app.catalog.max-rows`)

**Interfaces:**
- Produces: `ExamConfigService` constructor becomes `(ExamConfigRepository repo, CatalogMetrics catalogMetrics, JdbcMetrics jdbcMetrics, @Value("${app.catalog.max-rows:5000}") int catalogMaxRows)`. Task 10's cache test builds on the Spring context (constructor resolved automatically).

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.CatalogMetrics;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.repository.ExamConfigRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamConfigServiceTest {

    @Mock ExamConfigRepository repo;

    private ExamConfigService service(int maxRows) {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        return new ExamConfigService(repo,
                new CatalogMetrics(registry), new JdbcMetrics(registry), maxRows);
    }

    private static AvailableExamFormView view(String gmp, String func, String formNo, String flag) {
        return new AvailableExamFormView() {
            @Override public String getGmpTypeName() { return gmp; }
            @Override public String getPrdctyFunction() { return func; }
            @Override public String getFormNo() { return formNo; }
            @Override public String getConfiguredFlag() { return flag; }
        };
    }

    @Test
    void catalogWithinCap_mapsConfiguredFlagToBoolean() {
        when(repo.findCatalogBySect("S1")).thenReturn(List.of(
                view("GMP01", "F-LITHO-01", "FORM-A1", "Y"),
                view("GMP01", "F-LITHO-01", "FORM-A2", "N")));

        List<AvailableExamForm> result = service(5000).findCatalogBySect("S1");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).configured()).isTrue();
        assertThat(result.get(1).configured()).isFalse();
    }

    @Test
    void catalogExceedingCap_failsFastWith422BusinessException() {
        when(repo.findCatalogBySect("S1")).thenReturn(List.of(
                view("GMP01", "F1", "A", "Y"),
                view("GMP01", "F1", "B", "N"),
                view("GMP01", "F1", "C", "N")));

        assertThatThrownBy(() -> service(2).findCatalogBySect("S1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("exceeds app.catalog.max-rows");
    }
}
```

- [ ] **Step 2: Run to verify it does not compile / fails**

Run: `./mvnw test -Dtest=ExamConfigServiceTest`
Expected: COMPILE ERROR (constructor has no 4th parameter yet).

- [ ] **Step 3: Implement**

In `src/main/java/com/tsmc/pmc/service/ExamConfigService.java`:

Constructor (replace existing, add import `org.springframework.beans.factory.annotation.Value`):

```java
    private final ExamConfigRepository repo;
    private final CatalogMetrics catalogMetrics;
    private final JdbcMetrics jdbcMetrics;
    private final int catalogMaxRows;

    public ExamConfigService(ExamConfigRepository repo,
                             CatalogMetrics catalogMetrics,
                             JdbcMetrics jdbcMetrics,
                             @Value("${app.catalog.max-rows:5000}") int catalogMaxRows) {
        this.repo = repo;
        this.catalogMetrics = catalogMetrics;
        this.jdbcMetrics = jdbcMetrics;
        this.catalogMaxRows = catalogMaxRows;
    }
```

In `findCatalogBySect`, immediately after `List<AvailableExamFormView> views = repo.findCatalogBySect(sectId);`:

```java
            if (views.size() > catalogMaxRows) {
                throw new BusinessException(
                        "ExamConfigService.findCatalogBySect.failed.: result size " + views.size()
                                + " exceeds app.catalog.max-rows " + catalogMaxRows);
            }
```

In `src/main/resources/application.yaml`, inside the existing top-level `app:` block (before `signoff:`):

```yaml
app:
  catalog:
    max-rows: 5000                             # fail-fast cap for the unpaginated ?sectId= list
  signoff:
    ...unchanged...
```

- [ ] **Step 4: Run tests**

Run: `./mvnw test -Dtest=ExamConfigServiceTest`
Expected: PASS, `Tests run: 2`.

- [ ] **Step 5: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/service/ExamConfigService.java src/main/resources/application.yaml src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java
git commit -m "feat(catalog): configurable app.catalog.max-rows cap, fail-fast 422 on breach"
```

---

### Task 8: Bean validation on query/path params (TDD)

Spec §4.3 item D8, with one deliberate mechanism change from the spec text: on Spring Framework 6.1+ (Boot 3.5), constraint annotations on controller params trigger **built-in method validation** throwing `HandlerMethodValidationException` — do **NOT** add `@Validated` to the controllers (that would switch to the legacy AOP path and `ConstraintViolationException`). The handler for `HandlerMethodValidationException` was added in Task 5.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/controller/ParamValidationWebTest.java`
- Modify: `src/main/java/com/tsmc/pmc/controller/CertifiedUserController.java` (add `@NotBlank`, remove manual check)
- Modify: `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` (add `@NotBlank` to path vars of `get`)
- Modify: `src/main/java/com/tsmc/pmc/controller/ExamResultController.java` (add `@Positive` to `id`)

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/tsmc/pmc/controller/ParamValidationWebTest.java`:

```java
package com.tsmc.pmc.controller;

import com.tsmc.pmc.service.CertifiedUserService;
import com.tsmc.pmc.service.ExamConfigService;
import com.tsmc.pmc.service.ExamResultService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({CertifiedUserController.class, ExamConfigController.class, ExamResultController.class})
class ParamValidationWebTest {

    @Autowired MockMvc mvc;
    @MockitoBean CertifiedUserService certifiedUserService;
    @MockitoBean ExamConfigService examConfigService;
    @MockitoBean ExamResultService examResultService;

    @Test
    void blankSectId_returns400ValidationEnvelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/certified-users/qualification-all")
                        .param("sectId", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }

    @Test
    void blankPathVariable_onExamConfigGet_returns400() throws Exception {
        // %20 = a blank (but present) path segment
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-configs/%20/F-LITHO-01/FORM-A1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }

    @Test
    void nonPositiveExamResultId_returns400() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }
}
```

- [ ] **Step 2: Run to verify failures**

Run: `./mvnw test -Dtest=ParamValidationWebTest`
Expected: FAIL — `blankSectId` currently returns 400 via `IllegalArgumentException` with message starting `CertifiedUserController...` (wrong prefix), the other two return 200/500.

- [ ] **Step 3: Add constraints**

`CertifiedUserController.qualificationAll` — change the `sectId` parameter and delete the manual blank-check (lines 59-62):

```java
import jakarta.validation.constraints.NotBlank;
...
            @Parameter(description = "Section ID — required.", example = "00241301", required = true)
            @RequestParam @NotBlank String sectId,
```

(delete the `if (sectId == null || sectId.isBlank()) { throw new IllegalArgumentException(...); }` block — missing param → 400 via Task 5's handler; blank param → 400 via built-in method validation.)

`ExamConfigController.get` (lines 156-162):

```java
import jakarta.validation.constraints.NotBlank;
...
    public ApiResponse<ExamConfigDto> get(
            @Parameter(example = "GMP01") @PathVariable @NotBlank String gmp,
            @Parameter(example = "F-LITHO-01") @PathVariable @NotBlank String func,
            @Parameter(example = "FORM-A1") @PathVariable @NotBlank String formNo) {
```

`ExamResultController.get` (line 51):

```java
import jakarta.validation.constraints.Positive;
...
    public ApiResponse<ExamResultDto> get(@PathVariable @Positive Long id) {
```

Do NOT add `@Validated` to any controller class.

- [ ] **Step 4: Run tests**

Run: `./mvnw test -Dtest=ParamValidationWebTest`
Expected: PASS, `Tests run: 3`. Also run `./mvnw test -Dtest=GlobalExceptionHandlerWebTest` — still 6/6 (the missing-param test must still pass).

- [ ] **Step 5: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/controller/CertifiedUserController.java src/main/java/com/tsmc/pmc/controller/ExamConfigController.java src/main/java/com/tsmc/pmc/controller/ExamResultController.java src/test/java/com/tsmc/pmc/controller/ParamValidationWebTest.java
git commit -m "feat(web): bean validation on query/path params via built-in method validation"
```

---

### Task 9: Remove inert @TimeLimiter; constructor injection stragglers

Spec §4.4 items D5 + field injection. No behavior change (`@TimeLimiter` is inert on synchronous methods; the RestTemplate read-timeout of 8s is the effective guard).

**Files:**
- Modify: `src/main/java/com/tsmc/pmc/client/SignOffClient.java` (remove annotation + import)
- Modify: `src/main/resources/application.yaml` (remove the `resilience4j.timelimiter` block, lines 173-177)
- Modify: `src/main/java/com/tsmc/pmc/config/Resilience4jConfig.java` (constructor injection)
- Modify: `src/main/java/com/tsmc/pmc/controller/InfoController.java` (constructor injection)

- [ ] **Step 1: `SignOffClient` — delete two lines**

Delete `import io.github.resilience4j.timelimiter.annotation.TimeLimiter;` and the `@TimeLimiter(name = CB_NAME)` annotation on `requestSignOff`. Add a comment where it was:

```java
    @CircuitBreaker(name = CB_NAME)
    @Bulkhead(name = CB_NAME)
    // No @TimeLimiter: it only acts on CompletionStage returns; the effective
    // timeout here is the RestTemplate read-timeout (app.signoff.read-timeout).
    public SignOffResponse requestSignOff(SignOffRequest req) {
```

- [ ] **Step 2: `application.yaml` — delete the timelimiter block**

Remove:

```yaml
  timelimiter:
    instances:
      signOff:
        timeout-duration: 8s
        cancel-running-future: true
```

- [ ] **Step 3: `Resilience4jConfig` — constructor injection**

Replace the field-injected registry:

```java
package com.tsmc.pmc.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Configuration
public class Resilience4jConfig {

    private static final Logger log = LoggerFactory.getLogger(Resilience4jConfig.class);

    private final CircuitBreakerRegistry registry;

    public Resilience4jConfig(CircuitBreakerRegistry registry) {
        this.registry = registry;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logCircuitBreakerOnReady() {
        registry.getAllCircuitBreakers().forEach(cb ->
                log.info("CircuitBreaker '{}' state={} failureRate={}% slowCallRate={}%",
                        cb.getName(),
                        cb.getState(),
                        cb.getMetrics().getFailureRate(),
                        cb.getMetrics().getSlowCallRate()));
    }
}
```

- [ ] **Step 4: `InfoController` — constructor injection**

Replace the two `@Value` fields with:

```java
    private final String appName;
    private final String env;

    public InfoController(@Value("${spring.application.name}") String appName,
                          @Value("${ENV:prod}") String env) {
        this.appName = appName;
        this.env = env;
    }
```

(keep the existing `import org.springframework.beans.factory.annotation.Value;`)

- [ ] **Step 5: Build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS` (context test proves the wiring).

```bash
git add src/main/java/com/tsmc/pmc/client/SignOffClient.java src/main/resources/application.yaml src/main/java/com/tsmc/pmc/config/Resilience4jConfig.java src/main/java/com/tsmc/pmc/controller/InfoController.java
git commit -m "refactor: drop inert @TimeLimiter; constructor injection in Resilience4jConfig/InfoController"
```

---

### Task 10: Single-source the cache config (behavior-pinning test first)

Spec §4.4. The YAML Caffeine spec and the `CacheConfig` Java bean are duplicates (the bean wins today). Pin the caching/eviction behavior with a test BEFORE the swap, then delete the bean and let YAML rule. The test is a behavior-pin (green before AND after) — that is the point.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java`
- Modify: `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` (own the cache-name constant)
- Delete: `src/main/java/com/tsmc/pmc/config/CacheConfig.java`

**Interfaces:**
- Produces: `ExamConfigService.CATALOG_BY_SECT` (package-private `static final String`, value `"catalog-by-sect"`). Nothing else references the old `CacheConfig.CATALOG_BY_SECT` (verify with grep in Step 3).

- [ ] **Step 1: Write the behavior-pinning test**

Create `src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.repository.ExamConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins the caching invariant through the real CacheManager:
 * reads are cached per sectId; EVERY mutation evicts all entries.
 */
@SpringBootTest
@ActiveProfiles("test")
class ExamConfigServiceCacheTest {

    @Autowired ExamConfigService service;
    @MockitoBean ExamConfigRepository repo;

    private static AvailableExamFormView view() {
        return new AvailableExamFormView() {
            @Override public String getGmpTypeName() { return "GMP01"; }
            @Override public String getPrdctyFunction() { return "F-LITHO-01"; }
            @Override public String getFormNo() { return "FORM-A1"; }
            @Override public String getConfiguredFlag() { return "Y"; }
        };
    }

    @Test
    void catalogIsCachedPerSect_andEvictedByCreate() {
        when(repo.findCatalogBySect(anyString())).thenReturn(List.of(view()));

        service.findCatalogBySect("S1");
        service.findCatalogBySect("S1");
        verify(repo, times(1)).findCatalogBySect("S1");   // second call served from cache

        // mutation evicts allEntries
        when(repo.findByCompositeKey(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamConfigEntity.class));
        service.create(new ExamConfigCreateRequest("GMP01", "F-LITHO-01", "FORM-A9", "alice"));

        service.findCatalogBySect("S1");
        verify(repo, times(2)).findCatalogBySect("S1");   // cache was evicted
    }
}
```

- [ ] **Step 2: Run — must PASS already (pins current behavior)**

Run: `./mvnw test -Dtest=ExamConfigServiceCacheTest`
Expected: PASS, `Tests run: 1`.

- [ ] **Step 3: Swap the config source**

1. In `ExamConfigService`: add the constant and switch both annotations to it; remove the `com.tsmc.pmc.config.CacheConfig` import.

```java
    /** Single cache of this service. Cache manager/spec comes from spring.cache.* in application.yaml. */
    static final String CATALOG_BY_SECT = "catalog-by-sect";
```

- `@Cacheable(value = CATALOG_BY_SECT, key = "#sectId")`
- all three `@CacheEvict(value = CATALOG_BY_SECT, allEntries = true)`

2. Delete `src/main/java/com/tsmc/pmc/config/CacheConfig.java`.
3. Verify no other reference remains: `grep -rn "CacheConfig" src/` → expect no matches.

- [ ] **Step 4: Re-run the pin + full build**

Run: `./mvnw test -Dtest=ExamConfigServiceCacheTest` → PASS (now through the YAML-built cache manager).
Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

- [ ] **Step 5: Commit**

```bash
git add -A src/main/java/com/tsmc/pmc src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java
git commit -m "refactor(cache): delete CacheConfig bean; YAML caffeine spec is the single source"
```

---

### Task 11: Single-source the passing score (TDD)

Spec §4.4. `80` currently lives in `ExamResultWriter.PASSING_SCORE` and hardcoded as `res.SCORE >= 80` in the qualification native SQL. New `app.exam.passing-score` property feeds both.

**Files:**
- Create: `src/main/java/com/tsmc/pmc/config/ExamProperties.java`
- Create: `src/test/java/com/tsmc/pmc/service/ExamResultWriterTest.java`
- Modify: `src/main/java/com/tsmc/pmc/Application.java` (add `@ConfigurationPropertiesScan`)
- Modify: `src/main/resources/application.yaml` (add `app.exam.passing-score`)
- Modify: `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java`
- Modify: `src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java` (SQL `:passingScore` + method param)
- Modify: `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java` (pass the property)
- Modify: `src/test/java/com/tsmc/pmc/service/CertifiedUserServiceTest.java` (constructor + mock signature update)

**Interfaces:**
- Produces: `ExamProperties` record — `com.tsmc.pmc.config.ExamProperties(int passingScore)`, bound from `app.exam.passing-score`, default 80.
- Produces: `CertifiedUserRepository.findGroupCertificationsForSection(String sectId, String gmpTypeName, String prdctyFunction, int passingScore)` — note the NEW 4th parameter.

- [ ] **Step 1: Write the failing writer test**

Create `src/test/java/com/tsmc/pmc/service/ExamResultWriterTest.java`:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.config.ExamProperties;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamResultWriterTest {

    @Mock ExamResultRepository repo;

    private ExamResultWriter writer() {
        return new ExamResultWriter(repo, new ExamProperties(80));
    }

    private ExamResultCreateRequest request(int score) {
        return new ExamResultCreateRequest("ALICE", "GMP01", "F-LITHO-01", "FORM-A1",
                score, Instant.now(), "ALICE");
    }

    @Test
    void scoreAtPassingThreshold_marksPending() {
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamResultEntity.class));
        ExamResultEntity saved = writer().saveResult(request(80));
        assertThat(saved.getSignOffStatus()).isEqualTo("PENDING");
    }

    @Test
    void scoreBelowPassingThreshold_marksNotRequired() {
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamResultEntity.class));
        ExamResultEntity saved = writer().saveResult(request(79));
        assertThat(saved.getSignOffStatus()).isEqualTo("NOT_REQUIRED");
    }
}
```

- [ ] **Step 2: Run — expect compile failure** (`ExamProperties` does not exist; writer constructor takes one arg)

Run: `./mvnw test -Dtest=ExamResultWriterTest` → COMPILE ERROR.

- [ ] **Step 3: Implement**

Create `src/main/java/com/tsmc/pmc/config/ExamProperties.java`:

```java
package com.tsmc.pmc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Exam domain rules. Single source of the passing score — consumed by
 * ExamResultWriter (Java) and bound into the qualification native query
 * (CertifiedUserRepository) as :passingScore.
 */
@ConfigurationProperties(prefix = "app.exam")
public record ExamProperties(@DefaultValue("80") int passingScore) { }
```

`Application.java` — add the scan annotation:

```java
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
...
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableCaching
@EnableScheduling
@EnableAsync
public class Application {
```

`application.yaml` — inside the `app:` block:

```yaml
app:
  exam:
    passing-score: 80                          # single source; also bound into the qualification SQL
  catalog:
    max-rows: 5000
  signoff:
    ...unchanged...
```

`ExamResultWriter` — replace the constant with the property:

```java
    private final ExamResultRepository repo;
    private final ExamProperties examProperties;

    public ExamResultWriter(ExamResultRepository repo, ExamProperties examProperties) {
        this.repo = repo;
        this.examProperties = examProperties;
    }
```

and in `saveResult`:

```java
        e.setSignOffStatus(req.score() >= examProperties.passingScore() ? "PENDING" : "NOT_REQUIRED");
```

(delete `private static final int PASSING_SCORE = 80;`, add `import com.tsmc.pmc.config.ExamProperties;`)

`CertifiedUserRepository` — in the native SQL change line

```
                 WHERE res.SCORE >= 80 AND res.SIGN_OFF_STATUS = 'SIGNED'
```
to
```
                 WHERE res.SCORE >= :passingScore AND res.SIGN_OFF_STATUS = 'SIGNED'
```
and extend the method signature:

```java
    List<GroupUserCertificationView> findGroupCertificationsForSection(
            @Param("sectId") String sectId,
            @Param("gmpTypeName") String gmpTypeName,
            @Param("prdctyFunction") String prdctyFunction,
            @Param("passingScore") int passingScore);
```

`CertifiedUserService` — add the dependency and pass it through:

```java
import com.tsmc.pmc.config.ExamProperties;
...
    private final ExamProperties examProperties;

    public CertifiedUserService(CertifiedUserRepository repo,
                                RecordCharsetDecoder decoder,
                                QualificationMetrics qualMetrics,
                                JdbcMetrics jdbcMetrics,
                                ExamProperties examProperties) {
        this.repo = repo;
        this.decoder = decoder;
        this.qualMetrics = qualMetrics;
        this.jdbcMetrics = jdbcMetrics;
        this.examProperties = examProperties;
    }
```

and the repository call becomes:

```java
            List<GroupUserCertificationView> rows = repo.findGroupCertificationsForSection(
                    sectId, gmpTypeName, prdctyFunction, examProperties.passingScore());
```

`CertifiedUserServiceTest` — update the two places:

```java
    private CertifiedUserService service() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        return new CertifiedUserService(repo,
                new RecordCharsetDecoder(),
                new QualificationMetrics(registry),
                new JdbcMetrics(registry),
                new ExamProperties(80));
    }
```
and both `when(repo.findGroupCertificationsForSection(any(), any(), any()))` become
`when(repo.findGroupCertificationsForSection(any(), any(), any(), anyInt()))`
(add `import static org.mockito.ArgumentMatchers.anyInt;` and `import com.tsmc.pmc.config.ExamProperties;`).

- [ ] **Step 4: Run all affected tests**

Run: `./mvnw test -Dtest='ExamResultWriterTest,CertifiedUserServiceTest,ExamResultServiceTest'`
Expected: PASS (2 + 2 + 2 tests).

- [ ] **Step 5: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add -A src/main src/test
git commit -m "refactor(exam): single-source passing score via app.exam.passing-score property"
```

---

### Task 12: Wire the charset machinery into the qualification path

Spec §4.4. `RecordCharsetDecoder` + `@CharsetDecode("MS950")` on `CertifiedUserRow` exist but are dead code; the service decodes inline. Switch to `decoder.transform(view, CertifiedUserRow.class)` — every `CertifiedUserRow` component (`emplId`, `tsmcAcctName`, `emplChnsName`, `isCertified`) resolves from a same-named `GroupUserCertificationView` accessor, so no overrides are needed. The decode behavior is already pinned by `CertifiedUserServiceTest.groupsRowsByGmpAndFunction_andDecodesMs950Name` (Task 6).

**Files:**
- Modify: `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java`

- [ ] **Step 1: Replace the manual mapping**

In `findGroupCertificationsForSection`, replace the `List<DecodedRow> decoded = ...` block with:

```java
            // 2. decode bytes -> Strings via the reflective decoder:
            //    CertifiedUserRow.emplChnsName is annotated @CharsetDecode("MS950");
            //    all four components resolve from same-named view accessors.
            List<DecodedRow> decoded = rows.stream().map(v -> new DecodedRow(
                    v.getGmpTypeName(),
                    v.getPrdctyFunction(),
                    decoder.transform(v, CertifiedUserRow.class))).toList();
```

Delete the now-unused `private String decodeChnsName(byte[] raw) {...}` helper method entirely.

- [ ] **Step 2: Run the pinning test — decode still correct**

Run: `./mvnw test -Dtest=CertifiedUserServiceTest`
Expected: PASS, `Tests run: 2` — 王小明 still decodes correctly through the reflective path.

- [ ] **Step 3: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/service/CertifiedUserService.java
git commit -m "refactor(charset): route MS950 decode through RecordCharsetDecoder (was dead code)"
```

---

### Task 13: Dead code removal + actuator surface trim

Spec §4.4 remaining items + D7.

**Files:**
- Modify: `src/main/java/com/tsmc/pmc/metrics/ExamMetrics.java` (delete `certificationChange`)
- Modify: `src/main/resources/application.yaml` (delete `app.cors`, trim actuator exposure)

- [ ] **Step 1: Delete `ExamMetrics.certificationChange`**

Remove the whole method (lines 23-30) and the now-unused nothing else (the `Counter` import stays — `signoffOutcome` uses it). Verify no caller: `grep -rn "certificationChange" src/` → no matches.

- [ ] **Step 2: Delete the dead CORS property**

In `application.yaml`, remove:

```yaml
  cors:
    allowed-origins: ${CORS_ORIGINS:https://epmm-pm-certify.tsmc.com}
```

and add this comment in its place (same indentation level as the deleted block, inside `app:`):

```yaml
  # CORS is enforced at the Istio VirtualService (k8s/virtualservice.yaml) — not in the app.
```

- [ ] **Step 3: Trim actuator exposure (line 105)**

```yaml
        include: health,info,prometheus,metrics
```

(`env`, `loggers`, `threaddump`, `heapdump` are dropped — sensitive with no security on the classpath.)

- [ ] **Step 4: Build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/main/java/com/tsmc/pmc/metrics/ExamMetrics.java src/main/resources/application.yaml
git commit -m "chore: drop unused unbounded-tag metric + dead CORS property; trim actuator exposure"
```

---

### Task 14: Remaining web-slice coverage (envelope, dual-mode, request-body validation)

Spec §4.5 layer 2 — the behaviors not yet covered by Tasks 5/8.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/controller/ExamConfigControllerWebTest.java`

- [ ] **Step 1: Write the test**

Create `src/test/java/com/tsmc/pmc/controller/ExamConfigControllerWebTest.java`:

```java
package com.tsmc.pmc.controller;

import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.service.ExamConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExamConfigController.class)
class ExamConfigControllerWebTest {

    private static final String BASE = "/rs/EpmmPmCertify/api/v1/exam-configs";

    @Autowired MockMvc mvc;
    @MockitoBean ExamConfigService service;

    @Test
    void catalogMode_returnsFlatListEnvelope() throws Exception {
        when(service.findCatalogBySect("S1")).thenReturn(List.of(
                new AvailableExamForm("GMP01", "F-LITHO-01", "FORM-A1", true)));
        mvc.perform(get(BASE).param("sectId", "S1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.err").value(""))
                .andExpect(jsonPath("$.result[0].gmpTypeName").value("GMP01"))
                .andExpect(jsonPath("$.result[0].configured").value(true));
    }

    @Test
    void groupMode_returnsPagedEnvelope() throws Exception {
        var dto = new ExamConfigDto("GMP01", "F-LITHO-01", "FORM-A1", true, "ACTIVE",
                "alice", Instant.parse("2026-01-01T00:00:00Z"));
        when(service.findInGroup(eq("GMP01"), eq("F-LITHO-01"), any()))
                .thenReturn(new PageResponse<>(List.of(dto), 0, 20, 1, 1, true));
        mvc.perform(get(BASE).param("gmpTypeName", "GMP01").param("prdctyFunction", "F-LITHO-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.result.content[0].formNo").value("FORM-A1"))
                .andExpect(jsonPath("$.result.totalElements").value(1));
    }

    @Test
    void bothModes_returns400Xor() throws Exception {
        mvc.perform(get(BASE)
                        .param("sectId", "S1")
                        .param("gmpTypeName", "GMP01").param("prdctyFunction", "F-LITHO-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("ExamConfigController.list.failed.:")));
    }

    @Test
    void neitherMode_returns400Xor() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("ExamConfigController.list.failed.:")));
    }

    @Test
    void createWithBlankField_returns400BodyValidation() throws Exception {
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"gmpTypeName":"","prdctyFunction":"F-LITHO-01",
                                 "formNo":"FORM-A1","updateUser":"alice"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }
}
```

Note: `ExamConfigDto` is `record ExamConfigDto(String gmpTypeName, String prdctyFunction, String formNo, Boolean isExamForm, String status, String updateUser, Instant updateTime)` — if the compiler disagrees, open `src/main/java/com/tsmc/pmc/dto/examcfg/ExamConfigDto.java` and match its canonical order.

- [ ] **Step 2: Run**

Run: `./mvnw test -Dtest=ExamConfigControllerWebTest`
Expected: PASS, `Tests run: 5`.

- [ ] **Step 3: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/test/java/com/tsmc/pmc/controller/ExamConfigControllerWebTest.java
git commit -m "test(web): envelope, dual-mode XOR, and body-validation coverage for exam-configs"
```

---

### Task 15: @DataJpaTest repository tests (JPQL on H2)

Spec §4.5 layer 3. Only the portable JPQL methods — the native TSMC queries are never called.

**Files:**
- Create: `src/test/java/com/tsmc/pmc/repository/ExamConfigRepositoryJpaTest.java`
- Create: `src/test/java/com/tsmc/pmc/repository/ExamResultRepositoryJpaTest.java`

- [ ] **Step 1: Write the exam-config repository test**

Create `src/test/java/com/tsmc/pmc/repository/ExamConfigRepositoryJpaTest.java`:

```java
package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamConfigEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class ExamConfigRepositoryJpaTest {

    @Autowired ExamConfigRepository repo;
    @Autowired TestEntityManager em;

    private ExamConfigEntity persist(String gmp, String func, String formNo, String status) {
        ExamConfigEntity e = new ExamConfigEntity();
        e.setGmpTypeName(gmp);
        e.setPrdctyFunction(func);
        e.setFormNo(formNo);
        e.setStatus(status);
        e.setIsExamForm(true);
        e.setUpdateUser("test");
        e.setUpdateTime(Instant.now());
        return em.persistAndFlush(e);
    }

    @Test
    void findByCompositeKey_presentAndAbsent() {
        persist("GMP01", "F1", "A1", "ACTIVE");
        assertThat(repo.findByCompositeKey("GMP01", "F1", "A1")).isPresent();
        assertThat(repo.findByCompositeKey("GMP01", "F1", "NOPE")).isEmpty();
    }

    @Test
    void findActiveInGroup_excludesInactive_andPages() {
        persist("GMP01", "F1", "A1", "ACTIVE");
        persist("GMP01", "F1", "A2", "ACTIVE");
        persist("GMP01", "F1", "A3", "INACTIVE");

        Page<ExamConfigEntity> page = repo.findActiveInGroup("GMP01", "F1", PageRequest.of(0, 1));
        assertThat(page.getTotalElements()).isEqualTo(2);   // INACTIVE excluded
        assertThat(page.getContent()).hasSize(1);            // page size respected
    }

    @Test
    void softDelete_setsInactive_andReportsAffectedRows() {
        persist("GMP01", "F1", "A1", "ACTIVE");

        int affected = repo.softDelete("GMP01", "F1", "A1", "bob", Instant.now());
        em.clear();   // @Modifying bypasses the persistence context — clear before re-reading

        assertThat(affected).isEqualTo(1);
        assertThat(repo.findByCompositeKey("GMP01", "F1", "A1"))
                .hasValueSatisfying(e -> {
                    assertThat(e.getStatus()).isEqualTo("INACTIVE");
                    assertThat(e.getUpdateUser()).isEqualTo("bob");
                });
    }
}
```

- [ ] **Step 2: Write the exam-result repository test**

Create `src/test/java/com/tsmc/pmc/repository/ExamResultRepositoryJpaTest.java`:

```java
package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamResultEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class ExamResultRepositoryJpaTest {

    @Autowired ExamResultRepository repo;
    @Autowired TestEntityManager em;

    private ExamResultEntity persist(String acct, String gmp, int score,
                                     String signOffStatus, Instant examTime) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(acct);
        e.setGmpTypeName(gmp);
        e.setPrdctyFunction("F1");
        e.setFormNo("A1");
        e.setScore(score);
        e.setExamTime(examTime);
        e.setSignOffStatus(signOffStatus);
        e.setUpdateUser("test");
        e.setUpdateTime(Instant.now());
        return em.persistAndFlush(e);
    }

    @Test
    void searchPaged_nullFilters_returnAll_newestFirst() {
        persist("ALICE", "GMP01", 90, "SIGNED", Instant.parse("2026-01-01T00:00:00Z"));
        persist("BOB", "GMP02", 70, "NOT_REQUIRED", Instant.parse("2026-02-01T00:00:00Z"));

        Page<ExamResultEntity> page = repo.searchPaged(null, null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent().get(0).getTsmcAcctName()).isEqualTo("BOB"); // examTime DESC
    }

    @Test
    void searchPaged_filtersByAccount() {
        persist("ALICE", "GMP01", 90, "SIGNED", Instant.now());
        persist("BOB", "GMP02", 70, "NOT_REQUIRED", Instant.now());

        Page<ExamResultEntity> page = repo.searchPaged("ALICE", null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getTsmcAcctName()).isEqualTo("ALICE");
    }

    @Test
    void countBySignOffStatus_counts() {
        persist("ALICE", "GMP01", 90, "PENDING", Instant.now());
        persist("BOB", "GMP01", 95, "PENDING", Instant.now());
        persist("CARL", "GMP01", 60, "NOT_REQUIRED", Instant.now());

        assertThat(repo.countBySignOffStatus("PENDING")).isEqualTo(2);
    }

    @Test
    void updateSignOffStatus_updatesRow() {
        ExamResultEntity e = persist("ALICE", "GMP01", 90, "PENDING", Instant.now());

        int affected = repo.updateSignOffStatus(e.getId(), "SIGNED", Instant.now());
        em.clear();

        assertThat(affected).isEqualTo(1);
        assertThat(repo.findById(e.getId()))
                .hasValueSatisfying(r -> assertThat(r.getSignOffStatus()).isEqualTo("SIGNED"));
    }
}
```

- [ ] **Step 3: Run**

Run: `./mvnw test -Dtest='ExamConfigRepositoryJpaTest,ExamResultRepositoryJpaTest'`
Expected: PASS, 3 + 4 tests. (If the sequence `EPMM_PM_CERT_EXAM_RES_SEQ` errors on H2, it will show here — `create-drop` generates it from the entity; report any failure rather than switching ID strategy.)

- [ ] **Step 4: Full build + commit**

Run: `./mvnw -B clean package` → `BUILD SUCCESS`.

```bash
git add src/test/java/com/tsmc/pmc/repository
git commit -m "test(jpa): JPQL repository coverage on H2 (composite key, paging, soft delete, sign-off update)"
```

---

### Task 16: CLAUDE.md refresh + final verification

Documentation must describe the post-hardening reality (spec acceptance criteria).

**Files:**
- Modify: `CLAUDE.md`

- [ ] **Step 1: Update CLAUDE.md**

Apply these content updates (keep surrounding text/style):

1. In the **Commands** section, replace the "Tests — none ship in the skeleton" lines with:
```
# Tests — no-Docker suite (H2 test profile): context-load, web slices, JPQL @DataJpaTest, service units.
./mvnw test                              # whole suite
./mvnw test -Dtest=ClassName#methodName  # a single test
```
2. In **Architecture → Caching**, state that the Caffeine cache is configured **only** in `application.yaml` (`spring.cache.caffeine.spec`) — the `CacheConfig` bean is gone; the cache-name constant lives on `ExamConfigService`.
3. In **Architecture → Transactions**, add: "Hikari runs `auto-commit: false`, paired with `hibernate.connection.provider_disables_autocommit: true` — keep these two in lockstep."
4. In the **error envelope** paragraph, add: "500 bodies are sanitized — generic message + `(ref: <traceId>)`; details are only in server logs. 422 is reserved for `BusinessException`."
5. Note the new properties: `app.exam.passing-score` (single source of the passing score, also bound into the qualification SQL as `:passingScore`) and `app.catalog.max-rows` (fail-fast 422 cap on the catalog list).
6. Note the actuator exposure is now `health,info,prometheus,metrics` only.

- [ ] **Step 2: Final full verification**

Run: `./mvnw -B clean package`
Expected: `BUILD SUCCESS`; total `Tests run:` ≥ 30, `Failures: 0, Errors: 0`.

Run: `git log --oneline main..HEAD | head -30` — one commit per task above.

- [ ] **Step 3: Commit**

```bash
git add CLAUDE.md
git commit -m "docs: CLAUDE.md reflects hardening cycle (cache source, autocommit pair, new props, tests)"
```

---

## Plan Self-Review (completed at write time)

- **Spec coverage:** §4.1 → Task 3; §4.2 → Tasks 2 (test infra caveat) + 4; §4.3 D2 → Task 5, D3 → Task 6, D4 → Task 7, D8 → Task 8; §4.4 D5/DI → Task 9, cache → Task 10, passing score → Task 11, decoder wiring → Task 12, dead metric/CORS/actuator D7 → Task 13; §4.5 tests → Tasks 2, 5, 6, 7, 8, 10, 11, 14, 15; acceptance-criteria docs → Task 16.
- **Deliberate deviation from spec text:** spec §4.3 says "`@Validated` on controllers"; on Spring 6.1+ the correct mechanism is built-in method validation **without** `@Validated` (Task 8 explains). Spec intent (param validation → 400 envelope) is preserved.
- **Type consistency check:** `ExamProperties(int passingScore)` used in Tasks 11 (definition), 6→11 (test update); repository 4-arg signature defined and consumed only in Task 11; `CATALOG_BY_SECT` moves in Task 10 and nothing else references it.
