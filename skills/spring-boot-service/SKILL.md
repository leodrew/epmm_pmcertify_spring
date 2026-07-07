---
name: spring-boot-service
description: Use when building a new Spring Boot service or bringing an existing one onto the EPMM baseline. Provides copy-ready patterns for the {success,result,err} response envelope, centralized exception advice (throw, don't handle), logging/traceId, Micrometer metrics with bounded cardinality, Hikari/JPA/transactions, WebClient + Resilience4j external calls, Caffeine caching, server-resource tuning, MS950/US7ASCII charset handling, and a no-Docker H2 test safety net.
---

# Spring Boot Service (EPMM baseline)

Build or migrate a Spring Boot service onto the EPMM baseline. Every rule ships
with copy-ready code; copy it and rename the package to yours.

## Pick your mode

- **Greenfield** — new service: apply in dependency order → `server-resources.md`
  (deps + wiring) → `web-contract.md` → `logging.md` → `monitoring.md` →
  `database.md` → `external-calls.md` / `caching.md` / `charset-codec.md` as needed
  → `testing.md`.
- **Migration** — existing service: score each rule compliant/partial/missing, then
  fix in phases, each ending in a passing test. Phase order:
  1. Foundations — `server-resources.md`, `database.md` (autocommit pairing, pool)
  2. Web contract — `web-contract.md`
  3. Observability — `monitoring.md`, `logging.md`
  4. Data & integration — `caching.md`, `external-calls.md`, `charset-codec.md`
  Prove each phase with the matching test in `testing.md`.

## Rule index → reference file

| Concern | File |
|---------|------|
| Response envelope, single advice, 400/422/500, sanitized 500s, throw-don't-handle, edge validation | `references/web-contract.md` |
| MDC traceId filter, log pattern/levels, what never to log | `references/logging.md` |
| `@Tracked` timer, bounded-cardinality law, meter naming, actuator trim | `references/monitoring.md` |
| Hikari/Hibernate autocommit pairing, pool, transactions, JPA boundary | `references/database.md` |
| WebClient for external calls, circuit breaker + bulkhead + timeout | `references/external-calls.md` |
| Caffeine caching invariant, single config source | `references/caching.md` |
| JVM/container memory, graceful shutdown, probes, prefix convention, deps, injection | `references/server-resources.md` |
| MS950/US7ASCII read+write, strict encode (only if you have such columns) | `references/charset-codec.md` |
| No-Docker H2 safety net (context, web slice, @DataJpaTest, unit) | `references/testing.md` |

## Non-negotiables (the whole point)

- One `@RestControllerAdvice` owns ALL error→envelope mapping. Business logic throws;
  it never builds an error response. (`web-contract.md`)
- Never tag a meter with an unbounded value (IDs, user input, domain values). (`monitoring.md`)
- `@TimeLimiter` is inert on synchronous methods — don't use it there. (`external-calls.md`)
- If Hibernate `provider_disables_autocommit: true`, Hikari `auto-commit: false` — always paired. (`database.md`)
- Every mutation of a cached read carries `@CacheEvict(allEntries = true)`. (`caching.md`)
