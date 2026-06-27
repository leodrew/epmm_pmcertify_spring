package com.tsmc.pmc.dto.exam;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

@Schema(description = "Submission of a new exam result")
public record ExamResultCreateRequest(
        @NotBlank String tsmcAcctName,
        @NotBlank String gmpTypeName,
        @NotBlank String prdctyFunction,
        @NotBlank String formNo,
        @NotNull @Min(0) @Max(100) Integer score,
        Instant examTime,
        @NotBlank String updateUser
) { }