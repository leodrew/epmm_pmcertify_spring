package com.tsmc.pmc.dto.user;

import com.tsmc.pmc.common.CharsetDecode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One user row inside a (gmp,function) group")
public record CertifiedUserRow(
        @Schema(description = "Employee ID", example = "T123456") String emplId,

        @Schema(description = "TSMC account name", example = "ALICE") String tsmcAcctName,

        /**
         * The Oracle column EMPL_CHNS_NAME is declared US7ASCII but actually stores
         * MS950 bytes. v21: SQL uses UTL_RAW.CAST_TO_RAW so JDBC delivers raw byte[].
         * The decode-to-MS950-String happens in CertifiedUserService before this
         * record is constructed.
         */
        @CharsetDecode("MS950")
        @Schema(description = "Chinese name (decoded from MS950 bytes)", example = "董劭威")
        String emplChnsName,

        @Schema(description = "Whether this user is certified for the (gmp,function) group",
                example = "true") Boolean isCertified
) {
    /** Contract guarantee: emplChnsName is never null in responses — NULL DB values normalize to "". */
    public CertifiedUserRow {
        emplChnsName = emplChnsName == null ? "" : emplChnsName;
    }
}