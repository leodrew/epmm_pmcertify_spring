package com.tsmc.pmc.controller;

import com.tsmc.pmc.service.CertifiedUserService;
import com.tsmc.pmc.service.ExamConfigService;
import com.tsmc.pmc.service.ExamResultService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({CertifiedUserController.class, ExamConfigController.class, ExamResultController.class})
class ParamValidationWebTest {

    @Autowired MockMvc mvc;
    @MockitoBean CertifiedUserService certifiedUserService;
    @MockitoBean ExamConfigService examConfigService;
    @MockitoBean ExamResultService examResultService;

    @Test
    void blankSectId_returns400ValidationEnvelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/certified-users/qualification-all")
                        .param("sectId", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }

    @Test
    void blankPathVariable_onExamConfigGet_returns400() throws Exception {
        // %20 = a blank (but present) path segment
        mvc.perform(get(URI.create("/rs/EpmmPmCertify/api/v1/exam-configs/%20/F-LITHO-01/FORM-A1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }

    @Test
    void nonPositiveExamResultId_returns400() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.:")));
    }
}
