package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Single exam configuration row")
public record ExamConfigDto(
        @Schema(description = "GMP type name", example = "GMP01") String gmpTypeName,
        @Schema(description = "Productivity function", example = "F-LITHO-01") String prdctyFunction,
        @Schema(description = "Form number", example = "FORM-A1") String formNo,
        @Schema(description = "Whether this form gates certification") Boolean isExamForm,
        @Schema(description = "ACTIVE / INACTIVE", example = "ACTIVE") String status,
        @Schema(description = "Last user to modify this row") String updateUser,
        @Schema(description = "Last modification time") Instant updateTime
) { }