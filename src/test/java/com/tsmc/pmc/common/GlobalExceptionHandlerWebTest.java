package com.tsmc.pmc.common;

import com.tsmc.pmc.controller.CertifiedUserController;
import com.tsmc.pmc.controller.ExamResultController;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.service.CertifiedUserService;
import com.tsmc.pmc.service.ExamResultService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({ExamResultController.class, CertifiedUserController.class})
class GlobalExceptionHandlerWebTest {

    @Autowired MockMvc mvc;
    @MockitoBean ExamResultService examResultService;
    @MockitoBean CertifiedUserService certifiedUserService;

    @Test
    void businessException_maps_to_422_with_original_message() throws Exception {
        when(examResultService.get(anyLong()))
                .thenThrow(new BusinessException("ExamResultService.get.failed.: not found id=9"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err").value("ExamResultService.get.failed.: not found id=9"));
    }

    @Test
    void dataAccessException_maps_to_500_without_leaking_oracle_text() throws Exception {
        when(examResultService.get(anyLong())).thenThrow(
                new org.springframework.dao.DataRetrievalFailureException(
                        "ORA-00942: table or view does not exist"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("db.failed.: internal database error (ref: ")))
                .andExpect(jsonPath("$.err", not(containsString("ORA-00942"))))
                .andExpect(jsonPath("$.err", not(containsString("DataRetrievalFailureException"))));
    }

    @Test
    void unexpectedException_maps_to_500_without_leaking_message() throws Exception {
        when(examResultService.get(anyLong()))
                .thenThrow(new IllegalStateException("secret internal detail"));
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/9"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("unhandled.failed.: internal error (ref: ")))
                .andExpect(jsonPath("$.err", not(containsString("secret"))));
    }

    @Test
    void missingRequiredParam_maps_to_400_envelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/certified-users/qualification-all"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.: missing required parameter 'sectId'")));
    }

    @Test
    void typeMismatch_maps_to_400_envelope() throws Exception {
        mvc.perform(get("/rs/EpmmPmCertify/api/v1/exam-results/not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err", startsWith("validation.failed.: parameter 'id'")));
    }

    @Test
    void malformedJsonBody_maps_to_400_envelope() throws Exception {
        mvc.perform(post("/rs/EpmmPmCertify/api/v1/exam-results")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ this is not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.err").value("validation.failed.: malformed request body"));
    }
}
