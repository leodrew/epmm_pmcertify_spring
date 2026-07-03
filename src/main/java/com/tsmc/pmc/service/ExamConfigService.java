package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.dto.examcfg.ExamConfigBatchRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.CatalogMetrics;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamConfigRepository;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@Transactional(readOnly = true)              // v23 §12 — read-only by default
public class ExamConfigService {

    private static final int FETCH_SIZE = 100;       // v23 §11.2 — also configured in YAML

    /** Single cache of this service. Cache manager/spec comes from spring.cache.* in application.yaml. */
    static final String CATALOG_BY_SECT = "catalog-by-sect";

    private final ExamConfigRepository repo;
    private final CatalogMetrics catalogMetrics;
    private final JdbcMetrics jdbcMetrics;
    private final int catalogMaxRows;

    public ExamConfigService(ExamConfigRepository repo,
                             CatalogMetrics catalogMetrics,
                             JdbcMetrics jdbcMetrics,
                             @Value("${app.catalog.max-rows:5000}") int catalogMaxRows) {
        this.repo = repo;
        this.catalogMetrics = catalogMetrics;
        this.jdbcMetrics = jdbcMetrics;
        this.catalogMaxRows = catalogMaxRows;
    }

    // ---------- Catalog (flat list, configured-or-not) ----------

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

    // ---------- Group mode (paged, configured-only) ----------

    @Tracked
    public PageResponse<ExamConfigDto> findInGroup(String gmp, String func, Pageable pageable) {
        var page = repo.findActiveInGroup(gmp, func, pageable);
        return PageResponse.of(page.map(this::toDto));
    }

    @Tracked
    public ExamConfigDto get(String gmp, String func, String formNo) {
        ExamConfigEntity e = repo.findByCompositeKey(gmp, func, formNo)
                .orElseThrow(() -> new BusinessException(
                        "ExamConfigService.get.failed.: not found "
                                + gmp + "/" + func + "/" + formNo));
        return toDto(e);
    }

    // ---------- Mutations ----------

    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public ExamConfigDto create(ExamConfigCreateRequest req) {
        if (repo.findByCompositeKey(req.gmpTypeName(), req.prdctyFunction(), req.formNo()).isPresent()) {
            throw new BusinessException(
                    "ExamConfigService.create.failed.: duplicate composite key");
        }
        ExamConfigEntity e = new ExamConfigEntity();
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setStatus("ACTIVE");
        e.setIsExamForm(true);
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return toDto(repo.save(e));
    }

    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public List<ExamConfigDto> batchUpsert(ExamConfigBatchRequest req) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new IllegalArgumentException(
                    "ExamConfigService.batchUpsert.failed.: items must not be empty");
        }
        List<ExamConfigEntity> saved = req.items().stream().map(item -> {
            ExamConfigEntity e = repo.findByCompositeKey(
                    item.gmpTypeName(), item.prdctyFunction(), item.formNo())
                    .orElseGet(() -> {
                        ExamConfigEntity n = new ExamConfigEntity();
                        n.setGmpTypeName(item.gmpTypeName());
                        n.setPrdctyFunction(item.prdctyFunction());
                        n.setFormNo(item.formNo());
                        return n;
                    });
            e.setStatus("ACTIVE");
            e.setIsExamForm(true);
            e.setUpdateUser(req.updateUser());
            e.setUpdateTime(Instant.now());
            return e;
        }).toList();
        return repo.saveAll(saved).stream().map(this::toDto).toList();
    }

    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
    public int batchSoftDelete(ExamConfigBatchRequest req) {
        if (req.items() == null || req.items().isEmpty()) return 0;
        int affected = 0;
        Instant now = Instant.now();
        for (var item : req.items()) {
            affected += repo.softDelete(item.gmpTypeName(), item.prdctyFunction(),
                    item.formNo(), req.updateUser(), now);
        }
        return affected;
    }

    // ---------- Mapping ----------

    private ExamConfigDto toDto(ExamConfigEntity e) {
        return new ExamConfigDto(
                e.getGmpTypeName(),
                e.getPrdctyFunction(),
                e.getFormNo(),
                e.getIsExamForm(),
                e.getStatus(),
                e.getUpdateUser(),
                e.getUpdateTime());
    }
}