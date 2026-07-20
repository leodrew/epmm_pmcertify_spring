# Goal — Build a new EPMM Spring Boot service on the baseline

> North-star for a Ralph-style autonomous loop. The loop reads THIS file for the
> non-negotiable guardrails and `prd.json` for the next unit of work. One user
> story per iteration; stop when every story passes.

## Overview

Stand up (or migrate) a Spring Boot 3 / Java 17 REST service over Oracle onto the
**EPMM baseline**: a `{success, result, err}` response envelope, one central
exception advice, traceId-correlated logging, bounded-cardinality Micrometer
metrics, a correctly paired Hikari/JPA datasource, WebClient + Resilience4j for
external calls, Caffeine caching, and a no-Docker H2 test net — deployed as one
replica among several in a Kubernetes pod behind Istio.

The ordered backlog lives in `prd.json`. The copy-ready implementation detail for
every story lives in the **`spring-boot-service` skill** reference files
(`references/*.md`); each story names the file to follow.

## Source of truth

- **`spring-boot-service` skill** — copy-ready patterns + verbatim, green-tested
  code. Every story cites the reference file that defines its acceptance detail.
- **`docs/baseline/spring-boot-baseline.md`** — the normative MUST/SHOULD rule
  list (the skill is its implementation companion).

> Prerequisite: the `spring-boot-service` skill must be available to the agent in
> the target repo (installed as a Claude Code skill, or its `references/` copied
> in) — the stories reference `references/<file>.md` by name.

## Story map

Fifteen ordered stories in `prd.json`, one concern each, covering all nine skill
reference files. `id` == `priority`, so the loop works them top to bottom.

| Story | Concern | Skill reference |
|---|---|---|
| US-001 | Scaffold, dependencies & wiring | `server-resources.md` |
| US-002 | No-Docker H2 test net + context load | `testing.md` |
| US-003 | `{success,result,err}` envelope | `web-contract.md` |
| US-004 | One advice; 400/422/500; sanitized 500s; throw-don't-handle | `web-contract.md` |
| US-005 | traceId filter + logging discipline | `logging.md` |
| US-006 | Service-timing aspect + bounded-cardinality law | `monitoring.md` |
| US-007 | Actuator surface + SLO histogram buckets | `monitoring.md` |
| US-008 | Container memory, graceful shutdown, Tomcat threads, probes/prefix | `server-resources.md` |
| US-009 | Datasource: autocommit pairing, pool, JPA boundary | `database.md` |
| US-010 | Domain read slice (records both ways, edge validation, read-only tx) | `web-contract.md` + `database.md` |
| US-011 | External call: WebClient + Resilience4j | `external-calls.md` |
| US-012 | Write path: REQUIRES_NEW writer, no tx across a network call | `database.md` |
| US-013 | Caffeine caching + evict-on-write | `caching.md` |
| US-014 | *(optional)* MS950/US7ASCII charset codec | `charset-codec.md` |
| US-015 | Release readiness + native-query test-gap doc | `testing.md` |

## Global invariants (never violate these, in any iteration)

The skill's five non-negotiables. These are guardrails, not stories — every commit
must keep all five true:

1. **One `@RestControllerAdvice`** owns ALL error->envelope mapping. Business
   logic *throws*; it never builds an error response.
2. **Never tag a meter with an unbounded value** (ids, user input, open-ended
   domain values).
3. **`@TimeLimiter` is inert on synchronous methods** — do not use it there.
4. **Autocommit is paired**: if Hibernate `provider_disables_autocommit: true`,
   then Hikari `auto-commit: false` — always together.
5. **Every mutation of a cached read carries `@CacheEvict(allEntries = true)`.**

## Placeholders (fill in per service — keep them consistent everywhere)

| Placeholder | Meaning | Example |
|---|---|---|
| `<SERVICE_NAME>` | Human-readable service name | `EPMM PM Certify` |
| `<service-slug>` | kebab-case id (artifactId, image, branch) | `epmm-pm-certify` |
| `<base.package>` | Java base package | `com.tsmc.<domain>` |
| `<ApiPrefix>` | Controller request-mapping prefix (NO context-path) | `/rs/<Service>/api/v1` |

## Definition of done

- Every story in `prd.json` has `passes: true`.
- `./mvnw -B clean package` is green (full build with tests; no Docker, no Oracle).
- The four test shapes exist and pass: context load, `@WebMvcTest` web slice,
  `@DataJpaTest` repository slice, Mockito service unit.
- When all stories pass, reply exactly `<promise>COMPLETE</promise>` so the loop halts.

## How each iteration works

1. Read this `goal.md` (guardrails) and `prd.json` (backlog).
2. Ensure you are on `prd.json`'s `branchName` (create it from `main` if needed).
3. Pick the **highest-priority** story where `passes: false` (lowest `priority`
   number first).
4. Implement **only that one** story, copying from the skill reference file it names.
5. Run `./mvnw -B test` (or `./mvnw -B clean package` for the release story). Never
   commit broken code.
6. If green, commit all changes as `feat: <US-ID> - <title>`, then set that story's
   `passes: true` in `prd.json`.
7. Append learnings to `progress.txt` (never replace it).
8. If all stories now pass, reply `<promise>COMPLETE</promise>`; otherwise end so
   the next iteration continues.

## Running the loop

These two files are driver-agnostic:

- **snarktank/ralph**: drop `goal.md` + `prd.json` into a clone and run
  `./ralph.sh --tool claude` (or `--tool amp`). Its prompt already selects the next
  `passes:false` story and honors the `<promise>COMPLETE</promise>` stop token.
- **Claude Code `/loop`**: point a loop prompt at "read goal.md + prd.json, do the
  next story per the workflow above."

## Non-goals

- No shared starter library — each service copies the reference classes into its
  own repo.
- No auto-DDL against Oracle (`ddl-auto: validate` only).
- The charset codec story (US-014) is optional — delete it unless you have a
  mislabeled US7ASCII column. Deleting it just leaves a harmless gap in the
  `priority` sequence; the loop always picks the lowest `priority` with `passes: false`.
