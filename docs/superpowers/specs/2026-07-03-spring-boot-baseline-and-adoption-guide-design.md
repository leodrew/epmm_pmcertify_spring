# Spring Boot Baseline, Adoption Guide & MS950 Encoder — Design

- **Date:** 2026-07-03
- **Status:** Approved design (pre-implementation)
- **Scope:** Reusable best-practice baseline for other TSMC Spring Boot projects + completion of
  the charset machinery (encoder) in this reference repo
- **Companion spec:** `2026-07-02-spring-boot-3.5-hardening-and-db-tuning-design.md` — implements
  first; this cycle documents the post-hardening state and must not describe pre-fix behavior.

## 1. Purpose and decisions

Other teams should be able to follow this project's Spring Boot practices — the exception-advice
pattern, the metrics rules, the charset codec — in **their own repositories**. Decisions made with
the user:

| Question | Decision |
|---|---|
| What does "migration plan" target? | **Other projects migrating onto our baseline** (not this project's 4.x upgrade — that remains a separate follow-up). |
| Packaging of the baseline? | **Documentation + copy-paste reference.** A shared starter library was considered and explicitly rejected: every project builds its own repo; no project depends on this one. This repo is the canonical, working reference implementation. |
| Encoder use case? | **Writing Chinese text to US7ASCII-declared Oracle columns** (INSERT/UPDATE binds) — the write-path mirror of the existing read-path decoder. |

Consequence of the docs-based choice: drift across projects is possible. Mitigation: every
baseline rule cites a reference file in this repo, and the migration guide requires provable
(test-backed) compliance per phase, so "following the baseline" is checkable in review.

## 2. Deliverables

1. **`docs/baseline/spring-boot-baseline.md`** — the numbered rules (the "our rules" document).
2. **`docs/baseline/adoption-migration-guide.md`** — the phased migration plan an existing
   Spring Boot project follows to comply.
3. **MS950 encoder** in this repo's `common/` package — codec, annotation, record processor,
   documented SQL write pattern, tests — so the reference implementation covers both directions
   before anyone copies it.

Ordering: **hardening cycle implements first**, then the encoder, then the two documents.
The baseline describes the post-hardening state (sanitized exception advice, autocommit contract,
trimmed actuator); writing it against today's code would document the bugs.

## 3. Design — the baseline document

Format per rule: **the rule (MUST/SHOULD)** → *why* → **reference** (file in this repo) →
**common mistake it prevents**. No rule ships without a working example in this repo.

### Rule group 1 — Error contract & exception advice

- Every endpoint returns the `{success, result, err}` envelope (`common/ApiResponse.java`).
- Exactly one `@RestControllerAdvice` maps all exceptions to the envelope
  (`common/GlobalExceptionHandler.java`) with the canonical status semantics:
  400 = request/validation defects; 422 = business-rule failures (`BusinessException` only);
  500 = infrastructure failures.
- Error messages follow `<ClassName>.<methodName>.failed.: <reason>`.
- **500 bodies MUST NOT leak internals** — generic message + traceId reference; class names,
  SQL/driver error text, and raw exception messages appear only in server logs (correlated via
  the MDC traceId set by the request-logging filter).
- `BusinessException` MUST NOT be used to wrap infrastructure failures (the 422-misclassification
  mistake fixed in the hardening cycle).

### Rule group 2 — Metrics rules

- Service timing via the `@Tracked` aspect (`metrics/Tracked.java`, `metrics/TrackedAspect.java`)
  emitting `app.service.duration` tagged `class`/`method`/`outcome` only.
- **Bounded-cardinality law:** no IDs, no user-supplied values, no unbounded domain values as
  meter tags (the mistake removed twice in this repo's history: `sect_id` F3, then
  `certificationChange`).
- Meter naming: `app.<domain>.<thing>.duration` for timers; distribution summaries for sizes.
- Histogram/SLO buckets configured centrally (`config/HistogramBucketsConfig.java`), URI-tag
  normalization for actuator/swagger noise (`config/MeterTagFilterConfig.java`).
- Prometheus exposure through actuator with a minimal endpoint surface
  (`health,info,prometheus,metrics` — nothing sensitive without security on the classpath).

### Rule group 3 — Charset codec (Oracle US7ASCII / MS950 quirk)

- Applies to columns declared `US7ASCII` that actually store MS950/Big5 bytes
  (e.g. `part.part_user.empl_chns_name`).
- **Read path:** wrap the column in `UTL_RAW.CAST_TO_RAW(...)` in native SQL → projection returns
  `byte[]` → decode via `@CharsetDecode("MS950")` + `RecordCharsetDecoder` /
  `Us7AsciiCharsetCodec.decode`.
- **Write path (new):** encode via `Us7AsciiCharsetCodec.encode` /
  `@CharsetEncode("MS950")` + `RecordCharsetEncoder` → bind `byte[]` through
  `UTL_RAW.CAST_TO_VARCHAR2(:raw)` in native SQL — the exact inverse of the read path.
- Diagnosis table: `?`/`????` in names ⇒ an NLS conversion happened somewhere on the path.

### Rule group 4 — Core Spring rules

- Constructor injection only (no field injection, including `@Value` fields and config classes).
- Records for DTOs/requests; JPA entities never cross the service boundary;
  `open-in-view: false`.
- Transactions: class-level `readOnly = true` default, explicit write overrides;
  `REQUIRES_NEW` only via a **separate injected bean** (self-invocation bypasses the proxy);
  no transaction held across network calls.
- Caching invariant: every mutation path carries `@CacheEvict`; one cache-config source.
- Resilience on every external call: circuit breaker + bulkhead + real timeouts;
  no `@TimeLimiter` on synchronous methods (inert).
- Hikari/Oracle config contract: `provider_disables_autocommit: true` **requires**
  `hikari.auto-commit: false`; no `connection-test-query` with a JDBC4 driver; modest fixed pool;
  implicit statement cache + row prefetch tuned; `ddl-auto: validate`.
- Validation: `@Valid` on bodies **and** `@Validated` + constraints on query/path params.
- Dependency versions: prefer Boot-BOM-managed artifacts; pin only what the BOM does not manage;
  stay on an OSS-supported Boot line.
- Graceful shutdown + startup/liveness/readiness probes at actuator root (no context-path);
  API prefix baked into controller mappings.

## 4. Design — the adoption/migration guide

Phased; each phase independently shippable with acceptance criteria and required tests, so
compliance is provable rather than claimed.

- **Phase 0 — Assess:** copy the scoring checklist (one row per baseline rule:
  compliant / partial / missing) into the adopting repo as the migration tracker; record the
  project's Boot version against currently supported lines.
- **Phase 1 — Foundations:** supported Boot version; BOM-managed dependencies; config contract
  (autocommit pairing, pool sizing, test-query removal, actuator trim, graceful shutdown).
- **Phase 2 — Web contract:** envelope + exception advice (copy the reference classes and adapt),
  sanitized 500s, bean validation on bodies and params.
- **Phase 3 — Observability:** `@Tracked` aspect, bounded tags, histogram buckets, Prometheus.
- **Phase 4 — Data layer:** transaction rules, caching invariant; charset codec (both directions)
  only for projects touching the Big5-in-US7ASCII columns.
- **Verification per phase:** the test patterns from the hardening cycle (context-load, web-slice
  asserting envelope + sanitized errors, unit tests for codec/cache) named as the required
  evidence for each phase's exit.

## 5. Design — the MS950 encoder

Mirror of the read machinery, same package (`com.tsmc.pmc.common`), same naming style:

- **`Us7AsciiCharsetCodec.encode(String value, String charsetName)` → `byte[]`** — strict mode:
  unmappable characters fail fast (`CharacterCodingException` surfaced as a clear runtime
  exception), never silent `?` substitution — silent corruption is the exact bug class this
  machinery exists to prevent. Null/empty semantics match `decode`.
- **`@CharsetEncode("MS950")`** annotation (`common/CharsetEncode.java`) +
  **`RecordCharsetEncoder`** component — reflective mirror of `RecordCharsetDecoder`, converting
  annotated outbound record components to `byte[]` before binding.
- **Documented SQL write pattern** (in the baseline doc, rule group 3): native `INSERT`/`UPDATE`
  binding the encoded `byte[]` via `UTL_RAW.CAST_TO_VARCHAR2(:raw)`.
- **Honest caveat, stated in the docs:** this service has no Chinese-text write path today, so the
  encoder ships as codec + annotation + documented pattern + tests here; the first adopting
  project that writes Chinese names is its first production user. The write pattern carries a
  `❓CONFIRM`-style note until exercised against real Oracle.
- **Tests (no Docker):** round-trip property `decode(encode(s)) == s` with real Big5 sequences
  (e.g. 王小明); unmappable-character failure case; null/empty handling; annotation-driven
  encoding through `RecordCharsetEncoder`.

## 6. Verification

- Encoder + tests green in plain `mvnw test`; round-trip asserted with known byte sequences.
- Both documents exist under `docs/baseline/`, describe only post-hardening behavior, and every
  rule cites a real file in this repo.
- The migration guide's Phase 0 checklist enumerates exactly the rules in the baseline doc
  (no drift between the two documents).

## 7. Out of scope (follow-ups)

1. This project's Spring Boot 4.x migration plan (unchanged follow-up from the hardening spec).
2. A shared starter library — explicitly rejected for now; revisit only if doc-based adoption
   shows unacceptable drift across projects.
3. `ReconcileService` retry wiring; Testcontainers Oracle integration tests; TSMC DDL
   verification.

## 8. Acceptance criteria

- `docs/baseline/spring-boot-baseline.md` exists with the four rule groups, each rule carrying
  why + reference file + prevented mistake.
- `docs/baseline/adoption-migration-guide.md` exists with Phases 0–4, per-phase acceptance
  criteria and required test evidence, and a copyable Phase 0 checklist covering every baseline
  rule.
- `Us7AsciiCharsetCodec.encode`, `@CharsetEncode`, and `RecordCharsetEncoder` exist, are strict on
  unmappable input, and are covered by round-trip + failure tests passing via `mvnw test`.
- No baseline rule contradicts the implemented hardening-cycle behavior.
- This repo builds green (`mvnw -B clean package`) with the encoder included.
