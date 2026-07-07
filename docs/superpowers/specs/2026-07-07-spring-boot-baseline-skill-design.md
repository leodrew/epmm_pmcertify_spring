# Design: `spring-boot-service` skill — the EPMM baseline as a reusable skill

**Date:** 2026-07-07
**Status:** Approved (brainstorming) → ready for implementation plan
**Supersedes/extends:** `2026-07-03-spring-boot-baseline-and-adoption-guide-design.md`
(that spec produced `docs/baseline/spring-boot-baseline.md` +
`docs/baseline/adoption-migration-guide.md`; this spec turns them into a skill).

## Goal

Turn the EPMM Spring Boot baseline (24 rules + two new ones) from *documentation you
read* into a **Claude Code skill you invoke** — so any Spring Boot project, in its own
repo, can build or migrate onto the baseline fast, with copy-ready code that is proven
accurate rather than paraphrased.

Two rules are added beyond the current 24:

- **WebClient for external calls** (replaces `RestTemplate`).
- **Throw, don't handle locally** — all exceptions propagate to the single
  `@RestControllerAdvice`; business logic never builds error responses.

First-class coverage is expanded for the five areas the user called out:
**error handling, logging, monitoring, database, server resources.**

## 1. Skill identity & the self-contained principle

- **Name:** `spring-boot-service`.
- **Source of truth:** authored in *this* repo at `skills/spring-boot-service/`,
  co-located with the reference implementation so snippets stay in sync when the cited
  code changes.
- **Distribution:** consumed by other projects by copying the skill directory into their
  `.claude/skills/` (or a user-level `~/.claude/skills/`). This repo (`epmm-pm-certify`)
  remains the canonical reference; the skill is the portable carrier. There is
  deliberately **no shared starter library** — consistent with the baseline.
- **Load-bearing principle — self-contained snippets, not citations.** The baseline doc
  works by *citing* file paths in this repo. A skill cannot: in another project's repo,
  `epmm-pm-certify` is not on disk. Therefore every reference file **inlines the actual
  copy-ready code** (traced + verified from this repo) plus package-adaptation notes.
  Zero dependency on this repo being present at consume time.

## 2. Two-mode workflow

`SKILL.md` is a lean router: detect intent, then progressively disclose only the
reference files the current task needs.

- **Mode A · Greenfield** ("build a new Spring Boot service the right way") → scaffold
  the patterns from commit zero, in dependency order: foundations → web contract →
  observability → data.
- **Mode B · Migration** ("bring an existing service onto the baseline") → drive the
  Phase 0 assessment table + Phases 1–4 from `adoption-migration-guide.md`; each phase
  ends in provable test evidence.

## 3. The 9 reference files

`SKILL.md` + 9 progressive-disclosure reference files, each self-contained with traced,
copy-ready snippets. Organized to give first-class coverage to the five priorities, plus
the specialized carriers.

| # | File | Covers | Priority |
|---|------|--------|----------|
| 1 | `web-contract.md` | `ApiResponse` envelope; single `@RestControllerAdvice` with 400/422/500 semantics; sanitized 500s + traceId; `<Class>.<method>.failed.: <reason>` message convention; **throw-don't-handle**; edge validation (`@Valid` bodies + param constraints, Spring 6.1 method validation) | error handling |
| 2 | `logging.md` | MDC `traceId` request filter; structured logging; log levels; what must never be logged (secrets, PII, SQL/driver text) | logging |
| 3 | `monitoring.md` | `@Tracked` aspect timer; the bounded-cardinality law; meter naming + SLO buckets; actuator surface trim; `uri`-tag normalization | monitoring |
| 4 | `database.md` | Hikari/Hibernate autocommit pairing; fixed-pool contract; transactions (readOnly default, `REQUIRES_NEW` via separate bean); JPA-never-crosses-service; `open-in-view:false`; `ddl-auto:validate` | database |
| 5 | `external-calls.md` | **WebClient mandated**; circuit breaker + bulkhead + real timeout; `@TimeLimiter` effective only on reactive returns | — |
| 6 | `caching.md` | Caffeine invariant: evict-all on every mutation; single config source | — |
| 7 | `server-resources.md` | JVM/container memory (`MaxRAMPercentage`); graceful shutdown + lifecycle timeout; K8s probes; API-prefix-no-context-path convention; BOM-managed deps + supported Boot line; constructor injection; records at boundary | server resources |
| 8 | `charset-codec.md` | MS950/US7ASCII read + write; strict encode (**conditional** — only for Big5-in-US7ASCII columns) | — |
| 9 | `testing.md` | No-Docker H2 safety net: context load; web slices asserting the contract; JPQL `@DataJpaTest`; service units — the per-phase exit evidence | — |

Two deliberate consolidations keep it at a navigable 9 rather than 12 fragments:
**validation lives inside `web-contract.md`** (it is the 400 half of the same edge
contract), and **deps/config/injection fold into `server-resources.md`** (all "how the
process is wired to run").

## 3a. New rule — "Throw, don't handle" (`web-contract.md`)

Business logic *raises* exceptions; it never builds error responses or swallows them.
Every exception — validation, business-rule, infra — propagates to the single
`@RestControllerAdvice` (`GlobalExceptionHandler`), the **only** place that turns an
exception into the `{success,result,err}` envelope + HTTP status.

The **only** legitimate `catch` in a controller/service is a deliberate *domain
translation*: catching a low-level condition to re-throw a `BusinessException` with the
`<Class>.<method>.failed.: <reason>` message (→ 422). Forbidden: per-endpoint
`try/catch` that returns an error body; log-and-return-null; `catch (Exception e)` that
hides the failure.

This is the converse of the baseline's existing "one advice maps everything" rule (1.2):
it governs the **throw site**, not just the handler. Ships with a good-vs-bad code
example. It complements — does not contradict — rule 1.5 (do not wrap infrastructure
exceptions in `BusinessException`).

## 4. WebClient rule specifics (`external-calls.md`)

**Rule (MUST).** External HTTP calls use **WebClient**, not `RestTemplate`
(`RestTemplate` has been in maintenance mode since Spring Framework 6.1). This is the one
place the reference repo currently diverges from the baseline; it is migrated to match
(see §6 scope).

**Configuration contract:**
- Inject the Boot-autoconfigured `WebClient.Builder`; build a per-client instance with a
  fixed `baseUrl`; one client bean per external dependency (independent timeouts/pools).
- Set **real transport timeouts on the connector** (Reactor Netty `HttpClient`): a
  connect timeout and a `responseTimeout` — not just a per-call `.timeout()`. A WebClient
  with no connector timeout can hang forever; that is the failure this rule prevents.
- Bound the **connection pool** (`ConnectionProvider`: max connections + pending-acquire
  timeout) — transport-level backpressure complementing the Resilience4j bulkhead.
- TLS/mTLS configured on the connector for internal services (e.g. `signoff-svc:8443`).
- Constructor injection.

**Resilience layering + the `@TimeLimiter` nuance:**

- **Default (mandated) — blocking adapter.** The client's public method stays
  **synchronous** so the MVC service/transaction/orchestration layer is unchanged:
  internally `…retrieve().bodyToMono(T).block(readTimeout)`. Resilience4j
  `@CircuitBreaker` + `@Bulkhead` annotate that blocking method. The real timeout is
  explicit and two-layered: connector `responseTimeout` **and** the `.block(Duration)`
  ceiling. `@TimeLimiter` stays **omitted** — still inert on a method returning `T` —
  consistent with baseline rule 4.5. Near drop-in swap of the transport under the
  existing resilience story.
- **Advanced (optional, documented) — reactive-native.** The client method returns
  `Mono<T>` and Resilience4j operators compose reactively (`@CircuitBreaker` +
  `@Bulkhead` + **`@TimeLimiter`**, with `resilience4j-reactor`). **Here `@TimeLimiter`
  becomes effective** because the return is a reactive type; the call timeout can live in
  the annotation instead of `.block(Duration)`. Use only when a service is genuinely
  going reactive.

Baseline rule 4.5 ("no synchronous `@TimeLimiter`") is **preserved, not contradicted**:
the skill spells out that `@TimeLimiter` is inert in the default blocking shape and is
wired up only in the reactive shape where it actually fires.

## 5. Tracing & verification approach

The skill's value rests on snippets being **real code from a green build**, not
plausible-looking paraphrase.

- **Trace (sub-agents read, I confirm).** For each reference-file cluster, dispatch a
  read-only sub-agent to pull the exact source from this repo and return a minimal,
  self-contained snippet + adaptation notes (package rename, bean names, property keys).
  Sub-agents **trace**; each returned snippet is **verified against the actual file**
  before inlining — agents do not paraphrase code into the skill. Each snippet carries a
  provenance line: `traced from <path> @ <commit>`.
- **Verify — a provenance tier per snippet, plus a research cross-check where relevant.**
  The tier is about *where the code came from*; the research cross-check is an *additional*
  layer applied to the prose recommendations around newly-expanded material — the two are
  orthogonal, not competing (a snippet can be Tier 1 **and** research-backed).
  - **Tier 1 · extracted-from-green:** the snippet diffs clean against a source file in a
    repo where `./mvnw clean package` + `./mvnw test` are green — the build proves
    compilation, the tests prove behavior. This is the target for **all 9** files;
    initially 8 qualify, and WebClient joins after the migration (§6).
  - **Tier 2 · research-backed cross-check (additive):** for the newly-expanded guidance
    (logging, server-resources, WebClient) the surrounding recommendations are checked
    against current authoritative sources (Spring Framework/Boot reference, Reactor Netty,
    Resilience4j, Micrometer) via WebSearch/WebFetch, and cited — so nothing rests on
    stale memory, even where the snippet itself is Tier 1.
  - **The WebClient gap (Tier 3 today):** the WebClient snippet has no green source yet.
    **Resolution: migrate `SignOffClient` for real** (§6) so the snippet becomes Tier 1
    like the rest, and the baseline stays 100% reference-backed.
- **Anti-drift footer.** Each reference file ends with a *Provenance & verification*
  block: source paths, commit SHA, tier. `SKILL.md` restates the baseline's "re-sync when
  cited code changes" contract so skill and reference repo cannot silently drift.

## 6. Scope

**In scope:**
1. Author `skills/spring-boot-service/` — `SKILL.md` (router, two-mode workflow, rule
   index) + the 9 reference files with traced, verified, self-contained snippets.
2. **Migrate the reference repo's `SignOffClient` from `RestTemplate` → WebClient**
   (connector timeouts + bounded pool + TLS; synchronous `.block(readTimeout)`; retain
   `@CircuitBreaker`/`@Bulkhead` under the `signOff` instance name; drop the
   `RestTemplate` bean; re-point `app.signoff.read-timeout` at the connector + block
   ceiling). Build + test green.
3. Update baseline docs + `CLAUDE.md`: rule 4.5 cites WebClient; add the "throw, don't
   handle" rule; note the WebClient resilience/`@TimeLimiter` nuance.

**Out of scope (YAGNI):**
- No shared Maven starter / published artifact — the skill is the carrier, by design.
- No conversion of the whole app to reactive WebFlux — MVC stays; WebClient is used in
  the blocking adapter shape by default.
- No new domains, endpoints, or schema changes.
- Skill packaging as a distributable plugin/marketplace entry — future work if desired.

## 7. Success criteria

- `spring-boot-service` skill triggers on Spring Boot build/migration intent and routes
  correctly to Mode A or B.
- All 9 reference files are self-contained: a fresh Spring Boot repo (no `epmm-pm-certify`
  present) can apply any rule from the inlined code + adaptation notes alone.
- Every snippet is labeled with its provenance; all are Tier 1 (extracted-from-green),
  none unverified, with the newly-expanded areas additionally research-backed. WebClient
  reaches Tier 1 after the migration.
- `./mvnw clean package` + `./mvnw test` remain green after the `SignOffClient` migration.
- Baseline docs + `CLAUDE.md` are consistent with the new WebClient and
  throw-don't-handle rules (no dangling `RestTemplate` references in rule 4.5).

## 8. Open items / notes

- `charset-codec.md` is explicitly conditional — the skill's router only surfaces it when
  the project has Oracle US7ASCII columns storing MS950/Big5 bytes.
- WebClient snippet documents both the blocking-adapter default and the reactive-native
  optional, so a future reactive service has a sanctioned path without re-litigating
  rule 4.5.
