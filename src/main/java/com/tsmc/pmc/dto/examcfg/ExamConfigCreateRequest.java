package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Request body for creating one config")
public record ExamConfigCreateRequest(
        @NotBlank @Size(max = 32) @Schema(example = "GMP01") String gmpTypeName,
        @NotBlank @Size(max = 64) @Schema(example = "F-LITHO-01") String prdctyFunction,
        @NotBlank @Size(max = 32) @Schema(example = "FORM-A1") String formNo,
        @NotBlank @Size(max = 64) @Schema(example = "alice") String updateUser
) { }