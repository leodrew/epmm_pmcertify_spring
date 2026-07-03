package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.dto.exam.ExamResultDto;
import com.tsmc.pmc.service.ExamResultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Exam Results", description = "Per-user exam scores and certifications")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/exam-results")
public class ExamResultController {

    private final ExamResultService service;

    public ExamResultController(ExamResultService service) {
        this.service = service;
    }

    @Operation(summary = "List exam results, paginated and filterable")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Paged result"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError")
    })
    @GetMapping
    public ApiResponse<?> list(
            @Parameter(description = "Filter by employee TSMC account name", example = "ALICE")
            @RequestParam(required = false) String tsmcAcctName,

            @Parameter(description = "Filter by GMP type", example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Filter by function", example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction,

            @ParameterObject
            @PageableDefault(size = 20) Pageable pageable) {
        return ApiResponse.ok(service.list(tsmcAcctName, gmpTypeName, prdctyFunction, pageable));
    }

    @Operation(summary = "Get one exam result by id")
    @GetMapping("/{id}")
    public ApiResponse<ExamResultDto> get(@PathVariable @Positive Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Submit a new exam result and trigger sign-off if score >= passing")
    @PostMapping
    public ApiResponse<ExamResultDto> submit(@Valid @RequestBody ExamResultCreateRequest req) {
        return ApiResponse.ok(service.submit(req));
    }
}