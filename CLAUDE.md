# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Repository state — read this first

This repo currently holds **one file**: `spring_boot_skeleton_epmm_v23_consolidated.md`. That single
Markdown document is a complete, self-contained "drop-in" specification of the **EPMM PM Certify**
backend (Java 17 + Spring Boot 3.5.0 + Maven). Every artifact — all 41 Java files, `pom.xml`,
`application.yaml`, `logback-spring.xml`, `Dockerfile`, `.dockerignore`, and 4 K8s manifests — lives
**inside that document as fenced code blocks**, indexed by a table of contents (sections 1–65).

There is **no extracted `src/` tree, no `pom.xml`, and no Maven wrapper on disk yet.** Before any
build/run command works you must materialize the files from the document into the `epmm-pm-certify/`
layout shown in section 1 ("Project tree"). Each `## NN. \`path\`` heading names the target file; the
code block beneath it is that file's contents.

The document is the source of truth. When asked to "change the code," clarify whether the user wants
the change made **in the document** (the spec) or in an **extracted project** — and keep the two in
sync if both exist.

## Commands (apply to the extracted project)

```bash
# Build the jar (skip tests for a fast image build)
./mvnw clean package
./mvnw -B clean package -DskipTests

# Run locally (needs DB_USER / DB_PASS env vars; DB_HOST/DB_PORT/DB_SERVICE optional)
./mvnw spring-boot:run

# Tests — none ship in the skeleton (only spring-boot-starter-test is on the classpath).
./mvnw test                              # whole suite
./mvnw test -Dtest=ClassName#methodName  # a single test once tests exist

# Container
docker build -t epmm-pm-certify:local .
```

The document references `./mvnw` everywhere, but the wrapper is not listed in the project tree —
generate it (`mvn -N wrapper:wrapper`) or use a system `mvn`. Deploy/verify/rollback runbooks are in
document sections 62–64.

## Architecture (the parts that span multiple files)

Classic layered Spring MVC: **controller → service → repository (Spring Data JPA) → Oracle**. Records
are used for DTOs and request bodies; JPA entities never leave the service layer (`open-in-view: false`).

**Unified response envelope.** Every endpoint returns `ApiResponse<T>` = `{ success, result, err }`
(`common/ApiResponse.java`). `GlobalExceptionHandler` maps every exception into the same envelope, and
business error messages follow a strict convention: `"<ClassName>.<methodName>.failed.: <reason>"`.
`ApiResponseAdvice` only wraps non-envelope return types and is otherwise a no-op.

**URL / context-path convention (easy to break).** The prefix `/rs/EpmmPmCertify/api/v1/...` is baked
into each controller's `@RequestMapping` — there is deliberately **no `server.servlet.context-path`**,
so `/actuator/**` (K8s probes, Prometheus scrape) stays at root. Springdoc is scoped with
`paths-to-match: /rs/EpmmPmCertify/api/**`. Changing any of these in isolation breaks Swagger, probes,
or scraping (see the rollback table in section 64).

**Three domains** (plus an `info` introspection endpoint):
- **exam-configs** — configured `(gmp, function, formNo)` forms. Identity is a **composite key**
  `(gmp_type_name, prdcty_function, form_no)`. The list endpoint is dual-mode: `?sectId=` →
  flat catalog with a boolean `configured`; `?gmpTypeName=&prdctyFunction=` → paged, configured-only.
- **exam-results** — per-user scores; submitting a passing score (≥ 80) triggers external sign-off.
- **certified-users** — the `qualification-all` hierarchical view: one block per `(gmp, function)`
  with a nested user list, built from a section-driven multi-CTE native query.

**Cross-cutting concerns:**
- **Metrics (AOP):** `@Tracked` on a service method/class makes `TrackedAspect` time it and emit
  `app.service.duration` with class/method/outcome tags. Domain-specific meter beans live in
  `metrics/` (`CatalogMetrics`, `QualificationMetrics`, `JdbcMetrics`, `ReconcileLagMetrics`,
  `ExamMetrics`, `ServiceMetrics`). Histogram buckets/SLOs are configured in `HistogramBucketsConfig`
  and `application.yaml`.
- **Caching:** Caffeine cache `catalog-by-sect` (10 min TTL, 500 entries). Catalog reads are
  `@Cacheable`; **every mutation carries `@CacheEvict(allEntries = true)`** — keep that invariant when
  adding write paths.
- **Resilience:** `SignOffClient` is wrapped by Resilience4j circuit breaker + bulkhead + time limiter,
  all under the instance name `signOff` (configured in `application.yaml`).
- **Transactions:** services are `@Transactional(readOnly = true)` by default; mutations add
  `@Transactional`. `ExamResultService.submit` saves the result, then attempts sign-off **outside** the
  DB transaction — a failed sign-off does **not** roll back the save; the row is left `PENDING` and an
  hourly `@Scheduled` `ReconcileService` cron is meant to retry. (Note: `submit` calls `saveResult` /
  `markSignOffStatus` via plain `this.` self-invocation, so their `REQUIRES_NEW` propagation is not
  actually applied by the Spring proxy — relevant if you touch this flow.)

**The MS950 / US7ASCII charset quirk (non-obvious, has a checklist item).** The Oracle column
`part.part_user.empl_chns_name` is declared `US7ASCII` but actually stores **MS950 (Big5)** bytes for
Chinese names. To bypass NLS conversion, the native query in `CertifiedUserRepository` wraps it in
`UTL_RAW.CAST_TO_RAW(...)` so JDBC returns raw `byte[]`; the projection getter returns `byte[]`; and
`CertifiedUserService` decodes it with the `MS950` charset. The reusable machinery is `@CharsetDecode`,
`RecordCharsetDecoder`, and `Us7AsciiCharsetCodec` in `common/`. Symptom of a broken path: `?` or
`????` instead of real names.

**Two heavy native queries** carry per-query `@QueryHints` `fetch_size=500`: the catalog query
(`ExamConfigRepository`, flat list + `configured` from a Y/N flag) and the qualification-all query
(`CertifiedUserRepository`, CTE chain: section → its GMP types → all sections with those types → their
users, CROSS JOINed with configured forms, LEFT JOINed to passing+signed results for `isCertified`).
`spring.jpa.hibernate.ddl-auto: validate` — schema is never auto-created/updated against TSMC Oracle.

## Deployment

K8s manifests are in `k8s/` (`configmap`, `deployment`, `service`, and an Istio `virtualservice`).
The DB `Secret` (`epmm-db-credentials`) is **not** in the repo — create it with `kubectl create secret`.
Before deploying, search-replace the placeholders called out in section 1 of the document
(`registry.tsmc.com/epmm/pm-certify`, `${IMAGE_TAG}`, `epmm-pm-certify.tsmc.com`, namespace `epmm`,
`ora-host:1521/SVC`, `signoff-svc:8443/...`). JVM container flags are passed via `JAVA_TOOL_OPTIONS`
(`MaxRAMPercentage=70`).

## Gotchas when extracting code from the document

- The three controllers (`ExamConfigController`, `ExamResultController`, `CertifiedUserController`) use
  `import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;`. **Java has no
  import aliasing** — this will not compile as written. Replace it with a fully-qualified reference (or
  a rename) when materializing those files.
- `vNN` / `vNN §N` tags throughout the document (e.g. "v22 baseline", "v23 §13") are change-provenance
  markers explaining why a decision was made — they are not files, packages, or code.
