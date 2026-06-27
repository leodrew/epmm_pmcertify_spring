package com.tsmc.pmc.config;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MeterTagFilterConfig {

    @Bean
    public MeterFilter normalizeUriTag() {
        return MeterFilter.replaceTagValues("uri", uri -> {
            if (uri == null) return "UNKNOWN";
            if (uri.startsWith("/actuator/")) return "/actuator/**";
            if (uri.startsWith("/rs/EpmmPmCertify/swagger-ui")) return "/swagger/**";
            if (uri.startsWith("/rs/EpmmPmCertify/v3/api-docs")) return "/api-docs/**";
            // Already-normalized Spring path templates (e.g. "/api/.../{id}") pass through.
            return uri;
        });
    }
}