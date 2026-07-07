package com.tsmc.pmc.client;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives the migrated WebClient adapter against a JDK-builtin HTTP server
 * (no extra test dependency). @CircuitBreaker/@Bulkhead aspects are NOT exercised
 * here (no Spring proxy on a directly-constructed instance) — this pins the
 * adapter's mapping, null-body fallback, and connector timeout.
 */
class SignOffClientTest {

    private HttpServer server;
    private SignOffClient client;
    private volatile int status = 200;
    private volatile String body = "{\"success\":true,\"message\":\"ok\"}";
    private volatile long delayMillis = 0;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sign-off", exchange -> {
            if (delayMillis > 0) {
                try { Thread.sleep(delayMillis); } catch (InterruptedException ignored) { }
            }
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (out.length == 0) {
                exchange.sendResponseHeaders(status, -1);          // no body
            } else {
                exchange.sendResponseHeaders(status, out.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new SignOffClient(WebClient.builder(), new SimpleMeterRegistry(),
                baseUrl, Duration.ofSeconds(1), Duration.ofMillis(500), 5);
    }

    @AfterEach
    void tearDown() { server.stop(0); }

    private SignOffRequest req() {
        return new SignOffRequest(1L, "acct", "gmp", "fn", "F1");
    }

    @Test
    void returnsResponseOnSuccess() {
        var resp = client.requestSignOff(req());
        assertThat(resp.success()).isTrue();
        assertThat(resp.message()).isEqualTo("ok");
    }

    @Test
    void mapsNullBodyToFailureFallback() {
        body = "";                              // empty 200 → bodyToMono completes empty → null
        var resp = client.requestSignOff(req());
        assertThat(resp.success()).isFalse();
        assertThat(resp.message()).contains("null response");
    }

    @Test
    void throwsWhenServiceIsSlowerThanResponseTimeout() {
        delayMillis = 2000;                     // > 500ms responseTimeout
        assertThatThrownBy(() -> client.requestSignOff(req()))
                .isInstanceOf(RuntimeException.class);
    }
}
