# Database — Hikari/Hibernate pairing, pool contract, transactions, JPA boundary

Classic layered persistence: **service → Spring Data JPA repository → Oracle**.
Four rules carry most of the weight — the Hikari/Hibernate autocommit pairing (get
it wrong and `@Transactional` silently stops rolling back), a fixed right-sized
pool, transaction propagation that survives the Spring proxy, and keeping JPA
entities behind the service boundary.

## The autocommit pairing

**Rule:** if Hibernate is told `provider_disables_autocommit: true`, the pool MUST
set `auto-commit: false`. The two settings travel together, always. They are in two
different YAML blocks, so it is easy to change one and forget the other — that
silently breaks `@Transactional` rollback (Hibernate assumes the connection is not
auto-committing and never issues its own `commit`/`rollback` boundaries correctly).

```yaml
  datasource:
    hikari:                                    # v23 §9
      pool-name: epmm-hikari
      auto-commit: false                       # REQUIRED pair of hibernate.connection.provider_disables_autocommit=true
```

```yaml
  jpa:
    properties:
      hibernate:
        connection:
          handling_mode: DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION    # v23 §12
          provider_disables_autocommit: true                                  # v23 §12
```

`provider_disables_autocommit: true` tells Hibernate "the connection provider has
already turned auto-commit off, so don't waste a round-trip re-setting it per
transaction" — which is only true if Hikari actually did (`auto-commit: false`).
Paired with `handling_mode: DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION`, a
connection is borrowed from the pool only when the transaction first needs it and
returned right after it commits — not held for the whole request.

## Pool contract

```yaml
  datasource:
    hikari:                                    # v23 §9
      pool-name: epmm-hikari
      auto-commit: false                       # REQUIRED pair of hibernate.connection.provider_disables_autocommit=true
      maximum-pool-size: 20                    # fixed, right-sized: read-heavy + cached service
      minimum-idle: 20                         # = max ⇒ fixed pool (no resize latency)
      connection-timeout: 5000
      idle-timeout: 600000
      max-lifetime: 1800000
      keepalive-time: 300000                   # defends Oracle idle reaper; < max-lifetime
      validation-timeout: 3000
      leak-detection-threshold: 30000          # v23 §10 — log warning on long-held conns
      # NO connection-test-query: ojdbc11 is JDBC4 — Hikari uses the cheaper Connection.isValid()
      data-source-properties:
        oracle.jdbc.implicitStatementCacheSize: 50    # v23 §11.3
        oracle.jdbc.defaultRowPrefetch: 100           # v23 §11.2
        oracle.net.CONNECT_TIMEOUT: 5000
        oracle.net.READ_TIMEOUT: 30000
        oracle.jdbc.J2EE13Compliant: "true"
```

Three things worth copying deliberately:

- **Fixed pool** — `maximum-pool-size == minimum-idle`, so the pool never resizes
  and no request eats the latency of opening a fresh connection under load. Size it
  to the workload (this is a read-heavy, cached service, so 20 is plenty), not by a
  formula.
- **No `connection-test-query`** — `ojdbc11` is a JDBC4 driver, so Hikari uses the
  cheaper `Connection.isValid()` to test a connection. Setting a test query forces a
  round-trip SELECT on every checkout and is a common copy-paste anti-pattern.
- **Oracle-specific tuning via `data-source-properties`** — an implicit
  statement cache (reuses parsed `PreparedStatement`s) and a larger row prefetch
  (fewer round-trips per result set) are the two highest-leverage Oracle JDBC knobs;
  `keepalive-time` (< `max-lifetime`) defends against Oracle's idle-connection
  reaper, and `leak-detection-threshold` logs a warning when a connection is held
  too long (the early-warning for a missing `@Transactional` boundary or a network
  call inside a transaction).

## Transactions

**Rule:** class-level `@Transactional(readOnly = true)` as the default, with explicit
write overrides on the mutation methods; `REQUIRES_NEW` only via a **separate injected
bean** (a self-invoked `@Transactional` method bypasses the Spring proxy, and a
non-public one is ignored entirely); and never hold a DB transaction across a network
call.

Read-only default on the service class, write methods override it:

```java
@Service
@Transactional(readOnly = true)              // v23 §12 — read-only by default
public class ExamConfigService {
```

```java
    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public ExamConfigDto create(ExamConfigCreateRequest req) {
```

`readOnly = true` lets Hibernate skip dirty-checking/flush on the read paths (a real
performance win on a read-heavy service) and signals intent; each mutation method
re-declares a plain `@Transactional` to get a read-write transaction.

Placement is not one-size-fits-all. `ExamConfigService` and `CertifiedUserService` use
the class-level default above; a service that isn't uniformly read-only — like
`ExamResultService`, whose `submit` orchestrates writes — annotates each **read** method
individually instead:

```java
    @Tracked
    @Transactional(readOnly = true)
    public PageResponse<ExamResultDto> list(String acctName, String gmp, String func, Pageable pageable) {
        return PageResponse.of(repo.searchPaged(acctName, gmp, func, pageable).map(this::toDto));
    }

    @Tracked
    @Transactional(readOnly = true)
    public ExamResultDto get(Long id) {
        return repo.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new BusinessException(
                        "ExamResultService.get.failed.: not found id=" + id));
    }
```

Both forms are valid: class-level when a service is read-dominant, per-read-method when it
mixes reads with a non-transactional write orchestration (as `submit` below).

`REQUIRES_NEW` lives on a **separate bean**, never as a private method on the caller:

```java
/**
 * Persistence collaborator for exam-result writes.
 *
 * Lives as a SEPARATE bean (not private methods on ExamResultService) so that
 * REQUIRES_NEW propagation is actually applied by the Spring proxy — self-invoked
 * and non-public @Transactional methods are silently ignored.
 */
@Service
public class ExamResultWriter {

    private final ExamResultRepository repo;
    private final ExamProperties examProperties;

    public ExamResultWriter(ExamResultRepository repo, ExamProperties examProperties) {
        this.repo = repo;
        this.examProperties = examProperties;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExamResultEntity saveResult(ExamResultCreateRequest req) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(req.tsmcAcctName());
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setScore(req.score());
        e.setExamTime(req.examTime() != null ? req.examTime() : Instant.now());
        e.setSignOffStatus(req.score() >= examProperties.passingScore() ? "PENDING" : "NOT_REQUIRED");
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return repo.save(e);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSignOffStatus(Long id, String status) {
        repo.updateSignOffStatus(id, status, Instant.now());
    }
}
```

The **why** is the Spring proxy: `@Transactional` is applied by a proxy that wraps
the bean. If `ExamResultService` called a `@Transactional` method *on itself*, the
call would not go through the proxy and the annotation would be ignored — so the two
`REQUIRES_NEW` writes live on a different injected bean, reached through *its* proxy.

And the orchestration deliberately holds **no** transaction across the external call:

```java
    /**
     * Orchestration only — intentionally NOT @Transactional, so no DB transaction is
     * held across the external sign-off call. The actual writes run in their own
     * REQUIRES_NEW transactions inside ExamResultWriter (reached through the proxy).
     * A failed sign-off does not roll back the saved result; it stays PENDING for the
     * hourly ReconcileService to retry.
     */
    @Tracked
    public ExamResultDto submit(ExamResultCreateRequest req) {
        ExamResultEntity savedEntity = writer.saveResult(req);
        ExamResultDto saved = toDto(savedEntity);
        if ("PENDING".equals(saved.signOffStatus())) {
            attemptSignOff(saved);
        }
        return saved;
    }
```

`submit` is not annotated, so no connection is pinned while the sign-off network call
runs. The save committed in its own `REQUIRES_NEW` transaction; if sign-off then
fails, the row simply stays `PENDING` for a scheduled reconcile to retry — a failed
remote call never rolls back a committed local write, and a slow remote call never
holds a pooled connection hostage.

## JPA boundary

**Rule:** JPA entities never cross the service boundary; the web layer sees only
records/DTOs; `open-in-view: false`; `ddl-auto: validate`.

```yaml
  jpa:
    open-in-view: false                        # always — never let lazy-loading reach the controller
    hibernate:
      ddl-auto: validate                       # never auto-create / auto-update against TSMC Oracle
```

- `open-in-view: false` closes the persistence context at the end of the service
  call, so a lazy association can never be triggered from the controller or during
  JSON serialization (which would be an N+1 or a `LazyInitializationException`). It
  forces you to load exactly what you return.
- Services map entities to DTO records before returning (e.g. `ExamResultService`'s
  private `toDto(...)`), so an `@Entity` is never serialized to the client and the
  persistence model can change without breaking the API contract.
- `ddl-auto: validate` means Hibernate checks the mapping against the real schema at
  startup but never creates or alters a table — the database schema is owned and
  migrated outside the app, never auto-generated against the production Oracle.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/resources/application.yaml` (the `datasource.hikari` block, the
    `jpa.properties.hibernate.connection` block, and `jpa.open-in-view` /
    `jpa.hibernate.ddl-auto`)
  - `src/main/java/com/tsmc/pmc/service/ExamResultWriter.java`
  - `src/main/java/com/tsmc/pmc/service/ExamResultService.java` (the `submit`
    orchestration + read-method annotations)
  - `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` (class-level
    `@Transactional(readOnly = true)` + the `create` write override)
- Commit: `13f4ee0c68609d805c214aa764185f9e25011d14`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit)
- Adapt: rename package `com.tsmc.pmc.*` → your base package; the Oracle-specific
  `data-source-properties` and `OracleDialect` are for Oracle + `ojdbc11` — swap the
  driver/dialect and JDBC properties for your database, but keep the autocommit
  pairing, the fixed pool, and the transaction rules unchanged.
