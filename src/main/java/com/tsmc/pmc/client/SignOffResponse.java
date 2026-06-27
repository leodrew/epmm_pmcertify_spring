package com.tsmc.pmc.client;

public record SignOffResponse(
        boolean success,
        String message
) { }