package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.ExamConfigBatchRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.service.ExamConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Exam Configurations",
     description = "Configured forms per (GMP, function) group, plus the available-forms catalog")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/exam-configs")
public class ExamConfigController {

    private final ExamConfigService service;

    public ExamConfigController(ExamConfigService service) {
        this.service = service;
    }

    @Operation(
            summary = "List exam configurations (catalog mode or group mode)",
            description = """
                    ### Two mutually exclusive modes
                    
                    **Catalog mode** — provide `sectId`. Returns the full universe of
                    (GMP, FUNCTION, FORM_NO) combinations derivable from equipment in
                    that section, each row tagged `configured = true` (already in
                    `EPMM_PM_CERTIFY_EXAM_CFG`) or `false` (catalog-only). Returns a
                    flat list — no pagination.
                    
                    **Group mode** — provide `gmpTypeName` + `prdctyFunction`. Returns
                    paginated, configured-only rows for that group.
                    
                    Exactly one mode must be specified. Specifying both or neither
                    returns HTTP 400 with `err = "ExamConfigController.list.failed.: ..."`.
                    """
    )
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "Success — flat list (catalog) or paged response (group)",
                    content = @Content(
                            mediaType = "application/json",
                            examples = {
                                    @ExampleObject(
                                            name = "Catalog mode",
                                            summary = "When sectId is provided",
                                            value = """
                                                    {
                                                      "success": true,
                                                      "result": [
                                                        { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                          "formNo": "FORM-A1", "configured": true  },
                                                        { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                          "formNo": "FORM-A2", "configured": false }
                                                      ],
                                                      "err": ""
                                                    }"""
                                    ),
                                    @ExampleObject(
                                            name = "Group mode",
                                            summary = "When gmpTypeName + prdctyFunction are provided",
                                            value = """
                                                    {
                                                      "success": true,
                                                      "result": {
                                                        "content": [
                                                          { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                            "formNo": "FORM-A1", "isExamForm": true,
                                                            "status": "ACTIVE", "updateUser": "alice" }
                                                        ],
                                                        "page": 0, "size": 20, "totalElements": 1, "last": true
                                                      },
                                                      "err": ""
                                                    }"""
                                    )
                            }
                    )
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @GetMapping
    public ApiResponse<?> list(
            @Parameter(description = "Section ID. When provided, switches to **catalog mode**.",
                       example = "00241301")
            @RequestParam(required = false) String sectId,

            @Parameter(description = "GMP type name. Used together with `prdctyFunction` for **group mode**.",
                       example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Productivity function name. Used together with `gmpTypeName` for **group mode**.",
                       example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction,

            @ParameterObject
            @PageableDefault(size = 20) Pageable pageable) {

        boolean catalogMode = sectId != null && !sectId.isBlank();
        boolean groupMode = gmpTypeName != null && !gmpTypeName.isBlank()
                && prdctyFunction != null && !prdctyFunction.isBlank();

        if (catalogMode == groupMode) {
            throw new IllegalArgumentException(
                    "ExamConfigController.list.failed.: provide exactly one of "
                            + "(sectId) or (gmpTypeName + prdctyFunction)");
        }

        if (catalogMode) {
            List<AvailableExamForm> catalog = service.findCatalogBySect(sectId);
            return ApiResponse.ok(catalog);
        }
        return ApiResponse.ok(service.findInGroup(gmpTypeName, prdctyFunction, pageable));
    }

    @Operation(summary = "Create one exam configuration")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Created — returns the new row"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @PostMapping
    public ApiResponse<ExamConfigDto> create(@Valid @RequestBody ExamConfigCreateRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Apply a batch of upserts (creates or updates) atomically")
    @PostMapping("/batch")
    public ApiResponse<List<ExamConfigDto>> batchUpsert(@Valid @RequestBody ExamConfigBatchRequest req) {
        return ApiResponse.ok(service.batchUpsert(req));
    }

    @Operation(summary = "Soft-delete a batch of configs by composite key")
    @PostMapping("/batch-soft-delete")
    public ApiResponse<Integer> batchSoftDelete(@Valid @RequestBody ExamConfigBatchRequest req) {
        return ApiResponse.ok(service.batchSoftDelete(req));
    }

    @Operation(summary = "Get a single config by composite key")
    @GetMapping("/{gmp}/{func}/{formNo}")
    public ApiResponse<ExamConfigDto> get(
            @Parameter(example = "GMP01") @PathVariable @NotBlank String gmp,
            @Parameter(example = "F-LITHO-01") @PathVariable @NotBlank String func,
            @Parameter(example = "FORM-A1") @PathVariable @NotBlank String formNo) {
        return ApiResponse.ok(service.get(gmp, func, formNo));
    }
}