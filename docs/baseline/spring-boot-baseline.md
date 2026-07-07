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

**1.7 (MUST)** Business logic throws; it never builds an error response itself and never swallows
an exception. Every exception propagates to the single `@RestControllerAdvice`, the only place
that turns an exception into the envelope + HTTP status. The only sanctioned `catch` is a
deliberate domain translation into `BusinessException`.
*Reference:* `skills/spring-boot-service/references/web-contract.md` ("Throw, don't handle");
`src/main/java/com/tsmc/pmc/service/CertifiedUserService.java`.
*Prevents:* per-endpoint ad-hoc `try/catch` that duplicates or drifts from the advice, and
swallow-and-null failures the client and advice never see.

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
timeout — the WebClient connector's `responseTimeout` paired with a `.block(ceiling)` upper bound
just above it. External HTTP calls use **WebClient**, not `RestTemplate` (`RestTemplate` has been
in maintenance mode since Spring Framework 6.1 — new code does not start on it). `@TimeLimiter`
MUST NOT be used on synchronous methods — it only acts on `CompletionStage` returns and is silently
inert otherwise.
*Reference:* `src/main/java/com/tsmc/pmc/client/SignOffClient.java` (now WebClient).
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

**4.11 (MUST)** Controller request AND response bodies are Java `record` types — immutable
boundary DTOs, never the JPA entity — Bean-Validated at the edge via `@Valid` plus per-component
constraint annotations (`@NotBlank`, `@NotNull`, `@Min`/`@Max`, ...). Every component carries a
real-value `@Schema(example=…)`, and operations provide realistic example payloads via
`@ExampleObject` (on the relevant request or response `@Content` — this repo demonstrates it on
the `list` GET's 200 response) so Swagger/OpenAPI renders concrete payloads, not empty schemas.
*Reference:* `skills/spring-boot-service/references/web-contract.md`;
`src/main/java/com/tsmc/pmc/dto/exam/ExamResultCreateRequest.java`,
`src/main/java/com/tsmc/pmc/dto/exam/ExamResultDto.java`,
`src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` (`@ExampleObject` on the `list`
response).
*Prevents:* opaque, example-free Swagger docs that force consumers to guess payload shapes.
