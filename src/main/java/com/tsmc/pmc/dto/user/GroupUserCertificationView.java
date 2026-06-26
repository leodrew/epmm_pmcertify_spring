package com.tsmc.pmc.dto.user;

/**
 * v18 ??flat interface projection from native SQL.
 * One row per (gmp, function, user) triple before the service does groupingBy.
 *
 * v21 ??emplChnsName returns byte[] because the SQL wraps it in UTL_RAW.CAST_TO_RAW
 *       to bypass JDBC NLS conversion. The service decodes via the named MS950 charset.
 */
public interface GroupUserCertificationView {

    String getGmpTypeName();
    String getPrdctyFunction();
    String getEmplId();
    String getTsmcAcctName();

    /** Raw bytes ??must be decoded as MS950 to produce a readable Chinese name. */
    byte[] getEmplChnsName();

    Boolean getIsCertified();
}