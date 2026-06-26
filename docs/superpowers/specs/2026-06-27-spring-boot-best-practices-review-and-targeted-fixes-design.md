# Spring Boot Best-Practices Review & Targeted Fixes — Design

- **Date:** 2026-06-27
- **Status:** Approved design (pre-implementation)
- **Scope:** Structure + core backend patterns of the EPMM PM Certify service
- **Source under review:** `spring_boot_skeleton_epmm_v23_consolidated.md` (Java 17, Spring Boot 3.5.0)

## 1. Purpose

Review the EPMM PM Certify service against current (2025–2026) Spring Boot best practices,
focused on project structure and core backend patterns, then design a set of **targeted,
contract-preserving fixes**. This cycle produces two artifacts:

1. **This design spec** — the formal review (findings + severity) and the precise fix design.
2. **An extracted, fixed project** (implemented in the step that follows) — the code blocks from
   the consolidated `.md` materialized into a real `epmm-pm-certify/` Maven tree, with the fixes
   applied and a verified compile.

The consolidated `.md` is **left intact** as the historical skeleton. We do not edit
code-blocks-in-markdown; we extract to real `.java` files and fix there, so the result actually
compiles.

## 2. Review — what already matches best practice

The service is sound on the fundamentals emphasized by current guidance:

- **Constructor injection everywhere** (no field injection except Spring `@Value`).
- **DTOs/records at the boundary; JPA entities never leave the service layer; `open-in-view: false`.**
  This is exactly the recommended way to avoid lazy-loading-in-the-view and over-exposure.
- **Read-only transactions by default**, write paths explicitly annotated.
- **Centralized `@RestControllerAdvice`** exception handling with a consistent error contract.
- **Bean Validation on request DTOs**; externalized configuration; no secrets in code.

These are kept as-is.

## 3. Review — findings (divergences), by severity

| # | Severity | Finding |
|---|----------|---------|
| F1 | **High** | `ExamResultService.submit()` self-invokes `this.saveResult()` and `this.markSignOffStatus()` — both `protected` and `@Transactional(REQUIRES_NEW)`. Self-invocation bypasses the Spring proxy, and `@Transactional` on non-public methods is ignored, so the intended new-transaction semantics never apply. |
| F2 | **High** | The three annotated controllers (`ExamConfigController`, `ExamResultController`, `CertifiedUserController`) use `import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;`. Java has no import aliasing — this does not compile. |
| F3 | Medium | Metrics in `CatalogMetrics` / `QualificationMetrics` tag timers and counters by **`sectId`**, an unbounded value. High-cardinality metric tags are a known Micrometer/Prometheus anti-pattern (one meter time-series per distinct `sectId`). |
| F4 | Low | `common/ApiResponseAdvice.java` (`ResponseBodyAdvice`) is effectively dead: every controller already returns `ApiResponse<T>`, so `beforeBodyWrite` is a no-op that still runs on every response. The document itself marks it "optional." |
| F5 | Awareness | Error responses use the custom `{success, result, err}` envelope rather than Spring Boot 3's standardized `ProblemDetail` (RFC 9457). This is a deliberate frontend contract — noted as a conscious decision, not a defect. |
| F6 | Awareness | Project is **package-by-layer**. Appropriate at this size; feature-based packaging is favored as a service grows / for multiple teams. |
| F7 | **Time-sensitive (context)** | Spring Boot **3.5.0** reaches OSS end-of-life **2026-06-30**. 4.0.x is current stable. A version bump is out of scope here but is the top follow-up. |

## 4. Fix design

All fixes preserve existing external contracts (the `ApiResponse` envelope shape, URL prefixes,
endpoint behavior).

### F1 — Transaction boundary

Extract the two database writes into a new injected collaborator bean so calls pass through the
Spring proxy and `REQUIRES_NEW` actually applies.

**New bean — `service/ExamResultWriter.java`:**

```java
@Service
public class ExamResultWriter {

    private final ExamResultRepository repo;

    public ExamResultWriter(ExamResultRepository repo) { this.repo = repo; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExamResultDto saveResult(ExamResultCreateRequest req) { /* moved from ExamResultService */ }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSignOffStatus(Long id, String status) { /* moved from ExamResultService */ }
}
```

**`ExamResultService` changes:**

- Remove the class-level `@Transactional(readOnly = true)`.
- Add `@Transactional(readOnly = true)` to the read methods (`list`, `get`) individually.
- Leave `submit()` **non-transactional** (pure orchestration) so no DB transaction is held across
  the external sign-off network call.
- Inject `ExamResultWriter`; `submit()` calls `writer.saveResult(...)`; `attemptSignOff(...)` calls
  `writer.markSignOffStatus(...)`.

**Behavior preserved:** each save commits in its own transaction; sign-off is attempted outside any
transaction; a sign-off failure does **not** roll back the saved result (it stays `PENDING` for the
hourly `ReconcileService` to retry). The only change is that these guarantees now actually hold.

### F2 — Controller compile blocker

Remove the aliased import in all three controllers. Reference the Swagger annotations by
fully-qualified name at their use sites inside `@ApiResponses(...)`, keeping the unqualified
`ApiResponse` bound to our envelope (`com.tsmc.pmc.common.ApiResponse`):

```java
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "...")
```

(Affects `ExamConfigController`, `ExamResultController`, `CertifiedUserController`.)

### F3 — Metric cardinality

Drop `sectId` as a tag dimension from `CatalogMetrics` and `QualificationMetrics` (timers,
counters, and distribution summaries). Keep bounded tags only (e.g. `outcome`). Per-method latency
is already captured by the `@Tracked` aspect's `app.service.duration` timer (tagged by
class/method/outcome). Update the call sites in `ExamConfigService.findCatalogBySect` and
`CertifiedUserService.findGroupCertificationsForSection` accordingly. Result-size / row-count
information is retained as aggregate distribution summaries (without the `sectId` tag).

### F4 — Remove dead advice

Delete `common/ApiResponseAdvice.java`. No registration changes are needed (it was wired only via
`@RestControllerAdvice`). All controllers already return `ApiResponse<T>`, so response bodies are
unchanged. Reversible if a non-envelope return type is ever introduced.

## 5. Conscious decisions — documented, no code change

- **Keep the `{success, result, err}` envelope.** It is an established frontend contract. RFC 9457
  `ProblemDetail` is the modern standard for error bodies; revisit only if the API is exposed
  publicly/externally where interoperability matters.
- **Keep package-by-layer.** Correct for the current size (3 domains, ~41 files; `dto/` is already
  split by feature). Revisit feature-based packaging when domains exceed ~5 or multiple teams own
  the codebase.
- **Spring Boot 3.5.0 → EOL 2026-06-30.** Flagged as the most time-sensitive item; the upgrade is a
  separate effort (its own dependency and testing surface) and is the top follow-up below.

## 6. Extraction & verification plan

1. Materialize all artifacts from the `.md` into the `epmm-pm-certify/` tree exactly as laid out in
   section 1 of the document: 41 Java files, `application.yaml`, `logback-spring.xml`, `pom.xml`,
   `Dockerfile`, `.dockerignore`, and the 4 `k8s/` manifests.
2. Generate the Maven wrapper (`mvn -N wrapper:wrapper`) — it is referenced throughout the document
   but not present in the tree.
3. Apply fixes F1–F4 during extraction (new `ExamResultWriter`, controller imports, metric tags,
   remove `ApiResponseAdvice`).
4. Verify with `mvn -B clean package`.

**Verification scope (honest caveats):**
- We verify **compile + jar packaging**, not application boot. Full `spring-boot:run` requires a real
  Oracle database (`spring.jpa.hibernate.ddl-auto: validate` + a live datasource).
- Extraction may surface **additional latent compile errors** not visible from review. The
  implementation plan will fix compile errors as encountered to reach a green `mvn package`; any
  finding beyond the trivial will be noted back for confirmation before non-mechanical changes.

## 7. Out of scope (follow-ups, each its own future cycle)

1. **Spring Boot version upgrade** (3.5.0 → 3.5.x latest or 4.0.x) — top priority given EOL.
2. Package-by-feature restructure.
3. MapStruct for DTO/entity mapping (replacing hand-written `toDto()`).
4. RFC 9457 `ProblemDetail` migration for error responses.
5. A test suite — the skeleton ships none.

## 8. Acceptance criteria

- A real `epmm-pm-certify/` Maven project exists, extracted from the document.
- `mvn -B clean package` succeeds.
- F1: sign-off persistence lives in `ExamResultWriter`; `ExamResultService.submit()` is
  non-transactional and delegates through the injected bean; no `protected @Transactional` methods
  remain; read methods carry method-level `readOnly = true`.
- F2: no `import ... as ...` remains; controllers compile.
- F3: no metric is tagged by `sectId`.
- F4: `ApiResponseAdvice` is gone; all endpoints still return the `ApiResponse` envelope.
- The `{success, result, err}` envelope, URL prefixes, and endpoint behavior are unchanged.

## 9. References

- Baeldung — Recommended package structure: https://www.baeldung.com/spring-boot-package-structure
- Package-by-layer vs package-by-feature: https://medium.com/@akintopbas96/spring-boot-code-structure-package-by-layer-vs-package-by-feature-5331a0c911fe
- DTOs instead of entities: https://www.javaguides.net/2025/02/use-dtos-instead-of-entities-in-api.html
- `@Transactional` self-invocation pitfall: https://medium.com/@ebenezerb/understanding-the-self-invocation-problem-with-transactional-annotation-in-spring-2b5b06286880
- `@Transactional` proxy gotchas: https://dev.to/thellu/why-transactional-doesnt-work-in-spring-7-proxy-gotchas-and-fixes-1l2b
- Spring error handling / ProblemDetail (RFC 9457): https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html
- Spring Boot versions & EOL (April 2026): https://www.herodevs.com/blog-posts/spring-boot-versions-eol-dates-and-latest-releases-april-2026
