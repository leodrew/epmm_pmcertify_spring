package com.tsmc.pmc.dto.user;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "One (gmp,function) group with the users in it and their certification status")
public record GroupCertification(
        @Schema(example = "GMP01") String gmpTypeName,
        @Schema(example = "F-LITHO-01") String prdctyFunction,
        @Schema(description = "Users in this group, with isCertified per user") List<CertifiedUserRow> userList
) { }