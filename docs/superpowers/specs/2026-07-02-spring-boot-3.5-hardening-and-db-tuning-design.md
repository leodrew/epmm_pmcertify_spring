# Spring Boot 3.5 Hardening & App-Side DB Tuning — Design

- **Date:** 2026-07-02
- **Status:** Approved design (pre-implementation)
- **Scope:** Web layer + app-side database configuration of the EPMM PM Certify service
- **Source under review:** the extracted Maven project at repo root (Java 17, Spring Boot 3.5.0)
- **Predecessor:** `2026-06-27-spring-boot-best-practices-review-and-targeted-fixes-design.md`
  (structure/pattern fixes F1–F4; this cycle picks up its follow-up list)

## 1. Purpose and approach decision

Review the service against current (mid-2026) Spring Boot best practices and harden it, with
internet research as input. Three approaches were considered and decided with the user:

| Approach | Decision |
|---|---|
| **Phased: harden now on 3.5.16, upgrade to 4.x next cycle** | **Chosen.** |
| Full 4.x upgrade in this cycle | Rejected — too risky with a near-zero test suite. |
| Hardening only, stay on 3.5.0 | Rejected — 3.5.x line reached OSS EOL 2026-06-30. |

Scope refinements chosen by the user:

- **DB scope:** app-side configuration tuning only (HikariCP, Oracle JDBC, Hibernate/JPA,
  transaction hygiene). No live-Oracle work; schema-facing items remain design-only.
- **Fix depth:** invisible hardening **plus** error-contract fixes (safer, more correct HTTP
  behavior). **Not** in scope: wiring the `ReconcileService` retry loop (stays a documented stub).
- **Test depth:** context-load + web-slice + JPQL-repository (H2) + unit tests, no
  Docker/Testcontainers. The two big native TSMC queries remain runtime-verified only (their
  schema is unverifiable without DDL).

## 2. Research inputs (mid-2026)

- **Version currency:** Spring Boot 3.5.x reached open-source EOL **2026-06-30**; final OSS patch
  is **3.5.16** (2026-06-25). Current supported lines: 4.0.7 and 4.1.0 (June 2026). The 3.5→4.0
  migration guide prescribes: upgrade to latest 3.5.x first, then swap starters
  (`spring-boot-starter-web` → `-webmvc`, explicit `-validation` / metrics starters), run the
  properties migrator, absorb Jackson 2→3. That sequencing is exactly why this cycle lands on
  3.5.16 with tests before the 4.x cycle.
- **HikariCP + Oracle:** prefer small fixed pools; drop `connection-test-query` in favor of JDBC4
  `Connection.isValid()`; keep Oracle implicit statement caching and row prefetch; HikariCP
  defaults are deliberately production-sane.
- **Virtual threads:** considered and deferred — a Java-baseline and load-profile decision that
  belongs with the 4.x/Java-21 cycle, not a patch-level hardening pass.

Sources: HeroDevs Spring Boot EOL tracker (July 2026 edition), the official Spring Boot 4.0
Migration Guide (GitHub wiki), Oracle Developers' "HikariCP Best Practices for Oracle Database and
Spring Boot", HikariCP documentation, and assorted 2026 best-practice roundups (validation,
observability, constructor injection — the service already follows most of these).

## 3. Findings (code trace, full-tree)

### Defects

| # | Severity | Finding |
|---|---|---|
| D1 | **High** | `application.yaml` sets `hibernate.connection.provider_disables_autocommit: true` but never sets `spring.datasource.hikari.auto-commit: false` (Hikari default: `true`). Hibernate skips autocommit management assuming the pool disabled it; connections actually run autocommit. `@Transactional` atomicity/rollback is silently unreliable (e.g. a failed `batchUpsert` can leave partial writes). |
| D2 | **High** | 500 responses leak internals: `GlobalExceptionHandler` echoes the DB root-cause class + message (Oracle error text) and raw exception messages into client bodies. |
| D3 | Medium | `CertifiedUserService` wraps **every** `RuntimeException` into `BusinessException` → HTTP 422; DB outages misreport as client errors. |
| D4 | Medium | The `?sectId=` catalog mode returns an unbounded, unpaginated `List` — no row cap. |
| D5 | Medium | `@TimeLimiter` on `SignOffClient`'s synchronous method is inert (Resilience4j time limiters act only on `CompletionStage` returns); the YAML `timelimiter` block configures nothing. |
| D6 | Medium | `hibernate-micrometer` pinned at 6.4.4.Final while the Boot 3.5 BOM manages Hibernate ORM 6.6.x — mixed Hibernate module versions. springdoc 2.5.0 targets Boot 3.2 (compatible line for 3.5 is 2.8.x); resilience4j 2.2.0 predates 2.3.0. |
| D7 | Low | Actuator exposes `env`, `heapdump`, `threaddump`, `loggers` with no Spring Security on the classpath — sensitive surfaces readable by anything that reaches the pod. |
| D8 | Low | Query/path params carry no bean validation (`@Validated` absent everywhere); manual `IllegalArgumentException` checks instead. |

### Dead / duplicated code and config

- `RecordCharsetDecoder` is a registered `@Component` never invoked — `CertifiedUserService`
  decodes MS950 inline, bypassing the machinery built for it.
- Cache configured twice: `spring.cache.caffeine.spec` in YAML (dead) and an identical
  `CacheConfig` `@Bean` (wins).
- `app.cors.allowed-origins` in YAML is read by no Java code (CORS lives in the Istio
  VirtualService).
- `ExamMetrics.certificationChange` is unused and tags by unbounded `gmp`/`function` values —
  the same cardinality anti-pattern removed as F3 last cycle.
- Passing score `80` has two sources of truth: `ExamResultWriter.PASSING_SCORE` and a literal
  `res.SCORE >= 80` inside the qualification native SQL.
- Field injection stragglers: `InfoController` (`@Value` fields), `Resilience4jConfig`
  (`@Autowired` field).
- Pool sizing: 60 max / 10 min-idle per pod (× 2 replicas ⇒ up to 120 Oracle sessions) for a
  read-heavy, Caffeine-cached service behind 80 Tomcat threads; `keepalive-time` 60 s is
  needlessly chatty; `connection-test-query` disables the cheaper `isValid()` path.

### Functional gap (out of scope by decision)

- `ReconcileService.doReconcile()` is an empty extension point and `SignOffClient` is deliberately
  not injected: `PENDING` sign-offs are counted hourly but never retried, despite the documented
  retry contract. Stays a stub; recorded as follow-up.

### Test baseline

Four test methods total (`ExamResultServiceTest`, `MetricsCardinalityTest`). No web, repository,
context-load, or integration tests.

## 4. Design

Work starts by committing the in-flight catalog-query wiring (modified `ExamConfigRepository`,
`CLAUDE.md`, the two root SQL reference files) on `fix/qualification-all-cert-all-forms` as its
own commit, then branching `chore/spring-boot-3.5-hardening` from it. Each section below lands as
its own commit(s) with a green `mvnw -B clean package` gate.

### 4.1 Dependency currency (invisible)

- Boot parent `3.5.0` → `3.5.16`.
- Remove pins the Boot BOM manages, letting the BOM decide: `caffeine`, `lombok`,
  `hibernate-micrometer` (fixes D6's Hibernate mixing). `ojdbc11` likewise if BOM-managed
  (verify via `dependency:tree`; otherwise pin latest 23.x).
- Bump unmanaged pins: `springdoc-openapi-starter-webmvc-ui` 2.5.0 → latest 2.8.x;
  `resilience4j` 2.2.0 → 2.3.0.

### 4.2 App-side DB configuration (invisible)

- **Fix D1:** `spring.datasource.hikari.auto-commit: false` — makes
  `provider_disables_autocommit: true` truthful and restores reliable transaction semantics.
- Remove `connection-test-query` (JDBC4 `isValid()` takes over).
- Fixed, right-sized pool: `maximum-pool-size: 20`, `minimum-idle: 20`;
  `keepalive-time` 60000 → 300000 (still < 30-min max-lifetime; still defends idle reaping).
- Explicitly kept as already-correct: `implicitStatementCacheSize: 50`,
  `defaultRowPrefetch: 100`, leak-detection 30 s, JDBC batching (`batch_size: 50`, ordered
  inserts/updates, versioned data), `open-in-view: false`, `ddl-auto: validate`,
  `DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION`.

Pool-size caveat: 20 is the best-practice default for this shape of service, chosen without
production load data. If burst evidence appears, revisit the number — not the fixed-size shape.

### 4.3 Error-contract fixes (visible; safer behavior)

- **D2:** 500 bodies become generic — `db.failed.: internal database error (ref: <traceId>)` and
  `unhandled.failed.: internal error (ref: <traceId>)` — with full detail/stack only in server
  logs, correlated via the MDC `traceId` set by `RequestLoggingFilter`. Envelope shape and the
  `<name>.failed.: <reason>` convention preserved.
- **D3:** `CertifiedUserService` stops blanket-wrapping `RuntimeException` → `BusinessException`.
  Infrastructure failures (`DataAccessException`, charset-decode errors) propagate as 500;
  422 is reserved for genuine business-rule failures.
- **D4:** flat-list contract kept; configurable `app.catalog.max-rows` (default 5000) enforced —
  exceeding it fails fast with 422 and a clear message (no silent truncation).
- **D8:** `@Validated` on controllers + constraint annotations (`@NotBlank`, `@Positive`, …) on
  query/path params, replacing manual checks. Status codes unchanged (400 via the existing
  `ConstraintViolationException` handler); message wording may differ slightly.

### 4.4 Code hygiene (invisible)

- **D5:** delete the inert `@TimeLimiter` and its YAML block; the RestTemplate read-timeout (8 s,
  same value) is the effective guard. Circuit breaker + bulkhead stay.
- Constructor injection for `InfoController` and `Resilience4jConfig`.
- Delete `CacheConfig.java`; the identical YAML Caffeine spec becomes the single source
  (`maximumSize=500,expireAfterWrite=10m,recordStats`). Behavior pinned by a cache test.
- Wire `RecordCharsetDecoder` into `CertifiedUserService`, replacing the inline
  `new String(raw, "MS950")`; `@CharsetDecode("MS950")` on `CertifiedUserRow` finally does its
  job. Guarded by unit tests with known Big5 byte sequences.
- Single-source the passing score: `app.exam.passing-score` (default 80) consumed by
  `ExamResultWriter` and bound into the qualification native query as `:passingScore`.
- Delete unused `ExamMetrics.certificationChange`; delete dead `app.cors.allowed-origins`
  (comment points to the Istio VirtualService as the CORS authority).
- **D7:** actuator exposure trimmed to `health,info,prometheus,metrics`. Probes and Prometheus
  scrape untouched.

### 4.5 Test safety net (no Docker)

Test-scope H2 (Oracle compatibility mode) + a `test` profile with `ddl-auto: create-drop`
(schema generated from the two owned entities). The native TSMC queries are excluded from test
execution by design.

1. **Context-load smoke test** — `@SpringBootTest` boots the full context (config classes, AOP,
   cache, resilience wiring). The single highest-leverage test for the later 4.x upgrade.
2. **Web slices** — `@WebMvcTest` per controller with mocked services: envelope shape, dual-mode
   XOR rule, pagination defaults, param-validation 400s, 422 mapping, sanitized 500s
   (asserting no Oracle text in any body).
3. **JPQL repository tests** — `@DataJpaTest` on H2: `findByCompositeKey`, `findActiveInGroup`
   paging, `softDelete`, `searchPaged` filter combinations, `updateSignOffStatus`.
4. **Service/unit tests** — passing-score boundary (79/80, config-driven); sign-off failure
   leaves `PENDING`; `isCertified` mapping; MS950 decode through `RecordCharsetDecoder`;
   `ExamConfigService` batch logic; cache-eviction on every mutation; existing 4 tests kept.

Target: ~40 focused tests, green in plain `mvnw test`.

## 5. Verification

- `mvnw -B clean package` green at every commit.
- Cache eviction, error sanitization, and MS950 decode asserted by tests.
- Honest caveats: application boot against real Oracle, the two native queries, and actual pool
  behavior under load are not verifiable in this environment; `❓CONFIRM` schema flags remain.

## 6. Out of scope (follow-ups)

1. **Spring Boot 4.x upgrade** (next cycle, with this suite as the safety net): starter renames,
   Jackson 2→3, properties migrator, springdoc/resilience4j major-version compatibility,
   virtual-threads decision alongside the Java-baseline bump.
2. **Wire the `ReconcileService` retry loop** (inject `SignOffClient`, implement `doReconcile`).
3. Testcontainers-based Oracle integration tests; TSMC DDL verification of `❓CONFIRM` names;
   k8s placeholder cleanup (`ora-host`/`SVC`, CORS_ORIGINS env).

## 7. Acceptance criteria

- Boot parent is 3.5.16; no BOM-managed artifact carries a local version pin; springdoc 2.8.x and
  resilience4j 2.3.0 resolve; `mvnw -B clean package` green.
- `auto-commit: false` present; `connection-test-query` gone; pool fixed at 20/20.
- No 500 body contains exception class names, Oracle error text, or raw exception messages;
  DB failures on the qualification path return 500, not 422.
- Catalog list mode enforces `app.catalog.max-rows`; controllers validate params via
  bean validation.
- No `@TimeLimiter` remains; no field injection remains; one cache config source; one passing-score
  source; `RecordCharsetDecoder` is exercised in production code; unused metric and dead CORS
  property removed; actuator exposes only `health,info,prometheus,metrics`.
- Test suite: context-load + web slices + JPQL repository tests + service units, all green via
  `mvnw test` without Docker.
- The `{success, result, err}` envelope, URL prefixes, and success-path response bodies are
  byte-for-byte unchanged.

## 8. References

- Spring Boot 4.0 Migration Guide: https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide
- Spring Boot versions & EOL (July 2026): https://www.herodevs.com/blog-posts/spring-boot-versions-eol-dates-and-latest-releases-april-2026
- Upgrading Spring Boot (official): https://docs.spring.io/spring-boot/upgrading.html
- HikariCP best practices for Oracle + Spring Boot (Oracle Developers): https://medium.com/oracledevs/hikaricp-best-practices-for-oracle-database-and-spring-boot-4d6723621c0b
- HikariCP configuration (`connection-test-query` / `isValid`, pool sizing): https://github.com/brettwooldridge/HikariCP
- Spring Boot virtual threads guidance (deferred decision): https://bell-sw.com/blog/a-guide-to-using-virtual-threads-with-spring-boot/
