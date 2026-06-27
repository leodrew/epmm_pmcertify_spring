package com.tsmc.pmc.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)  // always emit `err` even when ""
@Schema(description = "Unified API envelope. Every endpoint returns this shape.")
public record ApiResponse<T>(
        @Schema(description = "Whether the call succeeded", example = "true")
        boolean success,

        @Schema(description = "Payload — varies by endpoint. null on error.")
        T result,

        @Schema(description = "Error message — empty when success=true", example = "")
        String err
) {

    public static <T> ApiResponse<T> ok(T result) {
        return new ApiResponse<>(true, result, "");
    }

    public static <T> ApiResponse<T> ok() {
        return new ApiResponse<>(true, null, "");
    }

    public static <T> ApiResponse<T> error(String err) {
        return new ApiResponse<>(false, null, err);
    }
}