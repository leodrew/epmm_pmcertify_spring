package com.tsmc.pmc.dto.exam;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Exam result with sign-off status")
public record ExamResultDto(
        @Schema(example = "12345") Long id,
        @Schema(example = "ALICE") String tsmcAcctName,
        @Schema(example = "GMP01") String gmpTypeName,
        @Schema(example = "F-LITHO-01") String prdctyFunction,
        @Schema(example = "FORM-A1") String formNo,
        @Schema(example = "85") Integer score,
        @Schema(description = "When the exam was taken") Instant examTime,
        @Schema(description = "PENDING / SIGNED / NOT_REQUIRED / FAILED",
                example = "SIGNED") String signOffStatus,
        @Schema(description = "Last user to modify") String updateUser,
        @Schema(description = "Last modification time") Instant updateTime
) { }