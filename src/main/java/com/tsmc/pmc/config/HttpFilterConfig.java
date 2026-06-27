package com.tsmc.pmc.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

@Configuration
public class HttpFilterConfig {

    /**
     * v23 §15 — ETag for catalog responses.
     *
     * Scoped to /exam-configs/* only — ETag computation hashes the response body,
     * so applying it to all endpoints would waste CPU on responses that change every call.
     */
    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilterRegistration() {
        ShallowEtagHeaderFilter filter = new ShallowEtagHeaderFilter();
        FilterRegistrationBean<ShallowEtagHeaderFilter> reg = new FilterRegistrationBean<>(filter);
        reg.addUrlPatterns("/rs/EpmmPmCertify/api/v1/exam-configs/*");
        reg.setName("shallowEtagHeaderFilter");
        reg.setOrder(50);
        return reg;
    }
}