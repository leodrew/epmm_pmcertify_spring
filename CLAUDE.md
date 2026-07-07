# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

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

The two read-heavy native queries (catalog, qualification-all) have since been **wired to the real
TSMC tables**, replacing the skeleton placeholder CTEs. Three root-level `*.sql` files hold these:
`examConfigCataLog.sql` and `CertifiedUserRepository_qualification_all_perf.sql` mirror what is wired
into their repositories; `examResultCatalog.sql` is a **net-new, not-yet-wired** per-examinee catalog
(held pending schema confirmation — see its header). Table/column names are unverified against TSMC
Oracle (no DDL in repo); the `.sql` headers and repo javadocs carry `❓CONFIRM` flags.

## Commands (apply to the extracted project)

```bash
# Build the jar (skip tests for a fast image build)
./mvnw clean package
./mvnw -B clean package -DskipTests

# Run locally (needs DB_USER / DB_PASS env vars; DB_HOST/DB_PORT/DB_SERVICE optional)
./mvnw spring-boot:run

# Tests — no-Docker suite (H2 test profile): context-load, web slices, JPQL @DataJpaTest, service units.
./mvnw test                              # whole suite
./mvnw test -Dtest=ClassName#methodName  # a single test

# Container
docker build -t epmm-pm-certify:local .
```

The Maven wrapper (`mvnw` / `mvnw.cmd`) is generated and committed, so
`./mvnw -B clean package` works without a system Maven. Deploy/verify/rollback
runbooks remain in document sections 62–64.

## Architecture (the parts that span multiple files)

Classic layered Spring MVC: **controller → service → repository (Spring Data JPA) → Oracle**. Records
are used for DTOs and request bodies; JPA entities never leave the service layer (`open-in-view: false`).

**Unified response envelope.** Every endpoint returns `ApiResponse<T>` = `{ success, result, err }`
(`common/ApiResponse.java`). `GlobalExceptionHandler` maps every exception into the same envelope, and
business error messages follow a strict convention: `"<ClassName>.<methodName>.failed.: <reason>"`.
500 bodies are sanitized — generic message + `(ref: <traceId>)`; details are only in server logs. 422
is reserved for `BusinessException`.

**URL / context-path convention (easy to break).** The prefix `/rs/EpmmPmCertify/api/v1/...` is baked
into each controller's `@RequestMapping` — there is deliberately **no `server.servlet.context-path`**,
so `/actuator/**` (K8s probes, Prometheus scrape) stays at root. Springdoc is scoped with
`paths-to-match: /rs/EpmmPmCertify/api/**`. Changing any of these in isolation breaks Swagger, probes,
or scraping (see the rollback table in section 64). Actuator exposure is trimmed to
`health,info,prometheus,metrics` only.

**Three domains** (plus an `info` introspection endpoint):
- **exam-configs** — configured `(gmp, function, formNo)` forms. Identity is a **composite key**
  `(gmp_type_name, prdcty_function, form_no)`. The list endpoint is dual-mode: `?sectId=` →
  flat catalog with a boolean `configured`; `?gmpTypeName=&prdctyFunction=` → paged, configured-only.
  The unpaginated `?sectId=` list is capped by `app.catalog.max-rows` — exceeding it fails fast with
  a 422 rather than returning an unbounded result.
- **exam-results** — per-user scores; submitting a passing score triggers external sign-off. The
  passing threshold has a single source, `app.exam.passing-score` (default 80), which is also bound
  into the qualification-all native query as `:passingScore`.
- **certified-users** — the `qualification-all` hierarchical view: one block per `(gmp, function)`
  with a nested user list, built from a section-driven multi-CTE native query.

**Cross-cutting concerns:**
- **Metrics (AOP):** `@Tracked` on a service method/class makes `TrackedAspect` time it and emit
  `app.service.duration` with class/method/outcome tags. Domain-specific meter beans live in
  `metrics/` (`CatalogMetrics`, `QualificationMetrics`, `JdbcMetrics`, `ReconcileLagMetrics`,
  `ExamMetrics`, `ServiceMetrics`). Histogram buckets/SLOs are configured in `HistogramBucketsConfig`
  and `application.yaml`.
- **Caching:** Caffeine cache `catalog-by-sect` (10 min TTL, 500 entries), configured **only** in
  `application.yaml` (`spring.cache.caffeine.spec`) — there is no `CacheConfig` bean; the cache-name
  constant lives on `ExamConfigService` (`CATALOG_BY_SECT`). Catalog reads are `@Cacheable`; **every
  mutation carries `@CacheEvict(allEntries = true)`** — keep that invariant when adding write paths.
- **Resilience:** `SignOffClient` is wrapped by Resilience4j circuit breaker + bulkhead, both under the instance name `signOff` (configured in `application.yaml`). `SignOffClient` now uses **WebClient** (not `RestTemplate`, which has been in maintenance mode since Spring Framework 6.1): the effective call timeout is the WebClient connector's `responseTimeout` (`app.signoff.read-timeout`), backed by a `.block(ceiling)` upper bound just above it — there is deliberately no `@TimeLimiter` (inert on synchronous methods).
- **Transactions:** services are `@Transactional(readOnly = true)` by default (class-level on
  `ExamConfigService`/`CertifiedUserService`; per read method on `ExamResultService`).
  `ExamResultService.submit` is non-transactional orchestration: it delegates the two writes to a
  separate injected `ExamResultWriter` bean whose methods are `@Transactional(REQUIRES_NEW)`. The
  writer is a separate bean on purpose — a self-invoked `@Transactional` method is ignored by the
  Spring proxy, so the propagation only applies when the call crosses a bean boundary. Sign-off is
  attempted **outside** any DB transaction; a failed sign-off does **not** roll back the save — the
  row is left `PENDING` for the hourly `@Scheduled` `ReconcileService` cron to retry. Hikari runs
  `auto-commit: false`, paired with `hibernate.connection.provider_disables_autocommit: true` — keep
  these two in lockstep.

**The MS950 / US7ASCII charset quirk (non-obvious, has a checklist item).** The Oracle column
`part.part_user.empl_chns_name` is declared `US7ASCII` but actually stores **MS950 (Big5)** bytes for
Chinese names. To bypass NLS conversion, the native query in `CertifiedUserRepository` wraps it in
`UTL_RAW.CAST_TO_RAW(...)` so JDBC returns raw `byte[]`; the projection getter returns `byte[]`; and
`CertifiedUserService` decodes it with the `MS950` charset. The reusable machinery is `@CharsetDecode`/`RecordCharsetDecoder` (read) and
`@CharsetEncode`/`RecordCharsetEncoder`/`Us7AsciiCharsetCodec.encode` (write, strict) in `common/`. Symptom of a broken path: `?` or
`????` instead of real names. NULL `EMPL_CHNS_NAME` values are normalized to `""` by
`CertifiedUserRow`'s compact constructor — the response contract guarantees the field is always
present.

**Two heavy native queries** carry per-query `@QueryHints` `fetch_size=500` and are wired to the **real
TSMC tables** (`PART_EQP`, `EPMS_*`, `EPMM_PMITEM_*`, `EPMM_TM_TOOL_INFO`, `PART_USER`,
`EPMM_PM_CERTIFY_EXAM_RESULT`): the catalog query (`ExamConfigRepository.findCatalogBySect`, flat list +
`configured` from a Y/N flag) materializes the section's equipment→GMP-type map once and reuses it; the
qualification-all query (`CertifiedUserRepository`) does the same, derives related sections + users, and
computes `isCertified` as *passed all required forms* per `(gmp, function)` (emitted `1/0` → `Boolean`,
one row per user/gmp/function). Names are **unverified against TSMC Oracle** (no DDL in repo): watch
`EPMS_PMS_GMP_EQP.EQP_ID`, `EPMM_TM_TOOL_INFO`, `IS_EXAM_FORM = 'Y'` vs `1`, and `PART_USER` is referenced
**unqualified** (vs `part.part_user` above — reconcile on `ORA-00942`).
`spring.jpa.hibernate.ddl-auto: validate` — schema is never auto-created/updated against TSMC Oracle.

## Deployment

K8s manifests are in `k8s/` (`configmap`, `deployment`, `service`, and an Istio `virtualservice`).
The DB `Secret` (`epmm-db-credentials`) is **not** in the repo — create it with `kubectl create secret`.
Before deploying, search-replace the placeholders called out in section 1 of the document
(`registry.tsmc.com/epmm/pm-certify`, `${IMAGE_TAG}`, `epmm-pm-certify.tsmc.com`, namespace `epmm`,
`ora-host:1521/SVC`, `signoff-svc:8443/...`). JVM container flags are passed via `JAVA_TOOL_OPTIONS`
(`MaxRAMPercentage=70`).

## Baseline for other projects

`docs/baseline/spring-boot-baseline.md` holds the numbered rules other EPMM Spring Boot
services follow (in their own repos — no shared starter), with this repo as the reference
implementation; `docs/baseline/adoption-migration-guide.md` is the phased migration plan.
When changing exception advice, metrics, charset codec, or config contracts here, keep the
baseline doc in sync — every rule cites a file in this repo.

`skills/spring-boot-service/` packages the same rules as a reusable Claude Code skill (`SKILL.md`
+ topic references under `references/`) for adopting projects to load directly.

## Reading the historical skeleton document

The consolidated `.md` is kept only as a design reference; the extracted tree is authoritative. Two
things to know if you ever copy from it again:

- Its three controllers use `import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;`
  — **invalid Java** (no import aliasing). The extracted controllers already replace this with
  fully-qualified Swagger annotations; don't reintroduce the alias.
- `vNN` / `vNN §N` tags throughout the document (e.g. "v22 baseline", "v23 §13") are change-provenance
  markers explaining why a decision was made — they are not files, packages, or code.
