# Code Review — branch `fix/qualification-all-cert-all-forms`

- **Date:** 2026-07-07
- **Scope:** `git diff main...HEAD` (merge-base `0780ea9`) — 47 files, ~4,784 insertions; the
  reviewable surface is the Java, `application.yaml`, `pom.xml`, `*.sql`, and tests (~2,400 diff lines).
  Docs/plans/specs excluded from correctness analysis.
- **Effort:** xhigh (recall-oriented — surface every real defect; false positives tolerated).
- **Method:** 10 independent finder angles (5 correctness: line-by-line, removed-behavior,
  cross-file tracer, language/framework pitfalls, wrapper/proxy correctness; plus reuse,
  simplification, efficiency, altitude, and CLAUDE.md conventions), single-vote verification in
  recall mode, and a gap-sweep. Findings below survived verification (`CONFIRMED` or `PLAUSIBLE`).
- **Status:** for later review — nothing here is fixed yet.

## What was checked and cleared (not defects)

To keep the signal honest, these plausible-looking items were traced and **refuted**:

- Cache still works after `CacheConfig.java` was deleted — the Caffeine cache (`catalog-by-sect`,
  `maximumSize=500,expireAfterWrite=10m`) is re-declared in `application.yaml`; `CATALOG_BY_SECT`
  moved onto `ExamConfigService`; all `@Cacheable`/`@CacheEvict(allEntries=true)` references updated;
  pinned by `ExamConfigServiceCacheTest`.
- Removing `@TimeLimiter` changed nothing — it was inert on the synchronous `RestTemplate` call;
  the real timeout is the client read-timeout (`app.signoff.read-timeout=8s`).
- Removing the manual `sectId` null/blank guard is safe — `@NotBlank` fires via Spring 6.1+ built-in
  method validation (no `@Validated` needed) → `HandlerMethodValidationException` → 400; pinned by
  `ParamValidationWebTest`.
- Dropping `app.cors.allowed-origins` is safe — no Java reader remains (CORS is enforced at Istio).
- `decoder.transform(v, CertifiedUserRow.class)` is sound — `emplChnsName` carries
  `@CharsetDecode("MS950")`; null normalizes to `""` via the record's compact constructor even
  through reflective construction.
- `:passingScore` threading is complete and consistent across repository/service/query.
- Hikari `auto-commit: false` ⇄ Hibernate `provider_disables_autocommit: true` pairing intact.
- Removed-behavior angle returned **zero** un-re-established removals.

---

## Findings (15, ranked most-severe first)

### Correctness

#### 1. `IS_EXAM_FORM = 'Y'` contradicts the entity's Boolean mapping — HIGH
`src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java:107` · CONFIRMED

The branch's **new** qualification-all predicate filters `WHERE ec.IS_EXAM_FORM = 'Y'`, but
`ExamConfigEntity` maps `IS_EXAM_FORM` as a Java `Boolean` (→ Oracle `NUMBER(1)` 0/1). The query and
the entity disagree on the column's type.

> **Failure:** `GET /qualification-all?sectId=<valid>` on real Oracle. If `IS_EXAM_FORM` is
> `NUMBER(1)` (as the Boolean entity + `ddl-auto=validate` imply), comparing to the char literal
> `'Y'` raises **ORA-01722 (invalid number)** → `DataAccessException` → 500. If instead it is a
> `Y/N CHAR`, boot-time schema validation fails against the Boolean mapping. The old query had **no**
> `IS_EXAM_FORM` filter, so this is newly introduced. In the benign case where the predicate simply
> matches nothing, `required_forms` is empty → `required_gmp_functions` empty → the final CROSS JOIN
> yields zero rows and the endpoint **silently returns `[]`** for every user.

#### 2. Encoder silently skips non-`String` `@CharsetEncode` components — MEDIUM
`src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java:39` · PLAUSIBLE

`toParams` only encodes when the value `instanceof String`; a non-`String` annotated component passes
through **unencoded**, whereas the decoder throws on an unsupported type.

> **Failure:** a write record declares a `byte[]`/`CharSequence`/`Object` component annotated
> `@CharsetEncode("MS950")`. The guard is false, the raw object is bound unencoded — the strict
> anti-corruption codec is bypassed **with no signal**, writing wrong bytes into the US7ASCII column.
> `RecordCharsetDecoder.readAndMaybeDecode` throws for the mirror case, so the two halves disagree.

#### 3. `app.catalog.max-rows` cap runs *after* full materialization — MEDIUM
`src/main/java/com/tsmc/pmc/service/ExamConfigService.java:64` · CONFIRMED

The "fail-fast bound" checks `views.size()` only **after** `repo.findCatalogBySect` has materialized
the entire native result into a `List`, so it never prevents the unbounded fetch it claims to guard.

> **Failure:** a section whose catalog yields millions of rows — the driver buffers and Spring Data
> builds the full `List` in heap (**OOM risk**) before the size check throws the 422. The cap protects
> only the HTTP response size, not memory. A `rownum`/`FETCH FIRST :max+1` bound in the SQL would
> actually cap the fetch.

#### 4. Two wired queries disagree on NULL production functions — MEDIUM
`src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java:95`
(vs `src/main/java/com/tsmc/pmc/repository/ExamConfigRepository.java:93`) · CONFIRMED

Qualification-all **drops** null functions (`WHERE fo.PRDCTY_FUNCTION IS NOT NULL`) while the catalog
query **keeps** them via `NVL(fo.PRDCTY_FUNCTION,'EMPTY_PRDCTYFUNCTION')`.

> **Failure:** for equipment with `PRDCTY_FUNCTION` NULL, a `(gmp,'EMPTY_PRDCTYFUNCTION',form)` row
> appears in the `?sectId=` catalog (configured=N), yet the same `(gmp,function)` never appears in
> qualification-all — inconsistent cross-endpoint truth for the same section.

#### 5. `IllegalArgumentException` → 400 conflicts with the new "rethrow raw = 500" contract — MEDIUM-LOW
`src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java:38` · PLAUSIBLE

`handleBadArg` maps every `IllegalArgumentException` to 400 echoing the raw `ex.getMessage()`. This
diff changed the read services to **rethrow raw** `RuntimeException`s (so infra failures become 500).

> **Failure:** an `IllegalArgumentException` from infrastructure — e.g.
> `UnsupportedCharsetException`/`IllegalCharsetNameException` from `Charset.forName` on a JRE lacking
> `jdk.charsets`, or `Us7AsciiCharsetCodec.encode`'s unmappable-char throw on a future write path —
> now bubbles raw to this handler and is returned as a **client 400 with internal
> `<Class>.<method>.failed.: ...` text** in the body, instead of the sanitized 500-with-traceId the
> design intends. Server faults get mislabeled client-side and leak internal message text.

#### 6. Codec round-trip is asymmetric (lenient decode / strict encode) — LOW-MEDIUM
`src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java:30` · PLAUSIBLE

`decode(byte[])` uses lenient `new String(raw,charset)` (bad bytes → U+FFFD, no error) while
`encode()` is strict `REPORT`.

> **Failure:** an `EMPL_CHNS_NAME` column holds bytes that are not valid MS950/Big5.
> `decode` yields e.g. `"王�"` without error; a later read-modify-write calls
> `encode("王�","MS950")`, which **throws** (U+FFFD unmappable) — failing on a value that was
> read successfully moments earlier.

#### 7. `user_incomplete` cross-product scales with related-section breadth — MEDIUM-LOW
`src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java:126` · PLAUSIBLE

`all_users CROSS JOIN required_forms` (every in-scope user × every required form of **every**
`(gmp,function)`) runs before the anti-join, and `DISTINCT` hides the fan-out.

> **Failure:** ~800 users × ~400 required forms ≈ 320,000 intermediate rows to anti-join/`DISTINCT`
> on **every** qualification-all call — a heavy unindexed cross-product with no LIMIT; degrades
> sharply as breadth grows despite `MATERIALIZE`. Output is correct; scoping the cross join to the
> user's own `(gmp,function)` forms would shrink the intermediate set.

#### 8. Encoder flattens only one level (nested records mis-bound) — LOW
`src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java:42` · PLAUSIBLE

A nested record component is placed into the bind map as the record object itself (no recursion, no
name-prefixing).

> **Failure:** a write record with a nested record component (e.g. a composite key) → `toParams` binds
> a record instance to one name → named-parameter binding fails at execute time, and inner
> `@CharsetEncode` components are never encoded.

### Cleanup / efficiency / altitude / conventions

#### 9. Dead positional-override machinery in the decoder — LOW-MEDIUM
`src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java:146` · CONFIRMED

`descriptorWithOverrides`, `ParamSpec.withOverride`, the `fromOverride` flag and its branch have **no
caller** in `src/main` or `src/test`. `transform()` is only ever called with zero overrides — ~15
lines of branching plus the `Object... overrides` varargs carried for no behavior.

#### 10. Decoder reflects per-row, contradicting its own javadoc — LOW-MEDIUM
`src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java:79` · CONFIRMED

`readAndMaybeDecode` re-resolves the accessor via `getClass().getMethod(...)` + `setAccessible(true)`
on **every** invocation, though the class javadoc (lines 20-22) claims accessors are pre-resolved and
"never reflect again." For N rows × each component this is pure overhead; `RecordCharsetEncoder` caches
the `Method` once. Fix the code or the javadoc.

#### 11. Encoder duplicates the decoder's reflection-cache scaffold — LOW-MEDIUM
`src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java:27` · CONFIRMED

Both classes independently maintain a `ConcurrentMap<Class,?>` cache, a `resolve()` walking
`getRecordComponents()`, a `(name, accessor, charsetName)` `Spec`, reflective-invoke-with-wrapping, and
the codec hop. The cross-package `setAccessible` fix had to be hand-mirrored into both; extract a shared
base so future changes (non-String handling, nested records) are made once.

#### 12. Split config-binding styles for sibling `app.*` keys — LOW
`src/main/java/com/tsmc/pmc/service/ExamConfigService.java:43` · CONFIRMED

`app.catalog.max-rows` stays a loose `@Value` with a duplicated `5000` default, while this same branch
introduced typed `@ConfigurationProperties` (`ExamProperties`) for `app.exam`. Fold into a
`CatalogProperties`/`AppProperties` record for a single binding style and one default source.

#### 13. `encode()` re-resolves the charset and allocates an encoder per call — LOW
`src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java:61` · CONFIRMED

Each call re-runs `Charset.forName()` and allocates a fresh `CharsetEncoder`. The `Charset` is
immutable and could be resolved once. Low impact today (write path unwired), but baked-in per-call
waste in the shared codec.

#### 14. Unreachable `res` join / `'CERTIFIED'` branch in unwired `examResultCatalog.sql` — LOW
`examResultCatalog.sql:80` · CONFIRMED

In `CTE_RES_MAPPING`, the `res` LEFT JOIN and its `'CERTIFIED'` CASE branch are unreachable:
`WHERE NOT EXISTS(CertifiedExams)` removes exactly the rows where `res` could be non-null (same
predicate/keys). `res.PM_ORDER_SEQ` is always NULL in surviving rows, so `'CERTIFIED'` never fires and
`COALESCE(res.*, pmd.*)` always falls through to `pmd`. The join meant to detect certification cannot.
(No runtime impact — file is a not-yet-wired reference.)

#### 15. Reference-mirror SQL hardcodes the passing score — LOW
`CertifiedUserRepository_qualification_all_perf.sql:89` · CONFIRMED

The mirror hardcodes `res.SCORE >= 80` while the wired query it claims to mirror now binds
`:passingScore`, breaking the documented single-source-of-passing-score invariant (also in
`examResultCatalog.sql`). No runtime effect while the value equals the default `80`, but the mirror
silently drifts if `app.exam.passing-score` changes.
