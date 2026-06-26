package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One row of the configurable-or-configured catalog for a section")
public record AvailableExamForm(
        @Schema(description = "GMP type name", example = "GMP01")
        String gmpTypeName,

        @Schema(description = "Productivity function", example = "F-LITHO-01")
        String prdctyFunction,

        @Schema(description = "Exam form number", example = "FORM-A1")
        String formNo,

        @Schema(description = "true if already configured (in EPMM_PM_CERTIFY_EXAM_CFG with status=ACTIVE), "
                            + "false if catalog-only", example = "true")
        boolean configured
) { }