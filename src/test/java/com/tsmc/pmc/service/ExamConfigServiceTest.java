package com.tsmc.pmc.service;

import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.CatalogMetrics;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.repository.ExamConfigRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamConfigServiceTest {

    @Mock ExamConfigRepository repo;

    private ExamConfigService service(int maxRows) {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        return new ExamConfigService(repo,
                new CatalogMetrics(registry), new JdbcMetrics(registry), maxRows);
    }

    private static AvailableExamFormView view(String gmp, String func, String formNo, String flag) {
        return new AvailableExamFormView() {
            @Override public String getGmpTypeName() { return gmp; }
            @Override public String getPrdctyFunction() { return func; }
            @Override public String getFormNo() { return formNo; }
            @Override public String getConfiguredFlag() { return flag; }
        };
    }

    @Test
    void catalogWithinCap_mapsConfiguredFlagToBoolean() {
        when(repo.findCatalogBySect("S1")).thenReturn(List.of(
                view("GMP01", "F-LITHO-01", "FORM-A1", "Y"),
                view("GMP01", "F-LITHO-01", "FORM-A2", "N")));

        List<AvailableExamForm> result = service(5000).findCatalogBySect("S1");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).configured()).isTrue();
        assertThat(result.get(1).configured()).isFalse();
    }

    @Test
    void catalogExceedingCap_failsFastWith422BusinessException() {
        when(repo.findCatalogBySect("S1")).thenReturn(List.of(
                view("GMP01", "F1", "A", "Y"),
                view("GMP01", "F1", "B", "N"),
                view("GMP01", "F1", "C", "N")));

        assertThatThrownBy(() -> service(2).findCatalogBySect("S1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("exceeds app.catalog.max-rows");
    }
}
