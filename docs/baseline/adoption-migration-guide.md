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
