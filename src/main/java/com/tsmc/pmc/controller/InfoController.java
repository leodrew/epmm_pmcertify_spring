package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@Tag(name = "Info", description = "Service introspection — name, version, build time")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/info")
public class InfoController {

    private final String appName;
    private final String env;

    public InfoController(@Value("${spring.application.name}") String appName,
                          @Value("${ENV:prod}") String env) {
        this.appName = appName;
        this.env = env;
    }

    @Operation(
            summary = "Service info",
            description = "Lightweight introspection endpoint. Returns the application name, "
                        + "current environment, and the server's current epoch time. "
                        + "Used by frontends to display 'connected to: <env>' badges."
    )
    @GetMapping
    public ApiResponse<Map<String, Object>> info() {
        return ApiResponse.ok(Map.of(
                "name", appName,
                "env", env,
                "now", Instant.now().toString()
        ));
    }
}