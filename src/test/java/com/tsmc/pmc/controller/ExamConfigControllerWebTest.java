package com.tsmc.pmc.controller;

import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.service.ExamConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ExamConfigController.class)
class ExamConfigControllerWebTest {

    private static final String BASE = "/rs/EpmmPmCertify/api/v1/exam-configs";

    @Autowired MockMvc mvc;
    @MockitoBean ExamConfigService service;

    @Test
    void catalogMode_returnsFlatListEnvelope() throws Exception {
        when(service.findCatalogBySect("S1")).thenReturn(List.of(
                new AvailableExamForm("GMP01", "F-LITHO-01", "FORM-A1", true)));
        mvc.perform(get(BASE).param("sectId", "S1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.err").value(""))
                .andExpect(jsonPath("$.result[0].gmpTypeName").value("GMP01"))
                .andExpect(jsonPath("$.result[0].configured").value(true));
    }

    @Test
    void groupMode_returnsPagedEnvelope() throws Exception {
        var dto = new ExamConfigDto("GMP01", "F-LITHO-01", "FORM-A1", true, "ACTIVE",
                "alice", Instant.parse("2026-01-01T00:00:00Z"));
        when(service.findInGroup(eq("GMP01"), eq("F-LITHO-01"), any()))
                .thenReturn(new PageResponse<>(List.of(dto), 0, 20, 1, 1, true));
        mvc.perform(get(BASE).param("gmpTypeName", "GMP01").param("prdctyFunction", "F-LITHO-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.result.content[0].formNo").value("FORM-A1"))
                .andExpect(jsonPath("$.result.totalElements").value(1));
    }

    @Test
    void bothModes_returns400Xor() throws Exception {
        mvc.perform(get(BASE)
                        .param("sectId", "S1")
                        .param("gmpTypeName", "GMP01").param("prdctyFunction", "F-LITHO-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("ExamConfigController.list.failed.:")));
    }

    @Test
    void neitherMode_returns400Xor() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("ExamConfigController.list.failed.:")));
    }

    @Test
    void createWithBlankField_returns400BodyValidation() throws Exception {
        mvc.perform(post(BASE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"gmpTypeName":"","prdctyFunction":"F-LITHO-01",
                                 "formNo":"FORM-A1","updateUser":"alice"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }
}
