package com.tsmc.pmc.client;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

@Component
public class SignOffClient {

    private static final Logger log = LoggerFactory.getLogger(SignOffClient.class);
    private static final String CB_NAME = "signOff";

    private final WebClient webClient;
    private final Timer timer;
    private final Duration blockCeiling;

    public SignOffClient(WebClient.Builder builder,
                         MeterRegistry registry,
                         @Value("${app.signoff.base-url}") String baseUrl,
                         @Value("${app.signoff.connect-timeout:3s}") Duration connectTimeout,
                         @Value("${app.signoff.read-timeout:8s}") Duration readTimeout,
                         @Value("${app.signoff.max-connections:20}") int maxConnections) {
        ConnectionProvider pool = ConnectionProvider.builder("signoff")
                .maxConnections(maxConnections)
                .pendingAcquireTimeout(Duration.ofSeconds(5))
                .build();
        HttpClient httpClient = HttpClient.create(pool)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) connectTimeout.toMillis())
                .responseTimeout(readTimeout);     // real per-request transport timeout
        this.webClient = builder
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
        // Belt-and-suspenders upper bound on the blocking wait, above responseTimeout.
        this.blockCeiling = readTimeout.plusSeconds(2);
        this.timer = Timer.builder("app.signoff.duration")
                .description("External sign-off service call duration")
                .register(registry);
    }

    @CircuitBreaker(name = CB_NAME)
    @Bulkhead(name = CB_NAME)
    // No @TimeLimiter: it only acts on reactive/CompletionStage returns. This adapter
    // deliberately blocks to stay synchronous for the MVC/transaction layer, so the
    // effective timeout is the Reactor Netty responseTimeout above plus the .block()
    // ceiling below. A reactive variant returning Mono<T> could use @TimeLimiter.
    public SignOffResponse requestSignOff(SignOffRequest req) {
        Timer.Sample sample = Timer.start();
        try {
            log.debug("SignOff request id={} acct={}", req.examResultId(), req.tsmcAcctName());
            SignOffResponse resp = webClient.post()
                    .uri("/sign-off")
                    .bodyValue(req)
                    .retrieve()
                    .bodyToMono(SignOffResponse.class)
                    .block(blockCeiling);
            return resp == null
                    ? new SignOffResponse(false, "null response from sign-off service")
                    : resp;
        } finally {
            sample.stop(timer);
        }
    }
}
