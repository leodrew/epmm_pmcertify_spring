# External calls — WebClient + Resilience4j, and the `@TimeLimiter` nuance

External HTTP calls go through `WebClient` on a bounded Reactor Netty connector,
wrapped in a `@CircuitBreaker` + `@Bulkhead` pair sharing one instance name, and
the call is deliberately synchronous (`.block(ceiling)`) so it can participate in
the surrounding MVC/transaction layer — which is exactly why `@TimeLimiter` is
left off: it only fires on a reactive or `CompletionStage` return type, and this
adapter returns a plain value.

## Use WebClient, not RestTemplate

**Rule:** new external HTTP calls use `WebClient`, not `RestTemplate`. *(Tier 2
— research-backed)* `RestTemplate` has been in maintenance mode since Spring
Framework 6.1, with only bug-fix/security patches going forward, so new code
should not start on it.

## The blocking adapter (default)

`SignOffClient` is the one external call this service makes (the sign-off
service after a passing exam result). It builds its own `WebClient` over a
`ReactorClientHttpConnector`/`HttpClient` with a bounded `ConnectionProvider`,
sets both a connect timeout and a response timeout on the connector, then
blocks up to a ceiling duration above that response timeout — verbatim:

```java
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
```

What to notice, in order:

- **The connector-level `responseTimeout(readTimeout)` plus the `.block(blockCeiling)`
  call is the real, effective timeout for this call** — not `@TimeLimiter` (see
  below), and not any resilience4j config. `blockCeiling` is deliberately set
  *above* `readTimeout` (`readTimeout.plusSeconds(2)`) — a belt-and-suspenders
  bound so the blocking `.block(...)` call itself can never hang past the
  connector's own timeout plus a small margin, rather than racing it.
- **`@CircuitBreaker(name = CB_NAME)` and `@Bulkhead(name = CB_NAME)` share one
  instance name** (`"signOff"`, the same string used to configure both in
  `application.yaml` below) — one logical external dependency, one resilience
  identity, even though two separate Resilience4j aspects wrap the method.
- **The `ConnectionProvider` is bounded** (`maxConnections`, plus a
  `pendingAcquireTimeout` so a caller waiting for a pooled connection fails
  fast instead of queuing forever) — an unbounded connection pool to a
  degraded downstream is its own outage mode, so the pool itself is capped
  independently of the circuit breaker/bulkhead.
- **There is no `@TimeLimiter`.** The method returns a plain `SignOffResponse`,
  not `Mono<...>`/`CompletionStage<...>`, so Resilience4j's `@TimeLimiter`
  aspect has nothing reactive to attach a timeout to — it would be silently
  inert here. The code comment directly above `requestSignOff` documents this
  explicitly, including where a real `@TimeLimiter` would go if the method
  became reactive (see the optional section below).

## Resilience config

The `resilience4j` circuit breaker + bulkhead instances (both named `signOff`,
matching `CB_NAME` above) and the `app.signoff` connection/timeout settings the
constructor reads via `@Value`, verbatim from `application.yaml`:

```yaml
# Resilience4j — sign-off circuit breaker
resilience4j:
  circuitbreaker:
    instances:
      signOff:
        register-health-indicator: true
        sliding-window-size: 50
        sliding-window-type: COUNT_BASED
        minimum-number-of-calls: 10
        failure-rate-threshold: 50
        slow-call-rate-threshold: 50
        slow-call-duration-threshold: 5s
        wait-duration-in-open-state: 30s
        permitted-number-of-calls-in-half-open-state: 5
        automatic-transition-from-open-to-half-open-enabled: true
  bulkhead:
    instances:
      signOff:
        max-concurrent-calls: 20
        max-wait-duration: 1s

# External services
app:
  exam:
    passing-score: 80                          # single source; also bound into the qualification SQL
  catalog:
    max-rows: 5000                             # fail-fast cap for the unpaginated ?sectId= list
  signoff:
    base-url: ${SIGNOFF_URL:https://signoff-svc:8443/api/v1}
    connect-timeout: 3s
    read-timeout: 8s
    max-connections: 20                        # bounded Reactor Netty connection pool
  # CORS is enforced at the Istio VirtualService (k8s/virtualservice.yaml) — not in the app.
```

(`app.exam.passing-score` and `app.catalog.max-rows` are shown because they sit
under the same `app:` root as `app.signoff` in the file — they belong to other
domains, not to this external call.) `app.signoff.connect-timeout`,
`read-timeout`, and `max-connections` are exactly the three `@Value`-injected
constructor parameters feeding `ConnectionProvider`/`HttpClient` above;
`base-url` is the fourth. `resilience4j.circuitbreaker.instances.signOff` and
`resilience4j.bulkhead.instances.signOff` are the two instances the
`@CircuitBreaker`/`@Bulkhead` annotations resolve by name (`CB_NAME =
"signOff"`) — there is no `resilience4j.timelimiter` block in this file, because
no `@TimeLimiter` annotation exists on the (blocking) method to configure.

## Optional: reactive-native (when `@TimeLimiter` becomes real)

The default adapter blocks, so `@TimeLimiter` stays off (it is inert on a method that
returns a plain value). If a service is genuinely reactive, return `Mono<T>` and add
`resilience4j-reactor` — now `@TimeLimiter` **fires**, because the return is a reactive
type, and the call timeout can live in the annotation instead of `.block(...)`:

```java
// pom.xml (only for the reactive variant)
// <dependency>
//   <groupId>io.github.resilience4j</groupId>
//   <artifactId>resilience4j-reactor</artifactId>
//   <version>${resilience4j.version}</version>
// </dependency>

@CircuitBreaker(name = "signOff")
@Bulkhead(name = "signOff")
@TimeLimiter(name = "signOff")   // effective: return type is reactive
public Mono<SignOffResponse> requestSignOff(SignOffRequest req) {
    return webClient.post().uri("/sign-off")
            .bodyValue(req)
            .retrieve()
            .bodyToMono(SignOffResponse.class)
            .defaultIfEmpty(new SignOffResponse(false, "null response from sign-off service"));
}
```

```yaml
resilience4j:
  timelimiter:
    instances:
      signOff:
        timeout-duration: 8s
        cancel-running-future: true
```

Use this only when the caller consumes the `Mono` reactively. In a classic MVC service,
prefer the blocking adapter above and keep `@TimeLimiter` off.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/client/SignOffClient.java` — Tier 1
  - `src/main/resources/application.yaml` (the `resilience4j:` block and the
    `app:` block covering `app.signoff`, lines 154-186 at this commit) — Tier 1
  - `src/test/java/com/tsmc/pmc/client/SignOffClientTest.java` (drives the
    adapter's mapping/timeout behavior against a JDK-builtin `HttpServer`)
- Commit: `b1f4d6d7660294e29c0e4c81fc5c6e4efa2ec670`
- Tier: 1 for `SignOffClient.java` and both YAML blocks (extracted-from-green —
  `./mvnw clean package` + `./mvnw test -Dtest=SignOffClientTest` green at that
  commit). Tier 2 (research-backed, not extracted from this repo) for two
  pieces:
  - The "RestTemplate is in maintenance mode since Spring Framework 6.1" claim —
    see the Spring Framework reference docs' `RestTemplate` javadoc/deprecation
    note (https://docs.spring.io/spring-framework/reference/integration/rest-clients.html)
    and the WebClient docs (https://docs.spring.io/spring-framework/reference/web/webflux-webclient.html).
  - The entire "Optional: reactive-native" section (the `resilience4j-reactor`
    dependency, `@TimeLimiter` becoming effective on a `Mono` return, and the
    `resilience4j.timelimiter` YAML shape) — see the Resilience4j reference docs'
    TimeLimiter and reactor-module pages (https://resilience4j.readme.io/docs/timeout
    and https://resilience4j.readme.io/docs/getting-started-3#reactor).
- Adapt: rename package `com.tsmc.pmc.*` → your base package; `signOff` /
  `CB_NAME` and `app.signoff.*` are this service's own instance name and config
  keys — pick names that fit your external dependency, but keep the same
  triad (bounded connection pool + connector-level response timeout + a
  `.block(ceiling)` above it) if you stay synchronous, and only add
  `@TimeLimiter` if you switch the method's return type to something reactive.
