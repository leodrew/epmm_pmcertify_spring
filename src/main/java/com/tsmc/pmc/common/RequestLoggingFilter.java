package com.tsmc.pmc.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);
    private static final String TRACE_ID = "traceId";

    @Override
    protected void doFilterInternal(HttpServletRequest req,
                                    HttpServletResponse res,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        String trace = req.getHeader("X-Request-Id");
        if (trace == null || trace.isBlank()) {
            trace = UUID.randomUUID().toString().substring(0, 8);
        }
        MDC.put(TRACE_ID, trace);
        try {
            chain.doFilter(req, res);
        } finally {
            long elapsed = System.currentTimeMillis() - start;
            String uri = req.getRequestURI();
            String qs = req.getQueryString();
            log.info("{} {}{} -> {} {}ms",
                    req.getMethod(),
                    uri,
                    qs == null ? "" : "?" + qs,
                    res.getStatus(),
                    elapsed);
            MDC.remove(TRACE_ID);
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        // skip noisy probes / scrape ??they'd dominate the log otherwise
        String uri = req.getRequestURI();
        return uri.startsWith("/actuator/")
            || uri.startsWith("/rs/EpmmPmCertify/swagger-ui")
            || uri.startsWith("/rs/EpmmPmCertify/v3/api-docs");
    }
}