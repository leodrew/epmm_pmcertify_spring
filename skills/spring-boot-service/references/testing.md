# Testing — the no-Docker H2 safety net

The whole suite runs on plain `./mvnw test` — no Testcontainers, no Docker
daemon, no reachable Oracle. Four test shapes stack to cover the service
end-to-end anyway: a full-context load against in-memory H2, MockMvc web
slices against the shared exception advice, `@DataJpaTest` slices against H2
for the JPQL repository methods, and Mockito-based unit tests for service
logic. What this safety net deliberately does **not** cover — the two native
Oracle queries — is called out explicitly below, not papered over.

## The no-Docker safety net

**Rule:** a full-context load, the web slices, the JPQL `@DataJpaTest`
methods, and the service unit tests must all be green in plain `./mvnw test`
— no external database, no container runtime. That is what makes the suite
runnable in any CI environment and on a laptop with no Docker installed. The
in-memory H2 profile (`application-test.yaml`) makes the context-load and
repository slices possible without Oracle; MockMvc plus `@MockitoBean` makes
the web slices possible without a real service layer; plain Mockito makes the
service unit tests possible without a real repository or database at all.

The one thing this net cannot do is exercise the two native, TSMC-specific
Oracle queries (`ExamConfigRepository.findCatalogBySect`,
`CertifiedUserRepository`'s qualification-all query) — H2 doesn't speak
Oracle SQL dialect or have the real tables. Those stay unverified by this
suite; see the repository-slice boundary below.

## Context load

`ApplicationContextTest` boots the entire Spring context against H2 under the
`test` profile — it catches broken bean wiring, invalid configuration
properties, and AOP/cache/resilience misconfiguration without needing Oracle.
Verbatim from `src/test/java/com/tsmc/pmc/ApplicationContextTest.java`:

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

The `test` profile this activates is `src/test/resources/application-test.yaml`,
verbatim:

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

Three deliberate departures from `application.yaml` are called out in the
comment block, and matter if you copy this profile: `SimpleDriverDataSource`
instead of Hikari (so none of `datasource.hikari.*` — including the
Oracle-only `data-source-properties` in `database.md` — needs to apply to
H2); `provider_disables_autocommit: false` (there is no connection pool
turning autocommit off on H2, so Hibernate must manage it itself — the
opposite of the pairing `database.md` requires in production); and
`ddl-auto: create-drop`, which generates schema from the JPA-owned entities
only — the two native-query repositories have no entity mapping to generate
from, so this profile never touches them. `app.signoff.base-url` points at an
unreachable address on purpose: nothing in this suite should ever actually
call it.

## Web slice (the contract)

`GlobalExceptionHandlerWebTest` is a `@WebMvcTest` slice that proves the
`{success, result, err}` envelope end-to-end for both a `BusinessException`
(422, original message preserved) and unexpected/data-access exceptions (500,
sanitized — no Oracle text, no exception class name, only a generic message
plus `(ref: <traceId>)`), plus the validation-driven 400s. Verbatim from
`src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java`:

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

`@WebMvcTest({ExamResultController.class, CertifiedUserController.class})`
loads only the web layer — the two controllers plus the shared
`@RestControllerAdvice` — with the service layer replaced by
`@MockitoBean`s, so this slice is fast and needs neither H2 nor Oracle. The
two negative-path tests (`dataAccessException_...`,
`unexpectedException_...`) are the ones that pin the sanitized-500 contract
from `web-contract.md`: they assert the response body `startsWith(...)` a
generic prefix plus `(ref: `, and separately assert with `not(containsString(...))`
that neither the raw `ORA-00942` text, the exception's class name, nor the
"secret internal detail" message ever reach the client — only the server log
sees those (see `logging.md`'s never-log rule).

## Repository slice

`ExamConfigRepositoryJpaTest` is a `@DataJpaTest` against the H2 profile,
covering the JPQL-backed methods on `ExamConfigRepository` (composite-key
lookup, a paged/filtered query, and a `@Modifying` soft-delete). Verbatim
from `src/test/java/com/tsmc/pmc/repository/ExamConfigRepositoryJpaTest.java`:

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

**The boundary this slice cannot cross:** `@DataJpaTest` here works only
because the exercised methods (`findByCompositeKey`, `findActiveInGroup`,
`softDelete`) are JPQL — Hibernate translates them to portable SQL that H2
can execute against the `create-drop` schema from `application-test.yaml`.
The **native**, TSMC-specific queries — `ExamConfigRepository.findCatalogBySect`
(Oracle SQL text wired to `PART_EQP`, `EPMS_*`, `EPMM_TM_TOOL_INFO`, per
`database.md`/the repo's root-level `.sql` files) and all of
`CertifiedUserRepository`'s qualification-all query — are **excluded from
this and every other H2 test**: they use Oracle-only SQL constructs (e.g.
`UTL_RAW.CAST_TO_RAW(...)` for the MS950 charset workaround in
`charset-codec.md`) that H2 does not implement, and they reference tables
that don't exist under the `create-drop` schema this profile generates. No
`@DataJpaTest` in this suite exercises either native query — that verification
gap is a documented, accepted limitation of a no-Docker suite, not an
oversight: closing it would require either a real Oracle instance or a
Testcontainers Oracle image, both of which the no-Docker safety net is
explicitly built to avoid needing.

## Service unit

`ExamConfigServiceTest` is a plain Mockito unit test (`@ExtendWith(MockitoExtension.class)`,
no Spring context at all) covering `ExamConfigService.findCatalogBySect`'s
two behaviors: mapping the repository's Y/N flag to a boolean, and failing
fast with a `BusinessException` when the result would exceed
`app.catalog.max-rows`. Verbatim from
`src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java`:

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

Because the repository is a `@Mock`, this test never touches H2 or Oracle at
all — it exercises `ExamConfigService`'s own mapping/validation logic
(`AvailableExamFormView` → `AvailableExamForm`, the Y/N-to-boolean mapping,
the `catalogMaxRows` fail-fast check) in isolation, at unit-test speed. This
is the shape to copy for any service method whose logic is worth pinning
independent of what the repository or database actually does — construct the
service by hand with mocked collaborators (here, `repo`, plus real
`CatalogMetrics`/`JdbcMetrics` backed by a throwaway `SimpleMeterRegistry` so
the `@Tracked`/metrics calls inside the method don't NPE) rather than booting
a Spring context.

## Migration exit evidence

Each migration phase from `SKILL.md` ends when its rule(s) are provably in
place — "provably" meaning a test in this suite fails if the rule regresses,
not just "the code looks right":

| Phase (SKILL.md) | Rule file(s) | Proving test |
|---|---|---|
| 1. Foundations | `server-resources.md`, `database.md` (autocommit pairing, pool, JPA boundary) | `ApplicationContextTest` (context loads — catches broken bean wiring, invalid config properties, AOP/cache/resilience misconfiguration under the H2 profile) plus `ExamConfigRepositoryJpaTest` (JPQL repository methods actually read/write/soft-delete against a real, if in-memory, JPA schema) |
| 2. Web contract | `web-contract.md` | `GlobalExceptionHandlerWebTest` (envelope on every path; 422 preserves the business message; 500s are sanitized — no Oracle text, no exception class name, only `(ref: <traceId>)`; 400s for missing/mistyped params and malformed JSON) |
| 3. Observability | `monitoring.md`, `logging.md` | `MetricsCardinalityTest` (in `monitoring.md` — asserts the `outcome` tag is present and the unbounded `sect_id` tag is absent on both query timers); `logging.md`'s MDC-`traceId` mechanism has no dedicated unit test in this suite, but `GlobalExceptionHandlerWebTest`'s `(ref: ...)` assertions above are the only place in the suite that proves the filter-to-advice traceId plumbing actually produces a ref in the response |
| 4. Data & integration | `caching.md`, `external-calls.md`, `charset-codec.md` | `ExamConfigServiceCacheTest` (real `CacheManager`, not mocked — proves the read-cached/evict-on-every-write invariant); `SignOffClientTest` (circuit breaker + bulkhead behavior); `RecordCharsetEncoderTest` / `Us7AsciiCharsetCodecTest` / `RecordCharsetEncoderCrossPackageTest` (MS950/US7ASCII decode and strict encode) |

`ExamConfigServiceTest` (the service unit above) and `ExamConfigRepositoryJpaTest`
(the repository slice above) are not tied to one single phase in this table —
they pin `ExamConfigService`/`ExamConfigRepository` behavior that several
phases' rules pass through (validation fail-fast is phase 2's concern; the
repository methods underpin phase 1's JPA boundary). Treat the table as
"where to look first for a phase's regression test," not an exhaustive
one-test-per-phase mapping — `./mvnw test` running the **whole** suite green
is still the actual exit criterion for every phase, not any single test file
in isolation.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/test/java/com/tsmc/pmc/ApplicationContextTest.java`
  - `src/test/java/com/tsmc/pmc/common/GlobalExceptionHandlerWebTest.java`
  - `src/test/java/com/tsmc/pmc/repository/ExamConfigRepositoryJpaTest.java`
  - `src/test/java/com/tsmc/pmc/service/ExamConfigServiceTest.java`
  - `src/test/resources/application-test.yaml`
- Commit: `c1df0518328d76b85c1648c3e467773f61eb2b93`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit;
  `./mvnw test` re-verified green — whole suite — when this doc was written)
- Adapt: rename package `com.tsmc.pmc.*` → your base package in every inlined
  test and in `application-test.yaml`'s `com.tsmc.pmc` logging line if you copy
  that key too; the H2 in-memory URL, `sa`/no-password credentials, and
  `create-drop` are conventions for a throwaway test schema, not requirements —
  keep the shape (a dedicated `test` profile, `SimpleDriverDataSource` or
  equivalent bypassing your production pool config, `create-drop` against your
  own JPA-owned entities) rather than these exact values. If your service has
  native, vendor-specific queries like this one's two Oracle queries, keep the
  same explicit boundary note here rather than silently leaving them untested.
