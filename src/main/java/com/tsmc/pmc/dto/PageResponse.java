package com.tsmc.pmc.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;

@Schema(description = "Page wrapper ??same shape regardless of payload type")
public record PageResponse<T>(
        @Schema(description = "Page contents") List<T> content,
        @Schema(description = "0-based page index", example = "0") int page,
        @Schema(description = "Page size", example = "20") int size,
        @Schema(description = "Total elements across all pages") long totalElements,
        @Schema(description = "Total pages") int totalPages,
        @Schema(description = "Is this the last page", example = "true") boolean last
) {
    public static <T> PageResponse<T> of(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast()
        );
    }
}