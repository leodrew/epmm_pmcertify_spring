package com.tsmc.pmc.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Configuration
public class Resilience4jConfig {

    private static final Logger log = LoggerFactory.getLogger(Resilience4jConfig.class);

    @Autowired
    private CircuitBreakerRegistry registry;

    @EventListener(ApplicationReadyEvent.class)
    public void logCircuitBreakerOnReady() {
        registry.getAllCircuitBreakers().forEach(cb ->
                log.info("CircuitBreaker '{}' state={} failureRate={}% slowCallRate={}%",
                        cb.getName(),
                        cb.getState(),
                        cb.getMetrics().getFailureRate(),
                        cb.getMetrics().getSlowCallRate()));
    }
}