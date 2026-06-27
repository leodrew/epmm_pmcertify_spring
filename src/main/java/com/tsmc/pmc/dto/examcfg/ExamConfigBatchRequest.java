package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "Batch upsert / soft-delete request")
public record ExamConfigBatchRequest(
        @NotEmpty @Valid @Schema(description = "Items to apply") List<Item> items,
        @NotBlank @Size(max = 64) String updateUser
) {
    public record Item(
            @NotBlank @Size(max = 32) String gmpTypeName,
            @NotBlank @Size(max = 64) String prdctyFunction,
            @NotBlank @Size(max = 32) String formNo
    ) { }
}