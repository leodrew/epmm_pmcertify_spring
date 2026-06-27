package com.tsmc.pmc.client;

public record SignOffRequest(
        Long examResultId,
        String tsmcAcctName,
        String gmpTypeName,
        String prdctyFunction,
        String formNo
) { }