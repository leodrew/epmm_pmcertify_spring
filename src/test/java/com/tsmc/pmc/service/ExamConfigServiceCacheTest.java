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
