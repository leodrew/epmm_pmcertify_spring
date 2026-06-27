package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.service.CertifiedUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Certified Users",
     description = "Per-section, per-(gmp,function) certification status — hierarchical view")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/certified-users")
public class CertifiedUserController {

    private final CertifiedUserService service;

    public CertifiedUserController(CertifiedUserService service) {
        this.service = service;
    }

    @Operation(
            summary = "Hierarchical certification view by section",
            description = """
                    Driven by `:sectId` (required) plus optional `:gmpTypeName` / `:prdctyFunction`
                    filters. Returns one block per (gmp, function) pair with a nested `userList`.
                    
                    Each user row carries `emplId`, `tsmcAcctName`, `emplChnsName`, and `isCertified`.
                    Users come from `part.PART_USER` joined through the section's equipment chain —                     pulling in users from any section that shares GMP types with `:sectId`.
                    
                    The `emplChnsName` field is decoded from MS950 bytes (the underlying column is
                    declared US7ASCII in Oracle but actually holds MS950 bytes — see v21 patch).
                    """
    )
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
                    description = "Hierarchical list — one block per (gmp,function) pair"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @GetMapping("/qualification-all")
    public ApiResponse<List<GroupCertification>> qualificationAll(
            @Parameter(description = "Section ID — required.", example = "00241301", required = true)
            @RequestParam String sectId,

            @Parameter(description = "Optional filter — only this GMP type.", example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Optional filter — only this function.", example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction) {

        if (sectId == null || sectId.isBlank()) {
            throw new IllegalArgumentException(
                    "CertifiedUserController.qualificationAll.failed.: sectId is required");
        }
        return ApiResponse.ok(
                service.findGroupCertificationsForSection(sectId, gmpTypeName, prdctyFunction));
    }
}