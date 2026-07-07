# Server resources — container memory, graceful shutdown, probes, prefix, deps, injection

The process is wired to run as one replica among several inside a Kubernetes pod,
not as a standalone JVM on a dedicated host: the heap is sized as a percentage of
the *container's* memory limit, shutdown drains in-flight requests inside a budget
the pod's `terminationGracePeriodSeconds` must exceed, and K8s decides whether to
route traffic to (or restart) the pod purely by hitting actuator health endpoints
that live at the *application root* — because the API's own `/rs/EpmmPmCertify/...`
prefix is baked into each `@RequestMapping`, not into a `server.servlet.context-path`.
Underneath all of that, dependency versions come from one BOM so they never drift
relative to each other, and every bean is wired through its constructor.

## Container memory

**Rule:** size the heap to the *container's* memory limit, not the host machine's —
a container-aware JVM flag (`-XX:MaxRAMPercentage`), not a fixed `-Xmx`, so the same
image behaves correctly whatever `resources.limits.memory` a given deployment sets.

The JVM flags, passed via `JAVA_TOOL_OPTIONS` so no entrypoint/Dockerfile change is
needed, from `k8s/deployment.yaml`:

```yaml
          # ---- v23 §4 — JVM flags via JAVA_TOOL_OPTIONS ---------------
          # Container-aware memory + G1 + heap-dump on OOM + container CPU.
          # Picked up by the JVM automatically — no entrypoint changes.
          env:
            - name: JAVA_TOOL_OPTIONS
              value: >-
                -XX:MaxRAMPercentage=70.0
                -XX:InitialRAMPercentage=50.0
                -XX:MinRAMPercentage=50.0
                -XX:+UseG1GC
                -XX:MaxGCPauseMillis=200
                -XX:+ParallelRefProcEnabled
                -XX:+UseStringDeduplication
                -XX:+HeapDumpOnOutOfMemoryError
                -XX:HeapDumpPath=/tmp/heapdump.hprof
                -XX:+ExitOnOutOfMemoryError
                -XX:+AlwaysActAsServerClassMachine
                -Djava.security.egd=file:/dev/./urandom
                -Duser.timezone=Asia/Taipei
                -Dfile.encoding=UTF-8
```

Paired with the `resources` block that gives the percentage something to be a
percentage *of*:

```yaml
          # ---- Resources (v23 §3 — sized for measured 384Mi steady state) ----
          resources:
            requests:
              cpu: "250m"
              memory: "384Mi"
            limits:
              cpu: "1000m"          # — 1 vCPU so JVM detects "server-class" + spawns enough GC threads
              memory: "512Mi"
```

`MaxRAMPercentage=70.0` against a `512Mi` limit caps the heap around ~358Mi, leaving
headroom in the container for non-heap JVM memory (metaspace, thread stacks, direct
buffers, the Tomcat connection pool) and the `emptyDir` heap-dump volume — not for
the heap to fight the container's cgroup limit and get OOM-killed. `-Xmx`/`-Xms`
would hard-code a heap size that silently becomes wrong the moment `resources.limits.memory`
changes for a different environment; `MaxRAMPercentage` recomputes from whatever
limit the container actually has at startup. `-XX:+ExitOnOutOfMemoryError` +
`HeapDumpOnOutOfMemoryError` mean an OOM kills the JVM outright (so K8s restarts a
clean pod) rather than limping on in a half-broken state, and the dump lands on the
`tmpfs` `emptyDir` volume mounted at `/tmp` (see the `volumes`/`volumeMounts` blocks
in the same file) so it doesn't survive the pod restart and doesn't need a writable
root filesystem (`readOnlyRootFilesystem: true` is set in the container's
`securityContext`).

## Graceful shutdown

**Rule:** give in-flight requests a bounded window to finish before the JVM stops
accepting/serving traffic, and make every layer of that window — Spring's own
shutdown phase, Kubernetes' termination grace period, and the pre-stop delay that
lets Istio deregister the pod first — wide enough to contain the one inside it.

Spring's own graceful shutdown, from `src/main/resources/application.yaml`:

```yaml
server:
  port: 8080
  # NOTE: NO server.servlet.context-path — v8 moved the prefix into each
  # @RequestMapping so actuator stays at root for K8s probes / Prometheus scrape.
  tomcat:
    threads:
      max: 80                                  # v23 §7 — was default 200, sized to load
      min-spare: 16
    accept-count: 100
    max-connections: 8192
    connection-timeout: 10s
    keep-alive-timeout: 60s
    max-keep-alive-requests: 100
  compression:                                 # v23 §14
    enabled: true
    mime-types:
      - application/json
      - application/xml
      - text/html
      - text/plain
      - text/css
      - application/javascript
    min-response-size: 2KB
  shutdown: graceful
```

```yaml
  main:
    banner-mode: "off"
    lazy-initialization: false                 # v23 §5 — false in prod, true in dev
  lifecycle:
    timeout-per-shutdown-phase: 30s
```

`server.shutdown: graceful` tells the embedded Tomcat connector to stop accepting
*new* requests but let already-accepted ones finish, instead of tearing down
mid-request; `spring.lifecycle.timeout-per-shutdown-phase: 30s` is the ceiling on
how long Spring waits for that drain (and for any other `SmartLifecycle` bean's
shutdown phase) before giving up and proceeding anyway.

That 30s budget has to fit inside the pod's own termination window, from
`k8s/deployment.yaml`:

```yaml
      terminationGracePeriodSeconds: 45     # > server.shutdown=graceful (30s) + buffer
```

```yaml
          # ---- Lifecycle hook for graceful shutdown -------------------
          # 5s pre-stop sleep gives Istio time to remove this pod from
          # endpoint slices before the JVM starts shutting down listeners.
          lifecycle:
            preStop:
              exec:
                command: ["sh", "-c", "sleep 5"]
```

The three numbers nest, outermost to innermost: kubelet sends `SIGTERM` only after
running `preStop` (a flat `sleep 5` — long enough for Istio's control plane to
propagate the pod's removal from service endpoint slices, so no *new* request from
the mesh is routed here after this point), then waits up to
`terminationGracePeriodSeconds: 45` for the container to exit before force-killing
it with `SIGKILL`; inside that 45s, Spring's own graceful-shutdown phase has its own
30s sub-budget to drain requests that were already in flight when `SIGTERM` arrived.
`45 > 5 (preStop) + 30 (shutdown phase)` is a deliberate margin, not a coincidence —
if the outer grace period were shorter than the inner drain budget, Kubernetes could
`SIGKILL` the process mid-drain, defeating the whole point of `shutdown: graceful`.
Changing either number in isolation breaks that inequality; keep them in lockstep.

## Probes & prefix convention

**Rule:** Kubernetes decides pod readiness/liveness purely from actuator health
endpoints at the application **root** (`/actuator/health/...`) — never through the
API's own versioned prefix — because that prefix is deliberately kept out of
`server.servlet.context-path` and pushed into each controller's `@RequestMapping`
instead.

The probe groups actuator exposes, from `src/main/resources/application.yaml`:

```yaml
# Actuator — root-level (no context-path) per v8
management:
  endpoints:
    web:
      base-path: /actuator
      exposure:
        include: health,info,prometheus,metrics
  endpoint:
    health:
      probes:
        enabled: true
      show-details: when_authorized
      group:
        liveness:
          include: livenessState,diskSpace
        readiness:
          include: readinessState,db
    metrics:
      enabled: true
    prometheus:
      enabled: true
```

(See `monitoring.md` for why the exposure list is trimmed to exactly these four
endpoints and never widened without Spring Security in front of actuator — that
rule lives there; this file is only about how K8s consumes the two health groups.)

The three K8s probes that hit those two groups, from `k8s/deployment.yaml`:

```yaml
          # ---- Probes (root-level actuator per v8) --------------------
          startupProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            initialDelaySeconds: 10
            periodSeconds: 5
            timeoutSeconds: 3
            failureThreshold: 30      # allow up to 150s for cold start
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: http
            periodSeconds: 10
            timeoutSeconds: 3
            failureThreshold: 3
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: http
            periodSeconds: 5
            timeoutSeconds: 3
            failureThreshold: 3
            successThreshold: 1
```

`startupProbe` and `livenessProbe` both hit `/actuator/health/liveness` (the
`livenessState,diskSpace` group — "is the JVM itself alive," never checking the
DB), while `readinessProbe` hits `/actuator/health/readiness` (the
`readinessState,db` group — "can this pod actually serve a request," which does
check DB connectivity). `startupProbe`'s generous `failureThreshold: 30` at
`periodSeconds: 5` (up to 150s) exists so a slow JVM cold start is never mistaken
for a liveness failure and killed before it even finishes starting; once
`startupProbe` succeeds, `livenessProbe`/`readinessProbe` take over on their own
tighter cadences.

The prefix convention that makes `/actuator/**` reachable at the root in the first
place is the comment at the top of the `server:` block (already shown above):
**there is no `server.servlet.context-path`**. Instead, the API's own versioned
path lives directly in each controller's `@RequestMapping`, e.g.
`src/main/java/com/tsmc/pmc/controller/InfoController.java`:

```java
@Tag(name = "Info", description = "Service introspection — name, version, build time")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/info")
public class InfoController {
```

If `/rs/EpmmPmCertify/api/v1` were instead set as `server.servlet.context-path`,
every path in the app — including `/actuator/**` — would be prefixed with it too,
breaking the K8s probes above (which deliberately hit `/actuator/health/...` at
root) and the Prometheus scrape annotations (`prometheus.io/path:
"/actuator/prometheus"` in `k8s/deployment.yaml`, also root-relative). Springdoc's
`paths-to-match: /rs/EpmmPmCertify/api/**` (in the same `application.yaml`) has to
be kept in sync with whatever prefix the controllers use, for the same reason —
three independent places (`@RequestMapping` prefixes, K8s probe/scrape paths,
Springdoc's `paths-to-match`) all assume actuator is unprefixed and the API prefix
lives only in the controllers; changing the prefix means updating all three.

## Threads & pool sizing

**Rule:** size the Tomcat worker-thread pool to the load this service actually
sees, not the framework default — and keep it a *deliberate* multiple of the DB
connection pool, not an unrelated number.

```yaml
  tomcat:
    threads:
      max: 80                                  # v23 §7 — was default 200, sized to load
      min-spare: 16
    accept-count: 100
    max-connections: 8192
    connection-timeout: 10s
    keep-alive-timeout: 60s
    max-keep-alive-requests: 100
```

`threads.max: 80` is a deliberate reduction from Tomcat's default of 200 — sized
down to the load this service measured, not left at a generic default that would
let far more concurrent requests pile up than the downstream Oracle connection
pool (`maximum-pool-size: 20`, see `database.md`) could ever service, each one
blocking on a DB checkout instead of failing fast. `min-spare: 16` keeps enough
worker threads warm to absorb a burst without paying thread-creation latency;
`accept-count: 100` is the OS-level backlog of connections waiting for a free
worker once all 80 are busy, and `max-connections: 8192` bounds how many
sockets Tomcat will accept in total before refusing new ones outright.

Cross-reference: `database.md`'s "Pool contract" section is where the *DB* side
of this ratio is sized (`maximum-pool-size: 20`, fixed with `minimum-idle: 20`) —
read both together when tuning either number, since a Tomcat thread pool much
larger than the DB pool it feeds just moves the bottleneck from "rejected at
Tomcat" to "blocked waiting for a DB connection."

## Dependencies & wiring

**Rule:** let the Spring Boot BOM manage every dependency version it covers; pin
an explicit `<version>` only for the few artifacts the BOM doesn't manage. Wire
every bean through its constructor — no field injection, no setter injection.

The parent BOM, from `pom.xml`:

```xml
    <parent>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId>
        <version>3.5.16</version>
        <relativePath/>
    </parent>
```

The one place versions are pinned explicitly, and why — the comment names exactly
which two dependencies the BOM leaves unmanaged:

```xml
    <properties>
        <java.version>17</java.version>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>

        <!-- Not managed by the Boot BOM — explicit versions required.
             springdoc 2.8.x is the Boot 3.4/3.5-compatible line. -->
        <springdoc.version>2.8.9</springdoc.version>
        <resilience4j.version>2.3.0</resilience4j.version>
    </properties>
```

Every other dependency in this `pom.xml` (`spring-boot-starter-web`,
`-webflux`, `-data-jpa`, `-validation`, `-aop`, `-cache`, `-actuator`,
`micrometer-registry-prometheus`, `caffeine`, `ojdbc11`, `lombok`, the test
starters) declares **no** `<version>` — the parent BOM supplies a version for
each one that is known to be mutually compatible with Boot `3.5.16`. Only
`springdoc-openapi-starter-webmvc-ui` and the two `resilience4j-*` artifacts
carry an explicit `${…version}` property, because neither ships inside the Boot
BOM. Adding a new dependency: check whether it's BOM-managed first (no
`<version>` needed) before reaching for a hand-picked version — a hand-pinned
version on something the BOM already manages is exactly how a service drifts
out of the BOM's tested compatibility matrix.

Constructor injection, with no field/`@Value` injection anywhere — every
collaborator is a `private final` field assigned in the constructor. Plain
service-to-service wiring, from `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java`:

```java
    private final ExamConfigService service;

    public ExamConfigController(ExamConfigService service) {
        this.service = service;
    }
```

A scalar config value follows the same shape — `@Value` still only ever
appears on a **constructor parameter**, never on a field, so the value is
still assigned once, into a `final` field, by the one constructor — from
`src/main/java/com/tsmc/pmc/controller/InfoController.java`:

```java
    private final String appName;
    private final String env;

    public InfoController(@Value("${spring.application.name}") String appName,
                          @Value("${ENV:prod}") String env) {
        this.appName = appName;
        this.env = env;
    }
```

Both are the same pattern: no `@Autowired` field, no setter, nothing mutable
after construction — a bean either declares its collaborators as constructor
parameters (`ExamConfigService service`) or its scalar config as
`@Value`-annotated constructor parameters (`appName`, `env`); either way the
field is `private final` and set exactly once. This also makes every
collaborator/config value visible in the constructor signature, so a test can
construct the class directly with fakes/mocks without needing a Spring
context or reflection to poke a private field.

Records at the boundary — every request body and response payload is a
`record`, never a mutable POJO with getters/setters, so the DTO is
immutable and its shape is exactly its constructor signature. A request DTO,
from `src/main/java/com/tsmc/pmc/dto/examcfg/ExamConfigCreateRequest.java`:

```java
@Schema(description = "Request body for creating one config")
public record ExamConfigCreateRequest(
        @NotBlank @Size(max = 32) @Schema(example = "GMP01") String gmpTypeName,
        @NotBlank @Size(max = 64) @Schema(example = "F-LITHO-01") String prdctyFunction,
        @NotBlank @Size(max = 32) @Schema(example = "FORM-A1") String formNo,
        @NotBlank @Size(max = 64) @Schema(example = "alice") String updateUser
) { }
```

Bean Validation annotations (`@NotBlank`, `@Size`) sit directly on the record
components, so `@Valid @RequestBody ExamConfigCreateRequest req` in the
controller validates the same immutable object that flows straight into the
service — there is no separate mutable "form" object copied field-by-field
into a domain object before validation runs. See `web-contract.md`'s "The
envelope" section for the response-side record (`ApiResponse<T>`), which
follows the identical shape: an immutable record plus static factory methods
(`ok(T)` / `ok()` / `error(String)`) rather than a mutable builder.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/resources/application.yaml` (the `server:` block, the
    `spring.main`/`spring.lifecycle` block, and the `management.endpoints`/
    `management.endpoint.health` block)
  - `k8s/deployment.yaml` (the `JAVA_TOOL_OPTIONS` env entry, the `resources`
    block, `terminationGracePeriodSeconds`, the `lifecycle.preStop` hook, and
    the `startupProbe`/`livenessProbe`/`readinessProbe` blocks)
  - `pom.xml` (the `spring-boot-starter-parent` parent block and the
    `<properties>` BOM-unmanaged-versions comment)
  - `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java` (plain
    constructor injection)
  - `src/main/java/com/tsmc/pmc/controller/InfoController.java` (the
    `@RequestMapping` prefix; `@Value` on constructor parameters)
  - `src/main/java/com/tsmc/pmc/dto/examcfg/ExamConfigCreateRequest.java`
    (record DTO with Bean Validation on its components)
- Commit: `98608f178fb1c17e614b227d8faa0f884c2f6517`
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit)
- Adapt: rename package `com.tsmc.pmc.*` → your base package; the
  `-XX:MaxRAMPercentage`/resource numbers, thread-pool sizes, and probe timings
  are tuned for this service's measured load — recompute them for yours, but
  keep the container-relative-heap, drain-budget-nesting, root-level-actuator,
  BOM-first, and constructor-injection rules unchanged.
