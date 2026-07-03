package com.tsmc.pmc.client;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Component
public class SignOffClient {

    private static final Logger log = LoggerFactory.getLogger(SignOffClient.class);
    private static final String CB_NAME = "signOff";

    private final RestTemplate restTemplate;
    private final Timer timer;
    private final String baseUrl;

    public SignOffClient(RestTemplateBuilder builder,
                         MeterRegistry registry,
                         @Value("${app.signoff.base-url}") String baseUrl,
                         @Value("${app.signoff.connect-timeout:3s}") Duration connectTimeout,
                         @Value("${app.signoff.read-timeout:8s}") Duration readTimeout) {
        this.restTemplate = builder
                .connectTimeout(connectTimeout)
                .readTimeout(readTimeout)
                .build();
        this.timer = Timer.builder("app.signoff.duration")
                .description("External sign-off service call duration")
                .register(registry);
        this.baseUrl = baseUrl;
    }

    @CircuitBreaker(name = CB_NAME)
    @Bulkhead(name = CB_NAME)
    // No @TimeLimiter: it only acts on CompletionStage returns; the effective
    // timeout here is the RestTemplate read-timeout (app.signoff.read-timeout).
    public SignOffResponse requestSignOff(SignOffRequest req) {
        Timer.Sample sample = Timer.start();
        try {
            log.debug("SignOff request id={} acct={}", req.examResultId(), req.tsmcAcctName());
            var url = baseUrl + "/sign-off";
            var resp = restTemplate.postForObject(url, req, SignOffResponse.class);
            return resp == null
                    ? new SignOffResponse(false, "null response from sign-off service")
                    : resp;
        } finally {
            sample.stop(timer);
        }
    }
}