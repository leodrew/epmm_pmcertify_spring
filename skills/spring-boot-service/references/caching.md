# Caching — cache reads, evict on every write, one config source

One Caffeine cache (`catalog-by-sect`) backs a single read path
(`ExamConfigService.findCatalogBySect`). The cache-name string lives exactly
once, as a constant on the service that owns it; the cache's size/TTL/stats
spec lives exactly once, in `application.yaml`; there is no competing
`CacheConfig` bean. The invariant that makes this safe: **every** mutation on
`ExamConfigService` carries `@CacheEvict(value = CATALOG_BY_SECT, allEntries = true)`
— a coarse, whole-cache evict rather than a per-key one, because a mutation
can change what a *different* `sectId`'s catalog view would now return (a form
can move between sections), so a cache that only evicted the mutated key
could still serve stale data for keys it didn't touch.

## Cache reads, evict on every write

The cache-name constant and the `@Cacheable` read method, from
`src/main/java/com/tsmc/pmc/service/ExamConfigService.java`:

```java
    /** Single cache of this service. Cache manager/spec comes from spring.cache.* in application.yaml. */
    static final String CATALOG_BY_SECT = "catalog-by-sect";
```

```java
    /**
     * v15: catalog returns flat list with boolean `configured`.
     * v23 §13: cached for 10 min per sectId.
     * v23 §18: dedicated timer + result-size summary.
     */
    @Cacheable(value = CATALOG_BY_SECT, key = "#sectId")
    @Tracked
    public List<AvailableExamForm> findCatalogBySect(String sectId) {
        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            List<AvailableExamFormView> views = repo.findCatalogBySect(sectId);
            if (views.size() > catalogMaxRows) {
                throw new BusinessException(
                        "ExamConfigService.findCatalogBySect.failed.: result size " + views.size()
                                + " exceeds app.catalog.max-rows " + catalogMaxRows);
            }
            jdbcMetrics.recordFetch(views.size(), FETCH_SIZE);
            List<AvailableExamForm> result = views.stream()
                    .map(v -> new AvailableExamForm(
                            v.getGmpTypeName(),
                            v.getPrdctyFunction(),
                            v.getFormNo(),
                            "Y".equalsIgnoreCase(v.getConfiguredFlag())))
                    .toList();
            catalogMetrics.resultSize().record(result.size());
            return result;
        } catch (RuntimeException e) {
            outcome = "failed";
            throw e;   // infrastructure failures must surface as 500, not 422 (spec D3)
        } finally {
            sample.stop(catalogMetrics.queryTimer(outcome));
        }
    }
```

The cache key is `#sectId` — one entry per section. Note that `@Cacheable` sits
*outside* `@Tracked` in source order but Spring's caching interceptor still
wraps the whole call including the `@Tracked`/timer logic: a cache hit never
re-runs the method body, so a cache hit also never re-records
`app.catalog.query.duration` or `catalogMetrics.resultSize()` — those metrics
only observe actual repository round-trips, not served-from-cache calls.

**Rule:** every mutation path on `ExamConfigService` carries
`@CacheEvict(value = CATALOG_BY_SECT, allEntries = true)`. All three mutation
methods, verbatim:

```java
    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public ExamConfigDto create(ExamConfigCreateRequest req) {
```

```java
    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public List<ExamConfigDto> batchUpsert(ExamConfigBatchRequest req) {
```

```java
    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public int batchSoftDelete(ExamConfigBatchRequest req) {
```

`allEntries = true` clears every `sectId` key in one shot rather than
computing which key(s) a given write could affect — deliberately coarse,
because working out the precise blast radius of a single upsert/delete across
sections is not worth the risk of missing one. If you add a fourth mutation
method to this service (or to any service backed by this cache), it must
carry the same annotation — there is no test or compiler check forcing this
other than the regression test below, so a new write path that forgets the
`@CacheEvict` is a silent staleness bug, not a build failure.

## One config source

The cache's shape — Caffeine as the provider, the one cache name that exists,
and its size/TTL/stats spec — is configured in exactly one place,
`src/main/resources/application.yaml`:

```yaml
  cache:                                       # v23 §13 — Caffeine
    type: caffeine
    cache-names:
      - catalog-by-sect
    caffeine:
      spec: maximumSize=500,expireAfterWrite=10m,recordStats
```

**Rule:** the cache spec lives in this YAML block only — there is no
`CacheConfig` `@Configuration` class in this codebase building a
`CaffeineCacheManager` bean by hand. `spring.cache.type: caffeine` plus
`cache-names` is enough for Spring Boot's autoconfiguration to create the
manager and register the named cache; `caffeine.spec` (a single Caffeine spec
string: `maximumSize=500,expireAfterWrite=10m,recordStats`) sets its bound
size, its write-based TTL, and turns on hit/miss statistics. If you need a
second cache, add its name to `cache-names` and give it a matching entry
in a `spec-per-cache-name` (or a per-cache `@Cacheable(cacheNames = ...)` with
a shared spec) rather than introducing a competing Java config bean — one
source of cache configuration is the point.

The cache-name constant (`CATALOG_BY_SECT = "catalog-by-sect"`) is declared on
the service that owns the cache, not duplicated as a string literal at each
`@Cacheable`/`@CacheEvict` use site or re-declared in a separate config class
— `ExamConfigService` is both the only reader and the only writer of this
cache, so the constant has exactly one home next to the code that uses it.

## Pin the behavior

`src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java`, verbatim
— it runs against the real `CacheManager` (`@SpringBootTest`, not a mock of
the cache), so it proves the Caffeine wiring above actually behaves as
documented, not just that the annotations are present:

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.repository.ExamConfigRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins the caching invariant through the real CacheManager:
 * reads are cached per sectId; EVERY mutation evicts all entries.
 */
@SpringBootTest
@ActiveProfiles("test")
class ExamConfigServiceCacheTest {

    @Autowired ExamConfigService service;
    @MockitoBean ExamConfigRepository repo;

    private static AvailableExamFormView view() {
        return new AvailableExamFormView() {
            @Override public String getGmpTypeName() { return "GMP01"; }
            @Override public String getPrdctyFunction() { return "F-LITHO-01"; }
            @Override public String getFormNo() { return "FORM-A1"; }
            @Override public String getConfiguredFlag() { return "Y"; }
        };
    }

    @Test
    void catalogIsCachedPerSect_andEvictedByCreate() {
        when(repo.findCatalogBySect(anyString())).thenReturn(List.of(view()));

        service.findCatalogBySect("S1");
        service.findCatalogBySect("S1");
        verify(repo, times(1)).findCatalogBySect("S1");   // second call served from cache

        // mutation evicts allEntries
        when(repo.findByCompositeKey(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0, ExamConfigEntity.class));
        service.create(new ExamConfigCreateRequest("GMP01", "F-LITHO-01", "FORM-A9", "alice"));

        service.findCatalogBySect("S1");
        verify(repo, times(2)).findCatalogBySect("S1");   // cache was evicted
    }
}
```

The test proves both halves of the invariant in one method: two back-to-back
calls with the same `sectId` hit the repository only once (the cache serves
the second), and a subsequent `create(...)` — despite being for a *different*
`(gmp, function, formNo)` than the cached `sectId`'s query would even
enumerate — forces the next `findCatalogBySect("S1")` to hit the repository
again. That second repository hit only happens if `allEntries = true` cleared
every key, not just a key related to what `create` touched — which is exactly
the coarse, whole-cache-evict behavior the rule above calls for. If you add a
cache to a new service, write (or extend) a test in this same shape: assert a
repeated read is served once from the repository, then assert a write forces
a fresh repository hit on the next read.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/service/ExamConfigService.java` (the
    `CATALOG_BY_SECT` constant, the `@Cacheable` read method, and the
    `@CacheEvict(allEntries = true)` on `create`/`batchUpsert`/`batchSoftDelete`)
  - `src/main/resources/application.yaml` (the `spring.cache` block, lines
    82-87 at this commit)
  - `src/test/java/com/tsmc/pmc/service/ExamConfigServiceCacheTest.java`
- Commit: `342099cfe5ce79681413ce5f8ef5ec1cab2aeab3`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit;
  `./mvnw test -Dtest=ExamConfigServiceCacheTest` re-verified green when this doc was written)
- Adapt: rename package `com.tsmc.pmc.*` → your base package; `catalog-by-sect`
  is this service's own cache name and `#sectId` its own key expression — pick
  a name/key that fit your read path, but keep the same shape: one constant,
  one `@Cacheable` reader, `@CacheEvict(allEntries = true)` on every writer
  that could invalidate it, and the size/TTL spec in YAML only.
