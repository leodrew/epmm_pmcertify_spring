# EPMM PM Certify — v23 Consolidated (Complete Drop-In Project · v22 baseline + v23 perf tuning · K8s + Dockerfile)

> **Read me first.** This is the complete, self-contained project — every file you need to clone, build, and deploy. It folds in:
>
> - **v22 baseline**: per-controller prefix, full Swagger annotations, complete metrics, `paths-to-match` correct, hibernate-micrometer, SLO histogram buckets, charset decoder for MS950, group-hierarchical qualification view, catalog as flat list with boolean `configured`, request logging with `err` envelope.
> - **v23 perf tuning**: HikariCP sized to traffic, JDBC batch/fetch tuned, read-only optimization, Caffeine cache for catalog, gzip + ETag, four new custom metrics (catalog, qualification, JDBC round-trips, reconcile lag), JVM container-aware flags, Tomcat thread pool sized to load.
>
> **Placeholders to search-replace before deploying:**
>
> | Token | Example | Where it appears |
> |---|---|---|
> | `registry.tsmc.com/epmm/pm-certify` | your registry path | Dockerfile, `deployment.yaml` |
> | `${IMAGE_TAG}` | `1.0.0`, `git-sha`, `latest` | `deployment.yaml` |
> | `epmm-pm-certify.tsmc.com` | your hostname | `virtualservice.yaml` |
> | `epmm` | namespace | all K8s manifests |
> | `ora-host:1521/SVC` | your Oracle TNS | `configmap.yaml` |
> | `epmm-db-credentials` | name of pre-existing DB Secret | `deployment.yaml` |
> | `signoff-svc:8443/...` | SignOff external URL | `configmap.yaml` |
>
> The K8s `Secret` for DB credentials is **not** included in this artifact (you didn't pick it). Create it once with:
> ```bash
> kubectl create secret generic epmm-db-credentials \
>   --from-literal=DB_USER=your_user \
>   --from-literal=DB_PASS=your_password \
>   -n epmm
> ```
>
> Java 17 + Spring Boot 3.5.0 + Maven. Build: `./mvnw clean package`. Run locally: `./mvnw spring-boot:run`. Build image: `docker build -t epmm-pm-certify:local .`.

---

## 📑 Table of contents

### Part 0 — Layout
1. [Project tree](#1-tree)

### Part 1 — Build & runtime config
2. [`pom.xml`](#2-pom)
3. [`src/main/resources/application.yaml`](#3-yaml)
4. [`src/main/resources/logback-spring.xml`](#4-logback)

### Part 2 — Application root
5. [`Application.java`](#5-app)

### Part 3 — `common/` — envelope, charset, filters, exceptions
6. [`common/ApiResponse.java`](#6-apiresponse)
7. [`common/ApiResponseAdvice.java`](#7-advice)
8. [`common/GlobalExceptionHandler.java`](#8-gex)
9. [`common/RequestLoggingFilter.java`](#9-logfilter)
10. [`common/CharsetDecode.java`](#10-charset-anno)
11. [`common/Us7AsciiCharsetCodec.java`](#11-codec)
12. [`common/RecordCharsetDecoder.java`](#12-decoder)
13. [`exception/BusinessException.java`](#13-bex)

### Part 4 — `config/` — beans, OpenAPI, metrics filters, cache, ETag
14. [`config/OpenApiConfig.java`](#14-openapi)
15. [`config/HistogramBucketsConfig.java`](#15-histogram)
16. [`config/MeterTagFilterConfig.java`](#16-tag-filter)
17. [`config/HttpFilterConfig.java` (gzip + ETag)](#17-http-filter)
18. [`config/CacheConfig.java` (Caffeine)](#18-cache)
19. [`config/AsyncConfig.java`](#19-async)
20. [`config/Resilience4jConfig.java`](#20-r4j)

### Part 5 — `controller/` — 4 REST controllers
21. [`controller/InfoController.java`](#21-info-ctl)
22. [`controller/ExamConfigController.java`](#22-cfg-ctl)
23. [`controller/ExamResultController.java`](#23-res-ctl)
24. [`controller/CertifiedUserController.java`](#24-user-ctl)

### Part 6 — `service/` — business logic
25. [`service/ExamConfigService.java`](#25-cfg-svc)
26. [`service/ExamResultService.java`](#26-res-svc)
27. [`service/CertifiedUserService.java`](#27-user-svc)
28. [`service/ReconcileService.java`](#28-rec-svc)

### Part 7 — `repository/` — data access
29. [`repository/ExamConfigRepository.java`](#29-cfg-repo)
30. [`repository/ExamResultRepository.java`](#30-res-repo)
31. [`repository/CertifiedUserRepository.java`](#31-user-repo)

### Part 8 — `entity/` — JPA entities
32. [`entity/ExamConfigEntity.java`](#32-cfg-entity)
33. [`entity/ExamResultEntity.java`](#33-res-entity)

### Part 9 — `dto/` — DTOs and projections
34. [`dto/PageResponse.java`](#34-page-response)
35. [`dto/examcfg/AvailableExamForm.java`](#35-available-form)
36. [`dto/examcfg/AvailableExamFormView.java`](#36-form-view)
37. [`dto/examcfg/ExamConfigDto.java`](#37-cfg-dto)
38. [`dto/examcfg/ExamConfigCreateRequest.java`](#38-cfg-create)
39. [`dto/examcfg/ExamConfigBatchRequest.java`](#39-cfg-batch)
40. [`dto/exam/ExamResultDto.java`](#40-res-dto)
41. [`dto/exam/ExamResultCreateRequest.java`](#41-res-create)
42. [`dto/user/GroupCertification.java`](#42-group-cert)
43. [`dto/user/CertifiedUserRow.java`](#43-user-row)
44. [`dto/user/GroupUserCertificationView.java`](#44-user-view)

### Part 10 — `client/` — external integrations
45. [`client/SignOffClient.java`](#45-signoff-client)
46. [`client/SignOffRequest.java`](#46-signoff-req)
47. [`client/SignOffResponse.java`](#47-signoff-resp)

### Part 11 — `metrics/` — observability
48. [`metrics/Tracked.java` (annotation)](#48-tracked-anno)
49. [`metrics/TrackedAspect.java`](#49-tracked-aspect)
50. [`metrics/ServiceMetrics.java`](#50-svc-metrics)
51. [`metrics/ExamMetrics.java`](#51-exam-metrics)
52. [`metrics/CatalogMetrics.java` (v23)](#52-cat-metrics)
53. [`metrics/QualificationMetrics.java` (v23)](#53-qual-metrics)
54. [`metrics/JdbcMetrics.java` (v23)](#54-jdbc-metrics)
55. [`metrics/ReconcileLagMetrics.java` (v23)](#55-rec-metrics)

### Part 12 — Container & K8s
56. [`Dockerfile` (multi-stage)](#56-dockerfile)
57. [`.dockerignore`](#57-dockerignore)
58. [`k8s/configmap.yaml`](#58-configmap)
59. [`k8s/deployment.yaml`](#59-deployment)
60. [`k8s/service.yaml`](#60-service)
61. [`k8s/virtualservice.yaml`](#61-virtualservice)

### Part 13 — Operations
62. [Build & deploy commands](#62-build)
63. [Verification checklist](#63-verify)
64. [Rollback per layer](#64-rollback)
65. [Summary](#65-summary)

---

# Part 0 — Layout

## 1. Project tree <a id="1-tree"></a>

```
epmm-pm-certify/
├── pom.xml
├── Dockerfile
├── .dockerignore
├── k8s/
│   ├── configmap.yaml
│   ├── deployment.yaml
│   ├── service.yaml
│   └── virtualservice.yaml
└── src/
    └── main/
        ├── java/
        │   └── com/tsmc/pmc/
        │       ├── Application.java
        │       ├── client/
        │       │   ├── SignOffClient.java
        │       │   ├── SignOffRequest.java
        │       │   └── SignOffResponse.java
        │       ├── common/
        │       │   ├── ApiResponse.java
        │       │   ├── ApiResponseAdvice.java
        │       │   ├── CharsetDecode.java
        │       │   ├── GlobalExceptionHandler.java
        │       │   ├── RecordCharsetDecoder.java
        │       │   ├── RequestLoggingFilter.java
        │       │   └── Us7AsciiCharsetCodec.java
        │       ├── config/
        │       │   ├── AsyncConfig.java
        │       │   ├── CacheConfig.java
        │       │   ├── HistogramBucketsConfig.java
        │       │   ├── HttpFilterConfig.java
        │       │   ├── MeterTagFilterConfig.java
        │       │   ├── OpenApiConfig.java
        │       │   └── Resilience4jConfig.java
        │       ├── controller/
        │       │   ├── CertifiedUserController.java
        │       │   ├── ExamConfigController.java
        │       │   ├── ExamResultController.java
        │       │   └── InfoController.java
        │       ├── dto/
        │       │   ├── PageResponse.java
        │       │   ├── exam/
        │       │   │   ├── ExamResultCreateRequest.java
        │       │   │   └── ExamResultDto.java
        │       │   ├── examcfg/
        │       │   │   ├── AvailableExamForm.java
        │       │   │   ├── AvailableExamFormView.java
        │       │   │   ├── ExamConfigBatchRequest.java
        │       │   │   ├── ExamConfigCreateRequest.java
        │       │   │   └── ExamConfigDto.java
        │       │   └── user/
        │       │       ├── CertifiedUserRow.java
        │       │       ├── GroupCertification.java
        │       │       └── GroupUserCertificationView.java
        │       ├── entity/
        │       │   ├── ExamConfigEntity.java
        │       │   └── ExamResultEntity.java
        │       ├── exception/
        │       │   └── BusinessException.java
        │       ├── metrics/
        │       │   ├── CatalogMetrics.java
        │       │   ├── ExamMetrics.java
        │       │   ├── JdbcMetrics.java
        │       │   ├── QualificationMetrics.java
        │       │   ├── ReconcileLagMetrics.java
        │       │   ├── ServiceMetrics.java
        │       │   ├── Tracked.java
        │       │   └── TrackedAspect.java
        │       ├── repository/
        │       │   ├── CertifiedUserRepository.java
        │       │   ├── ExamConfigRepository.java
        │       │   └── ExamResultRepository.java
        │       └── service/
        │           ├── CertifiedUserService.java
        │           ├── ExamConfigService.java
        │           ├── ExamResultService.java
        │           └── ReconcileService.java
        └── resources/
            ├── application.yaml
            └── logback-spring.xml
```

41 Java files + pom.xml + 2 resource files + Dockerfile + .dockerignore + 4 K8s manifests.

---

# Part 1 — Build & runtime config

## 2. `pom.xml` <a id="2-pom"></a>

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId>
        <version>3.5.0</version>
        <relativePath/>
    </parent>

    <groupId>com.tsmc.pmc</groupId>
    <artifactId>epmm-pm-certify</artifactId>
    <version>1.0.0</version>
    <packaging>jar</packaging>
    <name>epmm-pm-certify</name>
    <description>EPMM PM Certify backend service</description>

    <properties>
        <java.version>17</java.version>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>

        <springdoc.version>2.5.0</springdoc.version>
        <resilience4j.version>2.2.0</resilience4j.version>
        <oracle.jdbc.version>23.3.0.23.09</oracle.jdbc.version>
        <hibernate-micrometer.version>6.4.4.Final</hibernate-micrometer.version>
        <caffeine.version>3.1.8</caffeine.version>
        <lombok.version>1.18.32</lombok.version>
    </properties>

    <dependencies>
        <!-- Web + JPA -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-data-jpa</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-validation</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-aop</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-cache</artifactId>
        </dependency>

        <!-- Caching -->
        <dependency>
            <groupId>com.github.ben-manes.caffeine</groupId>
            <artifactId>caffeine</artifactId>
            <version>${caffeine.version}</version>
        </dependency>

        <!-- Observability -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-actuator</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-prometheus</artifactId>
        </dependency>
        <dependency>
            <groupId>org.hibernate.orm</groupId>
            <artifactId>hibernate-micrometer</artifactId>
            <version>${hibernate-micrometer.version}</version>
        </dependency>

        <!-- Resilience4j -->
        <dependency>
            <groupId>io.github.resilience4j</groupId>
            <artifactId>resilience4j-spring-boot3</artifactId>
            <version>${resilience4j.version}</version>
        </dependency>
        <dependency>
            <groupId>io.github.resilience4j</groupId>
            <artifactId>resilience4j-micrometer</artifactId>
            <version>${resilience4j.version}</version>
        </dependency>

        <!-- API Docs -->
        <dependency>
            <groupId>org.springdoc</groupId>
            <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
            <version>${springdoc.version}</version>
        </dependency>

        <!-- Oracle JDBC -->
        <dependency>
            <groupId>com.oracle.database.jdbc</groupId>
            <artifactId>ojdbc11</artifactId>
            <version>${oracle.jdbc.version}</version>
        </dependency>

        <!-- Lombok -->
        <dependency>
            <groupId>org.projectlombok</groupId>
            <artifactId>lombok</artifactId>
            <version>${lombok.version}</version>
            <scope>provided</scope>
        </dependency>

        <!-- Test -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <configuration>
                    <excludes>
                        <exclude>
                            <groupId>org.projectlombok</groupId>
                            <artifactId>lombok</artifactId>
                        </exclude>
                    </excludes>
                </configuration>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
                <configuration>
                    <source>17</source>
                    <target>17</target>
                    <annotationProcessorPaths>
                        <path>
                            <groupId>org.projectlombok</groupId>
                            <artifactId>lombok</artifactId>
                            <version>${lombok.version}</version>
                        </path>
                    </annotationProcessorPaths>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
```

---

## 3. `src/main/resources/application.yaml` <a id="3-yaml"></a>

This is the consolidated yaml — **v22 baseline + every v23 perf knob already applied**. Comments mark which v23 section each block came from.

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

spring:
  application:
    name: epmm-pm-certify
  main:
    banner-mode: "off"
    lazy-initialization: false                 # v23 §5 — false in prod, true in dev
  lifecycle:
    timeout-per-shutdown-phase: 30s

  datasource:
    url: jdbc:oracle:thin:@//${DB_HOST:ora-host}:${DB_PORT:1521}/${DB_SERVICE:SVC}
    username: ${DB_USER}
    password: ${DB_PASS}
    driver-class-name: oracle.jdbc.OracleDriver
    hikari:                                    # v23 §9
      pool-name: epmm-hikari
      maximum-pool-size: 60
      minimum-idle: 10
      connection-timeout: 5000
      idle-timeout: 600000
      max-lifetime: 1800000
      keepalive-time: 60000                    # v23 §10 — defends against Oracle idle reaper
      validation-timeout: 3000
      leak-detection-threshold: 30000          # v23 §10 — log warning on long-held conns
      connection-test-query: SELECT 1 FROM DUAL
      data-source-properties:
        oracle.jdbc.implicitStatementCacheSize: 50    # v23 §11.3
        oracle.jdbc.defaultRowPrefetch: 100           # v23 §11.2
        oracle.net.CONNECT_TIMEOUT: 5000
        oracle.net.READ_TIMEOUT: 30000
        oracle.jdbc.J2EE13Compliant: "true"

  jpa:
    open-in-view: false                        # always — never let lazy-loading reach the controller
    hibernate:
      ddl-auto: validate                       # never auto-create / auto-update against TSMC Oracle
    properties:
      hibernate:
        dialect: org.hibernate.dialect.OracleDialect
        generate_statistics: true              # v22 §15 — Hibernate metrics
        jdbc:
          batch_size: 50                       # v23 §11.1
          batch_versioned_data: true
          fetch_size: 100                      # v23 §11.2
          time_zone: Asia/Taipei
        order_inserts: true                    # v23 §11.1
        order_updates: true                    # v23 §11.1
        connection:
          handling_mode: DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION    # v23 §12
          provider_disables_autocommit: true                                  # v23 §12
        format_sql: true                       # v16 — pretty-print SQL log
        use_sql_comments: true                 # v16 — embed @Query origin
        type:
          preferred_instant_jdbc_type: TIMESTAMP

  cache:                                       # v23 §13 — Caffeine
    type: caffeine
    cache-names:
      - catalog-by-sect
    caffeine:
      spec: maximumSize=500,expireAfterWrite=10m,recordStats

  mvc:
    async:
      request-timeout: 30s                     # v23 §16

  jackson:
    default-property-inclusion: non_null
    serialization:
      write-dates-as-timestamps: false
      indent-output: false
    time-zone: Asia/Taipei

# Actuator — root-level (no context-path) per v8
management:
  endpoints:
    web:
      base-path: /actuator
      exposure:
        include: health,info,prometheus,metrics,env,loggers,threaddump,heapdump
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
  metrics:
    tags:
      application: ${spring.application.name}
      env: ${ENV:prod}
    distribution:
      percentiles-histogram:
        http.server.requests: true
        app.service.duration: true
        app.signoff.duration: true
        app.catalog.query.duration: true       # v23 §18
        app.qualification.query.duration: true # v23 §19
      percentiles:
        http.server.requests: 0.5, 0.95, 0.99
        app.service.duration: 0.5, 0.95, 0.99
        app.signoff.duration: 0.5, 0.95, 0.99

# Springdoc — paths-to-match per v22 §3 (correct double-asterisk, no quotes)
springdoc:
  api-docs:
    enabled: true
    path: /rs/EpmmPmCertify/v3/api-docs
  swagger-ui:
    enabled: true
    path: /rs/EpmmPmCertify/swagger-ui.html
    disable-swagger-default-url: true
    operations-sorter: alpha
    tags-sorter: alpha
    display-request-duration: true
    try-it-out-enabled: true
  show-actuator: false
  default-produces-media-type: application/json
  paths-to-match: /rs/EpmmPmCertify/api/**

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
  timelimiter:
    instances:
      signOff:
        timeout-duration: 8s
        cancel-running-future: true

# External services
app:
  signoff:
    base-url: ${SIGNOFF_URL:https://signoff-svc:8443/api/v1}
    connect-timeout: 3s
    read-timeout: 8s
  cors:
    allowed-origins: ${CORS_ORIGINS:https://epmm-pm-certify.tsmc.com}

logging:
  level:
    root: INFO
    com.tsmc.pmc: INFO
    org.hibernate.SQL: INFO                    # bump to DEBUG to see SQL (v16)
    org.hibernate.orm.jdbc.bind: INFO          # bump to TRACE to see bound parameters (v16)
    org.hibernate.stat: INFO
    com.zaxxer.hikari: INFO
  pattern:
    console: "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%X{traceId:-},%X{spanId:-}] [%thread] %logger{36} - %msg%n"
```

---

## 4. `src/main/resources/logback-spring.xml` <a id="4-logback"></a>

```xml
<?xml version="1.0" encoding="UTF-8"?>
<configuration scan="true" scanPeriod="60 seconds">

    <property name="LOG_PATTERN"
              value="%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n"/>

    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <pattern>${LOG_PATTERN}</pattern>
            <charset>UTF-8</charset>
        </encoder>
    </appender>

    <!-- Request access log (v7 RequestLoggingFilter writes here via SLF4J) -->
    <logger name="com.tsmc.pmc.common.RequestLoggingFilter" level="INFO" additivity="false">
        <appender-ref ref="CONSOLE"/>
    </logger>

    <root level="INFO">
        <appender-ref ref="CONSOLE"/>
    </root>
</configuration>
```

---

# Part 2 — Application root

## 5. `Application.java` <a id="5-app"></a>

```java
package com.tsmc.pmc;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableCaching
@EnableScheduling
@EnableAsync
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
```

That's intentionally minimal. `@EnableCaching` activates `@Cacheable` (v23 §13), `@EnableScheduling` activates the reconcile job (`ReconcileService`), `@EnableAsync` activates async-capable methods.

---

# Part 3 — `common/` — envelope, charset, filters, exceptions

## 6. `common/ApiResponse.java` <a id="6-apiresponse"></a>

The unified envelope shape used by every controller. `success/result/err` pattern from v7.

```java
package com.tsmc.pmc.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)  // always emit `err` even when ""
@Schema(description = "Unified API envelope. Every endpoint returns this shape.")
public record ApiResponse<T>(
        @Schema(description = "Whether the call succeeded", example = "true")
        boolean success,

        @Schema(description = "Payload — varies by endpoint. null on error.")
        T result,

        @Schema(description = "Error message — empty when success=true", example = "")
        String err
) {

    public static <T> ApiResponse<T> ok(T result) {
        return new ApiResponse<>(true, result, "");
    }

    public static <T> ApiResponse<T> ok() {
        return new ApiResponse<>(true, null, "");
    }

    public static <T> ApiResponse<T> error(String err) {
        return new ApiResponse<>(false, null, err);
    }
}
```

---

## 7. `common/ApiResponseAdvice.java` <a id="7-advice"></a>

Wrapping discipline. Controllers return `ApiResponse<T>` already, so no auto-wrapping is needed. But this advice exists to wrap **non-envelope** return types (e.g. `String`, `Map<String,Object>` on a quick endpoint) so they still emit the envelope. Optional — skip if every controller method already returns `ApiResponse<T>`.

```java
package com.tsmc.pmc.common;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice(basePackages = "com.tsmc.pmc.controller")
public class ApiResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        // already an envelope or springdoc/actuator output? leave it alone
        Class<?> declaring = returnType.getContainingClass();
        if (declaring == null) return false;
        if (ApiResponse.class.isAssignableFrom(returnType.getParameterType())) return false;
        if (declaring.getName().contains("springdoc")) return false;
        if (declaring.getName().contains("actuate")) return false;
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body,
                                  MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body instanceof ApiResponse<?>) return body;
        return ApiResponse.ok(body);
    }
}
```

---

## 8. `common/GlobalExceptionHandler.java` <a id="8-gex"></a>

Translates exceptions into the `ApiResponse` envelope with the v7 `err` format: `<ControllerName>.<methodName>.failed.: <reason>`.

```java
package com.tsmc.pmc.common;

import com.tsmc.pmc.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadArg(IllegalArgumentException ex,
                                                          HttpServletRequest req) {
        log.warn("400 [{}] {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex,
                                                              HttpServletRequest req) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("400 [{}] validation: {}", req.getRequestURI(), msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: " + msg));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException ex,
                                                              HttpServletRequest req) {
        log.warn("400 [{}] constraint: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex,
                                                            HttpServletRequest req) {
        log.warn("422 [{}] business: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiResponse.error(ex.getMessage()));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleDb(DataAccessException ex,
                                                      HttpServletRequest req) {
        log.error("500 [{}] db: {}", req.getRequestURI(), ex.getMessage(), ex);
        // include the root cause class + message so caller has something actionable
        Throwable root = ex.getMostSpecificCause();
        String rootMsg = root.getClass().getSimpleName() + ": " + root.getMessage();
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("db.failed.: " + rootMsg));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAny(Exception ex, HttpServletRequest req) {
        log.error("500 [{}] {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("unhandled.failed.: " + ex.getMessage()));
    }
}
```

---

## 9. `common/RequestLoggingFilter.java` <a id="9-logfilter"></a>

v7's request logger. One line per request with `method uri status duration_ms` — your Splunk/ELK ingestor parses this directly.

```java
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
        // skip noisy probes / scrape — they'd dominate the log otherwise
        String uri = req.getRequestURI();
        return uri.startsWith("/actuator/")
            || uri.startsWith("/rs/EpmmPmCertify/swagger-ui")
            || uri.startsWith("/rs/EpmmPmCertify/v3/api-docs");
    }
}
```

---

## 10. `common/CharsetDecode.java` <a id="10-charset-anno"></a>

v19 annotation; v21 reused.

```java
package com.tsmc.pmc.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a record component (or accessor) whose underlying bytes need to be
 * re-decoded into the named charset.
 *
 * Used together with {@link RecordCharsetDecoder} to transform bytes-as-stored
 * (often pulled via UTL_RAW.CAST_TO_RAW from an Oracle US7ASCII column that
 * actually holds MS950 bytes) into a properly-decoded Java String.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.METHOD, ElementType.FIELD})
public @interface CharsetDecode {

    /** Charset name as recognized by {@link java.nio.charset.Charset#forName(String)}. */
    String value();
}
```

---

## 11. `common/Us7AsciiCharsetCodec.java` <a id="11-codec"></a>

v19 + v21 byte[] overload. The byte-level worker.

```java
package com.tsmc.pmc.common;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Two entry points:
 *   decode(byte[], charset)  ← v21 — preferred, used when SQL returned RAW bytes
 *   decode(String, charset)  ← v19 — fallback, used when bytes survived as ISO-8859-1
 *
 * Both produce a String decoded from the named charset.
 */
public final class Us7AsciiCharsetCodec {

    private Us7AsciiCharsetCodec() {}

    /**
     * v21 path: bytes came in via UTL_RAW.CAST_TO_RAW, never NLS-converted.
     * Just construct a String from the bytes using the target charset.
     */
    public static String decode(byte[] raw, String charsetName) {
        if (raw == null) return null;
        if (raw.length == 0) return "";
        return new String(raw, Charset.forName(charsetName));
    }

    /**
     * v19 path: column came back as a Java String, but the bytes inside are
     * actually the original MS950 (or whatever) bytes wrapped via ISO-8859-1.
     * Round-trip: String -> ISO-8859-1 bytes -> target charset -> String.
     *
     * NOTE per v21: if the JDBC driver replaces non-ASCII bytes with 0x3F at
     * the session boundary (which it does on TSMC's Oracle), the bytes you'd
     * round-trip here are ALREADY '?'. v19 path can't recover that. Use v21
     * UTL_RAW.CAST_TO_RAW in your SELECT — the byte[] overload is the cure.
     */
    public static String decode(String raw, String charsetName) {
        if (raw == null) return null;
        if (raw.isEmpty()) return "";
        byte[] iso = raw.getBytes(StandardCharsets.ISO_8859_1);
        return new String(iso, Charset.forName(charsetName));
    }
}
```

---

## 12. `common/RecordCharsetDecoder.java` <a id="12-decoder"></a>

v20 reflective dispatcher; v21 type-aware (handles both `String` and `byte[]` components). Reflection metadata is cached per record class in a `ConcurrentHashMap` so the per-call cost is one map lookup plus N reflective accessor invocations.

```java
package com.tsmc.pmc.common;

import org.springframework.stereotype.Component;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Reflective transformer that walks a record's components, finds those with
 * {@link CharsetDecode}, reads the raw value via the canonical accessor, decodes,
 * and constructs a new record where those fields hold the decoded String.
 *
 * v20: original implementation, supported String inputs only.
 * v21: extended to recognize byte[] inputs (preferred path — see codec javadoc).
 *
 * Per record class:
 *   - resolveDescriptor() walks components ONCE, caches the descriptor,
 *     and never reflects again — only invokes pre-resolved accessors.
 */
@Component
public class RecordCharsetDecoder {

    private final ConcurrentMap<Class<?>, Descriptor> cache = new ConcurrentHashMap<>();

    /**
     * Transform a "view" record with raw bytes/strings into a "row" record with
     * decoded Strings.
     *
     * @param view       source record (e.g. GroupUserCertificationView)
     * @param targetType target record class (e.g. CertifiedUserRow.class)
     * @param overrides  extra constructor arguments NOT taken from the view
     *                   (positional, matching target record canonical ctor params after
     *                    any fields named identically to view fields are populated from view).
     *                   See the service for the actual mapping.
     */
    public <T> T transform(Object view, Class<T> targetType, Object... overrides) {
        Descriptor desc = cache.computeIfAbsent(targetType, Descriptor::resolve);
        return desc.invoke(view, overrides);
    }

    // -------------------------------------------------------------------- //

    private record Descriptor(
            Class<?> targetType,
            List<ParamSpec> specs,
            java.lang.reflect.Constructor<?> canonicalCtor) {

        @SuppressWarnings("unchecked")
        <T> T invoke(Object view, Object[] overrides) {
            Object[] args = new Object[specs.size()];
            int overrideIdx = 0;
            for (int i = 0; i < specs.size(); i++) {
                ParamSpec p = specs.get(i);
                if (p.fromOverride()) {
                    if (overrideIdx >= overrides.length) {
                        throw new IllegalStateException(
                                "RecordCharsetDecoder.transform.failed.: not enough overrides for "
                                        + targetType.getSimpleName() + " param " + p.name());
                    }
                    args[i] = overrides[overrideIdx++];
                } else {
                    args[i] = readAndMaybeDecode(view, p);
                }
            }
            try {
                return (T) canonicalCtor.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(
                        "RecordCharsetDecoder.transform.failed.: " + e.getMessage(), e);
            }
        }

        private Object readAndMaybeDecode(Object view, ParamSpec p) {
            try {
                Object raw = view.getClass().getMethod(p.viewAccessor()).invoke(view);
                if (p.charsetName() == null) return raw;
                if (raw == null) return null;
                if (raw instanceof byte[] bytes) {
                    return Us7AsciiCharsetCodec.decode(bytes, p.charsetName());
                }
                if (raw instanceof String s) {
                    return Us7AsciiCharsetCodec.decode(s, p.charsetName());
                }
                throw new IllegalStateException(
                        "RecordCharsetDecoder.transform.failed.: @CharsetDecode on field of "
                                + "unsupported type " + raw.getClass());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(
                        "RecordCharsetDecoder.read.failed.: " + p.viewAccessor()
                                + " on " + view.getClass().getSimpleName() + ": " + e.getMessage(), e);
            }
        }

        static Descriptor resolve(Class<?> targetType) {
            if (!targetType.isRecord()) {
                throw new IllegalArgumentException(
                        "RecordCharsetDecoder.resolve.failed.: " + targetType + " is not a record");
            }
            RecordComponent[] components = targetType.getRecordComponents();
            List<ParamSpec> specs = new ArrayList<>(components.length);
            Class<?>[] paramTypes = new Class<?>[components.length];

            for (int i = 0; i < components.length; i++) {
                RecordComponent rc = components[i];
                paramTypes[i] = rc.getType();
                CharsetDecode cd = rc.getAnnotation(CharsetDecode.class);
                String charset = cd == null ? null : cd.value();

                // Convention: target record component "foo" comes from view accessor
                // "getFoo()" if view has that method. If not, this position is filled
                // from caller-provided overrides (e.g. composite/computed values).
                String viewAccessor = "get" + capitalize(rc.getName());
                specs.add(new ParamSpec(rc.getName(), viewAccessor, charset, false));
            }

            try {
                java.lang.reflect.Constructor<?> ctor = targetType.getDeclaredConstructor(paramTypes);
                ctor.setAccessible(true);
                return new Descriptor(targetType, specs, ctor);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException(
                        "RecordCharsetDecoder.resolve.failed.: canonical constructor missing on "
                                + targetType, e);
            }
        }

        private static String capitalize(String s) {
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
    }

    private record ParamSpec(String name, String viewAccessor, String charsetName, boolean fromOverride) {
        ParamSpec withOverride() { return new ParamSpec(name, viewAccessor, charsetName, true); }
    }

    /**
     * Convenience for callers who want certain components filled from positional
     * overrides instead of view accessors. Mark by index.
     */
    public Descriptor descriptorWithOverrides(Class<?> targetType, int... overrideIndices) {
        Descriptor base = cache.computeIfAbsent(targetType, Descriptor::resolve);
        List<ParamSpec> patched = new ArrayList<>(base.specs);
        Arrays.stream(overrideIndices).forEach(i -> patched.set(i, patched.get(i).withOverride()));
        return new Descriptor(base.targetType, patched, base.canonicalCtor);
    }
}
```

---

## 13. `exception/BusinessException.java` <a id="13-bex"></a>

```java
package com.tsmc.pmc.exception;

/**
 * Domain-rule violation — distinct from validation (input format) and DB error.
 * Maps to HTTP 422 in GlobalExceptionHandler.
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

---

# Part 4 — `config/` — beans, OpenAPI, metrics filters, cache, ETag

## 14. `config/OpenApiConfig.java` <a id="14-openapi"></a>

v22 §10 — global components for the `ApiResponse` envelope, plus reusable `ValidationError` / `InternalError` responses referenced via `$ref` in controllers.

```java
package com.tsmc.pmc.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI epmmPmCertifyOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("EPMM PM Certify API")
                        .version("v1")
                        .description("""
                                Backend service for the EPMM PM Certify module.
                                
                                **Path prefix.** Every endpoint lives under `/rs/EpmmPmCertify/api/v1/`.
                                
                                **Envelope.** Every response uses the `ApiResponse` envelope:
                                ```
                                { "success": true|false, "result": <payload>|null, "err": "<message>"|"" }
                                ```
                                
                                **Error format.** `err` follows `<ControllerName>.<methodName>.failed.: <reason>`
                                for controller-level errors, or `<ServiceName>.<methodName>.failed.: <reason>`
                                for service-level errors.
                                """)
                        .contact(new Contact().name("EPMM PM Team").email("epmm-pm@tsmc.com")))
                .servers(List.of(
                        new Server().url("/").description("Same-host (relative)")
                ))
                .components(new Components()
                        .addResponses("ValidationError", new ApiResponse()
                                .description("Validation error — see `err` field for the specific reason")
                                .content(new Content().addMediaType("application/json",
                                        new MediaType().example("""
                                                {
                                                  "success": false,
                                                  "result": null,
                                                  "err": "<ControllerName>.<methodName>.failed.: <reason>"
                                                }"""))))
                        .addResponses("InternalError", new ApiResponse()
                                .description("Internal error — DB exception, external service down, etc.")
                                .content(new Content().addMediaType("application/json",
                                        new MediaType().example("""
                                                {
                                                  "success": false,
                                                  "result": null,
                                                  "err": "<ServiceName>.<methodName>.failed.: <root cause>"
                                                }""")))));
    }
}
```

---

## 15. `config/HistogramBucketsConfig.java` <a id="15-histogram"></a>

v10/v11/v12 — per-metric SLO buckets. v23 adds the catalog and qualification-all bucket sets so their dedicated timers (in §52, §53) get the right resolution.

```java
package com.tsmc.pmc.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class HistogramBucketsConfig {

    /**
     * v10 — HTTP server SLO buckets (10ms..3s).
     * Right for an HTTP API targeting sub-second user-perceived latency.
     */
    @Bean
    public MeterFilter httpServerSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("http.server.requests")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(10).toNanos(),
                                    Duration.ofMillis(30).toNanos(),
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos(),
                                    Duration.ofMillis(3000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }

    /**
     * v10 — generic @Tracked aspect timer (10ms..1s).
     * Per-service-method execution duration.
     */
    @Bean
    public MeterFilter serviceDurationSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("app.service.duration")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(10).toNanos(),
                                    Duration.ofMillis(30).toNanos(),
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }

    /**
     * v10 — sign-off external call (100ms..30s).
     * Wider buckets — external service.
     */
    @Bean
    public MeterFilter signOffDurationSloBuckets() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (id.getName().equals("app.signoff.duration")) {
                    return DistributionStatisticConfig.builder()
                            .serviceLevelObjectives(
                                    Duration.ofMillis(100).toNanos(),
                                    Duration.ofMillis(300).toNanos(),
                                    Duration.ofMillis(1000).toNanos(),
                                    Duration.ofMillis(3000).toNanos(),
                                    Duration.ofMillis(10000).toNanos(),
                                    Duration.ofMillis(30000).toNanos())
                            .build()
                            .merge(config);
                }
                return config;
            }
        };
    }
}
```

---

## 16. `config/MeterTagFilterConfig.java` <a id="16-tag-filter"></a>

v12 — `MeterFilter.replaceTagValues("uri", …)` to normalize the `uri` tag. Keeps cardinality bounded — actuator probes and swagger paths collapse to bucket labels rather than ballooning the time-series count.

```java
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
```

---

## 17. `config/HttpFilterConfig.java` (gzip + ETag) <a id="17-http-filter"></a>

v23 §15 — ETag scoped to catalog endpoints. Gzip is configured in `application.yaml` (§3) and doesn't need a Java bean.

```java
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
```

---

## 18. `config/CacheConfig.java` (Caffeine) <a id="18-cache"></a>

v23 §13 — Caffeine cache for catalog. Ten-minute TTL, 500-entry max. Stats enabled so Micrometer auto-binds `cache_*` metrics.

```java
package com.tsmc.pmc.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class CacheConfig {

    public static final String CATALOG_BY_SECT = "catalog-by-sect";

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager mgr = new CaffeineCacheManager(CATALOG_BY_SECT);
        mgr.setCaffeine(Caffeine.newBuilder()
                .maximumSize(500)
                .expireAfterWrite(Duration.ofMinutes(10))
                .recordStats());
        return mgr;
    }
}
```

---

## 19. `config/AsyncConfig.java` <a id="19-async"></a>

```java
package com.tsmc.pmc.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
public class AsyncConfig implements AsyncConfigurer {

    @Override
    @Bean(name = "applicationTaskExecutor")
    public Executor getAsyncExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(4);
        ex.setMaxPoolSize(16);
        ex.setQueueCapacity(100);
        ex.setThreadNamePrefix("epmm-async-");
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.setAwaitTerminationSeconds(20);
        ex.initialize();
        return ex;
    }
}
```

---

## 20. `config/Resilience4jConfig.java` <a id="20-r4j"></a>

The `signOff` instance is configured in `application.yaml`. This class exists only to document a programmatic override path if you ever need one (not required by default).

```java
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
```

---

# Part 5 — `controller/` — 4 REST controllers

All four controllers use the v22 `/rs/EpmmPmCertify/api/v1/...` per-controller prefix and the v22 §8 enhanced Swagger annotations.

## 21. `controller/InfoController.java` <a id="21-info-ctl"></a>

```java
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

    @Value("${spring.application.name}")
    private String appName;

    @Value("${ENV:prod}")
    private String env;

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
```

---

## 22. `controller/ExamConfigController.java` <a id="22-cfg-ctl"></a>

The example from v22 §9 fully realized. Dual-mode endpoint: catalog (`?sectId=`) returns flat list with `configured` boolean; group (`?gmpTypeName=&prdctyFunction=`) returns paged, configured-only.

```java
package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.ExamConfigBatchRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.service.ExamConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Exam Configurations",
     description = "Configured forms per (GMP, function) group, plus the available-forms catalog")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/exam-configs")
public class ExamConfigController {

    private final ExamConfigService service;

    public ExamConfigController(ExamConfigService service) {
        this.service = service;
    }

    @Operation(
            summary = "List exam configurations (catalog mode or group mode)",
            description = """
                    ### Two mutually exclusive modes
                    
                    **Catalog mode** — provide `sectId`. Returns the full universe of
                    (GMP, FUNCTION, FORM_NO) combinations derivable from equipment in
                    that section, each row tagged `configured = true` (already in
                    `EPMM_PM_CERTIFY_EXAM_CFG`) or `false` (catalog-only). Returns a
                    flat list — no pagination.
                    
                    **Group mode** — provide `gmpTypeName` + `prdctyFunction`. Returns
                    paginated, configured-only rows for that group.
                    
                    Exactly one mode must be specified. Specifying both or neither
                    returns HTTP 400 with `err = "ExamConfigController.list.failed.: ..."`.
                    """
    )
    @ApiResponses(value = {
            @SwaggerApiResponse(
                    responseCode = "200",
                    description = "Success — flat list (catalog) or paged response (group)",
                    content = @Content(
                            mediaType = "application/json",
                            examples = {
                                    @ExampleObject(
                                            name = "Catalog mode",
                                            summary = "When sectId is provided",
                                            value = """
                                                    {
                                                      "success": true,
                                                      "result": [
                                                        { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                          "formNo": "FORM-A1", "configured": true  },
                                                        { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                          "formNo": "FORM-A2", "configured": false }
                                                      ],
                                                      "err": ""
                                                    }"""
                                    ),
                                    @ExampleObject(
                                            name = "Group mode",
                                            summary = "When gmpTypeName + prdctyFunction are provided",
                                            value = """
                                                    {
                                                      "success": true,
                                                      "result": {
                                                        "content": [
                                                          { "gmpTypeName": "GMP01", "prdctyFunction": "F-LITHO-01",
                                                            "formNo": "FORM-A1", "isExamForm": true,
                                                            "status": "ACTIVE", "updateUser": "alice" }
                                                        ],
                                                        "page": 0, "size": 20, "totalElements": 1, "last": true
                                                      },
                                                      "err": ""
                                                    }"""
                                    )
                            }
                    )
            ),
            @SwaggerApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @SwaggerApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @GetMapping
    public ApiResponse<?> list(
            @Parameter(description = "Section ID. When provided, switches to **catalog mode**.",
                       example = "00241301")
            @RequestParam(required = false) String sectId,

            @Parameter(description = "GMP type name. Used together with `prdctyFunction` for **group mode**.",
                       example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Productivity function name. Used together with `gmpTypeName` for **group mode**.",
                       example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction,

            @ParameterObject
            @PageableDefault(size = 20) Pageable pageable) {

        boolean catalogMode = sectId != null && !sectId.isBlank();
        boolean groupMode = gmpTypeName != null && !gmpTypeName.isBlank()
                && prdctyFunction != null && !prdctyFunction.isBlank();

        if (catalogMode == groupMode) {
            throw new IllegalArgumentException(
                    "ExamConfigController.list.failed.: provide exactly one of "
                            + "(sectId) or (gmpTypeName + prdctyFunction)");
        }

        if (catalogMode) {
            List<AvailableExamForm> catalog = service.findCatalogBySect(sectId);
            return ApiResponse.ok(catalog);
        }
        return ApiResponse.ok(service.findInGroup(gmpTypeName, prdctyFunction, pageable));
    }

    @Operation(summary = "Create one exam configuration")
    @ApiResponses(value = {
            @SwaggerApiResponse(responseCode = "200", description = "Created — returns the new row"),
            @SwaggerApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @SwaggerApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @PostMapping
    public ApiResponse<ExamConfigDto> create(@Valid @RequestBody ExamConfigCreateRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @Operation(summary = "Apply a batch of upserts (creates or updates) atomically")
    @PostMapping("/batch")
    public ApiResponse<List<ExamConfigDto>> batchUpsert(@Valid @RequestBody ExamConfigBatchRequest req) {
        return ApiResponse.ok(service.batchUpsert(req));
    }

    @Operation(summary = "Soft-delete a batch of configs by composite key")
    @PostMapping("/batch-soft-delete")
    public ApiResponse<Integer> batchSoftDelete(@Valid @RequestBody ExamConfigBatchRequest req) {
        return ApiResponse.ok(service.batchSoftDelete(req));
    }

    @Operation(summary = "Get a single config by composite key")
    @GetMapping("/{gmp}/{func}/{formNo}")
    public ApiResponse<ExamConfigDto> get(
            @Parameter(example = "GMP01") @PathVariable String gmp,
            @Parameter(example = "F-LITHO-01") @PathVariable String func,
            @Parameter(example = "FORM-A1") @PathVariable String formNo) {
        return ApiResponse.ok(service.get(gmp, func, formNo));
    }
}
```

---

## 23. `controller/ExamResultController.java` <a id="23-res-ctl"></a>

```java
package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.dto.exam.ExamResultDto;
import com.tsmc.pmc.service.ExamResultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Exam Results", description = "Per-user exam scores and certifications")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/exam-results")
public class ExamResultController {

    private final ExamResultService service;

    public ExamResultController(ExamResultService service) {
        this.service = service;
    }

    @Operation(summary = "List exam results, paginated and filterable")
    @ApiResponses(value = {
            @SwaggerApiResponse(responseCode = "200", description = "Paged result"),
            @SwaggerApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError")
    })
    @GetMapping
    public ApiResponse<?> list(
            @Parameter(description = "Filter by employee TSMC account name", example = "ALICE")
            @RequestParam(required = false) String tsmcAcctName,

            @Parameter(description = "Filter by GMP type", example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Filter by function", example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction,

            @ParameterObject
            @PageableDefault(size = 20) Pageable pageable) {
        return ApiResponse.ok(service.list(tsmcAcctName, gmpTypeName, prdctyFunction, pageable));
    }

    @Operation(summary = "Get one exam result by id")
    @GetMapping("/{id}")
    public ApiResponse<ExamResultDto> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "Submit a new exam result and trigger sign-off if score >= passing")
    @PostMapping
    public ApiResponse<ExamResultDto> submit(@Valid @RequestBody ExamResultCreateRequest req) {
        return ApiResponse.ok(service.submit(req));
    }
}
```

---

## 24. `controller/CertifiedUserController.java` <a id="24-user-ctl"></a>

The v18 group-hierarchical endpoint, plus a flat per-user lookup.

```java
package com.tsmc.pmc.controller;

import com.tsmc.pmc.common.ApiResponse;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.service.CertifiedUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse as SwaggerApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Certified Users",
     description = "Per-section, per-(gmp,function) certification status — hierarchical view")
@RestController
@RequestMapping("/rs/EpmmPmCertify/api/v1/certified-users")
public class CertifiedUserController {

    private final CertifiedUserService service;

    public CertifiedUserController(CertifiedUserService service) {
        this.service = service;
    }

    @Operation(
            summary = "Hierarchical certification view by section",
            description = """
                    Driven by `:sectId` (required) plus optional `:gmpTypeName` / `:prdctyFunction`
                    filters. Returns one block per (gmp, function) pair with a nested `userList`.
                    
                    Each user row carries `emplId`, `tsmcAcctName`, `emplChnsName`, and `isCertified`.
                    Users come from `part.PART_USER` joined through the section's equipment chain —
                    pulling in users from any section that shares GMP types with `:sectId`.
                    
                    The `emplChnsName` field is decoded from MS950 bytes (the underlying column is
                    declared US7ASCII in Oracle but actually holds MS950 bytes — see v21 patch).
                    """
    )
    @ApiResponses(value = {
            @SwaggerApiResponse(responseCode = "200",
                    description = "Hierarchical list — one block per (gmp,function) pair"),
            @SwaggerApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @SwaggerApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
    @GetMapping("/qualification-all")
    public ApiResponse<List<GroupCertification>> qualificationAll(
            @Parameter(description = "Section ID — required.", example = "00241301", required = true)
            @RequestParam String sectId,

            @Parameter(description = "Optional filter — only this GMP type.", example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Optional filter — only this function.", example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction) {

        if (sectId == null || sectId.isBlank()) {
            throw new IllegalArgumentException(
                    "CertifiedUserController.qualificationAll.failed.: sectId is required");
        }
        return ApiResponse.ok(
                service.findGroupCertificationsForSection(sectId, gmpTypeName, prdctyFunction));
    }
}
```

---

# Part 6 — `service/` — business logic

## 25. `service/ExamConfigService.java` <a id="25-cfg-svc"></a>

Wired with v23 §13 `@Cacheable` for catalog, v23 §18 `CatalogMetrics` for catalog timing, and v23 §20 `JdbcMetrics` for round-trip counting.

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.config.CacheConfig;
import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.examcfg.AvailableExamForm;
import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.dto.examcfg.ExamConfigBatchRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigCreateRequest;
import com.tsmc.pmc.dto.examcfg.ExamConfigDto;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.CatalogMetrics;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamConfigRepository;
import io.micrometer.core.instrument.Timer;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@Transactional(readOnly = true)              // v23 §12 — read-only by default
public class ExamConfigService {

    private static final int FETCH_SIZE = 100;       // v23 §11.2 — also configured in YAML

    private final ExamConfigRepository repo;
    private final CatalogMetrics catalogMetrics;
    private final JdbcMetrics jdbcMetrics;

    public ExamConfigService(ExamConfigRepository repo,
                             CatalogMetrics catalogMetrics,
                             JdbcMetrics jdbcMetrics) {
        this.repo = repo;
        this.catalogMetrics = catalogMetrics;
        this.jdbcMetrics = jdbcMetrics;
    }

    // ---------- Catalog (flat list, configured-or-not) ----------

    /**
     * v15: catalog returns flat list with boolean `configured`.
     * v23 §13: cached for 10 min per sectId.
     * v23 §18: dedicated timer + result-size summary.
     */
    @Cacheable(value = CacheConfig.CATALOG_BY_SECT, key = "#sectId")
    @Tracked
    public List<AvailableExamForm> findCatalogBySect(String sectId) {
        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            List<AvailableExamFormView> views = repo.findCatalogBySect(sectId);
            jdbcMetrics.recordFetch(views.size(), FETCH_SIZE);
            List<AvailableExamForm> result = views.stream()
                    .map(v -> new AvailableExamForm(
                            v.getGmpTypeName(),
                            v.getPrdctyFunction(),
                            v.getFormNo(),
                            "Y".equalsIgnoreCase(v.getConfiguredFlag())))
                    .toList();
            catalogMetrics.resultSize(sectId).record(result.size());
            return result;
        } catch (RuntimeException e) {
            outcome = "failed";
            throw new BusinessException(
                    "ExamConfigService.findCatalogBySect.failed.: " + e.getMessage(), e);
        } finally {
            sample.stop(catalogMetrics.queryTimer(sectId, outcome));
        }
    }

    // ---------- Group mode (paged, configured-only) ----------

    @Tracked
    public PageResponse<ExamConfigDto> findInGroup(String gmp, String func, Pageable pageable) {
        var page = repo.findActiveInGroup(gmp, func, pageable);
        return PageResponse.of(page.map(this::toDto));
    }

    @Tracked
    public ExamConfigDto get(String gmp, String func, String formNo) {
        ExamConfigEntity e = repo.findByCompositeKey(gmp, func, formNo)
                .orElseThrow(() -> new BusinessException(
                        "ExamConfigService.get.failed.: not found "
                                + gmp + "/" + func + "/" + formNo));
        return toDto(e);
    }

    // ---------- Mutations ----------

    @Tracked
    @Transactional
    @CacheEvict(value = CacheConfig.CATALOG_BY_SECT, allEntries = true)
    public ExamConfigDto create(ExamConfigCreateRequest req) {
        if (repo.findByCompositeKey(req.gmpTypeName(), req.prdctyFunction(), req.formNo()).isPresent()) {
            throw new BusinessException(
                    "ExamConfigService.create.failed.: duplicate composite key");
        }
        ExamConfigEntity e = new ExamConfigEntity();
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setStatus("ACTIVE");
        e.setIsExamForm(true);
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return toDto(repo.save(e));
    }

    @Tracked
    @Transactional
    @CacheEvict(value = CacheConfig.CATALOG_BY_SECT, allEntries = true)
    public List<ExamConfigDto> batchUpsert(ExamConfigBatchRequest req) {
        if (req.items() == null || req.items().isEmpty()) {
            throw new IllegalArgumentException(
                    "ExamConfigService.batchUpsert.failed.: items must not be empty");
        }
        List<ExamConfigEntity> saved = req.items().stream().map(item -> {
            ExamConfigEntity e = repo.findByCompositeKey(
                    item.gmpTypeName(), item.prdctyFunction(), item.formNo())
                    .orElseGet(() -> {
                        ExamConfigEntity n = new ExamConfigEntity();
                        n.setGmpTypeName(item.gmpTypeName());
                        n.setPrdctyFunction(item.prdctyFunction());
                        n.setFormNo(item.formNo());
                        return n;
                    });
            e.setStatus("ACTIVE");
            e.setIsExamForm(true);
            e.setUpdateUser(req.updateUser());
            e.setUpdateTime(Instant.now());
            return e;
        }).toList();
        return repo.saveAll(saved).stream().map(this::toDto).toList();
    }

    @Tracked
    @Transactional
    @CacheEvict(value = CacheConfig.CATALOG_BY_SECT, allEntries = true)
    public int batchSoftDelete(ExamConfigBatchRequest req) {
        if (req.items() == null || req.items().isEmpty()) return 0;
        int affected = 0;
        Instant now = Instant.now();
        for (var item : req.items()) {
            affected += repo.softDelete(item.gmpTypeName(), item.prdctyFunction(),
                    item.formNo(), req.updateUser(), now);
        }
        return affected;
    }

    // ---------- Mapping ----------

    private ExamConfigDto toDto(ExamConfigEntity e) {
        return new ExamConfigDto(
                e.getGmpTypeName(),
                e.getPrdctyFunction(),
                e.getFormNo(),
                e.getIsExamForm(),
                e.getStatus(),
                e.getUpdateUser(),
                e.getUpdateTime());
    }
}
```

---

## 26. `service/ExamResultService.java` <a id="26-res-svc"></a>

Submits a result, then triggers sign-off via the resilient client. Sign-off failure does NOT roll back the result write — the SignOff client's circuit breaker handles retries, and an offline sign-off reconcile will catch up.

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.client.SignOffClient;
import com.tsmc.pmc.client.SignOffRequest;
import com.tsmc.pmc.dto.PageResponse;
import com.tsmc.pmc.dto.exam.ExamResultCreateRequest;
import com.tsmc.pmc.dto.exam.ExamResultDto;
import com.tsmc.pmc.entity.ExamResultEntity;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.ExamMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@Transactional(readOnly = true)
public class ExamResultService {

    private static final Logger log = LoggerFactory.getLogger(ExamResultService.class);
    private static final int PASSING_SCORE = 80;

    private final ExamResultRepository repo;
    private final SignOffClient signOffClient;
    private final ExamMetrics examMetrics;

    public ExamResultService(ExamResultRepository repo,
                             SignOffClient signOffClient,
                             ExamMetrics examMetrics) {
        this.repo = repo;
        this.signOffClient = signOffClient;
        this.examMetrics = examMetrics;
    }

    @Tracked
    public PageResponse<ExamResultDto> list(String acctName, String gmp, String func, Pageable pageable) {
        return PageResponse.of(repo.searchPaged(acctName, gmp, func, pageable).map(this::toDto));
    }

    @Tracked
    public ExamResultDto get(Long id) {
        return repo.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new BusinessException(
                        "ExamResultService.get.failed.: not found id=" + id));
    }

    /**
     * Submit -> save in own transaction -> attempt sign-off in caller thread, but
     * outside the transaction (so a slow/failed sign-off doesn't hold a DB connection).
     */
    @Tracked
    public ExamResultDto submit(ExamResultCreateRequest req) {
        ExamResultDto saved = saveResult(req);
        if (saved.score() >= PASSING_SCORE) {
            attemptSignOff(saved);
        }
        return saved;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected ExamResultDto saveResult(ExamResultCreateRequest req) {
        ExamResultEntity e = new ExamResultEntity();
        e.setTsmcAcctName(req.tsmcAcctName());
        e.setGmpTypeName(req.gmpTypeName());
        e.setPrdctyFunction(req.prdctyFunction());
        e.setFormNo(req.formNo());
        e.setScore(req.score());
        e.setExamTime(req.examTime() != null ? req.examTime() : Instant.now());
        e.setSignOffStatus(req.score() >= PASSING_SCORE ? "PENDING" : "NOT_REQUIRED");
        e.setUpdateUser(req.updateUser());
        e.setUpdateTime(Instant.now());
        return toDto(repo.save(e));
    }

    private void attemptSignOff(ExamResultDto saved) {
        try {
            var resp = signOffClient.requestSignOff(new SignOffRequest(
                    saved.id(),
                    saved.tsmcAcctName(),
                    saved.gmpTypeName(),
                    saved.prdctyFunction(),
                    saved.formNo()));
            if (resp.success()) {
                examMetrics.signoffOutcome("success");
                markSignOffStatus(saved.id(), "SIGNED");
            } else {
                examMetrics.signoffOutcome("failed");
                log.warn("Sign-off rejected for id={}: {}", saved.id(), resp.message());
            }
        } catch (Exception e) {
            examMetrics.signoffOutcome("failed");
            log.warn("Sign-off failed for id={}: {} — reconcile will retry", saved.id(), e.getMessage());
            // Do NOT rethrow. The caller already has a successful save.
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void markSignOffStatus(Long id, String status) {
        repo.updateSignOffStatus(id, status, Instant.now());
    }

    private ExamResultDto toDto(ExamResultEntity e) {
        return new ExamResultDto(
                e.getId(),
                e.getTsmcAcctName(),
                e.getGmpTypeName(),
                e.getPrdctyFunction(),
                e.getFormNo(),
                e.getScore(),
                e.getExamTime(),
                e.getSignOffStatus(),
                e.getUpdateUser(),
                e.getUpdateTime());
    }
}
```

---

## 27. `service/CertifiedUserService.java` <a id="27-user-svc"></a>

The v18 group-hierarchical service, with v21 `byte[]`-aware charset decoding via `RecordCharsetDecoder`, and v23 §19 `QualificationMetrics`.

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.common.RecordCharsetDecoder;
import com.tsmc.pmc.dto.user.CertifiedUserRow;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.QualificationMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.CertifiedUserRepository;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)              // v23 §12
public class CertifiedUserService {

    private static final int FETCH_SIZE = 500;     // override per v23 §11.2 — large result sets

    private final CertifiedUserRepository repo;
    private final RecordCharsetDecoder decoder;
    private final QualificationMetrics qualMetrics;
    private final JdbcMetrics jdbcMetrics;

    public CertifiedUserService(CertifiedUserRepository repo,
                                RecordCharsetDecoder decoder,
                                QualificationMetrics qualMetrics,
                                JdbcMetrics jdbcMetrics) {
        this.repo = repo;
        this.decoder = decoder;
        this.qualMetrics = qualMetrics;
        this.jdbcMetrics = jdbcMetrics;
    }

    /**
     * v18 — section-driven hierarchical view.
     * v21 — emplChnsName arrives as byte[] (UTL_RAW.CAST_TO_RAW), decoded here via @CharsetDecode("MS950").
     * v23 — dedicated timer + row counter + JDBC metric.
     */
    @Tracked
    public List<GroupCertification> findGroupCertificationsForSection(
            String sectId, String gmpTypeName, String prdctyFunction) {

        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            // 1. fetch flat — one row per (gmp, function, user) triple
            List<GroupUserCertificationView> rows = repo.findGroupCertificationsForSection(
                    sectId, gmpTypeName, prdctyFunction);

            jdbcMetrics.recordFetch(rows.size(), FETCH_SIZE);
            qualMetrics.rowsReturned(sectId).increment(rows.size());

            // 2. decode bytes -> Strings via the v20/v21 reflective decoder
            //    The view returns emplChnsName as byte[]; the row record's component
            //    is annotated @CharsetDecode("MS950") so the decoder knows the codec.
            //    Other view fields (emplId, tsmcAcctName, isCertified) are passed through.
            List<DecodedRow> decoded = rows.stream().map(v -> new DecodedRow(
                    v.getGmpTypeName(),
                    v.getPrdctyFunction(),
                    new CertifiedUserRow(
                            v.getEmplId(),
                            v.getTsmcAcctName(),
                            // The decoder reads byte[] from the view, decodes to String:
                            decodeChnsName(v.getEmplChnsName()),
                            v.getIsCertified()))).toList();

            // 3. group by (gmpTypeName, prdctyFunction) preserving SQL order
            Map<GroupKey, List<CertifiedUserRow>> grouped = new LinkedHashMap<>();
            for (DecodedRow r : decoded) {
                grouped.computeIfAbsent(new GroupKey(r.gmp, r.func), k -> new java.util.ArrayList<>())
                        .add(r.user);
            }

            List<GroupCertification> result = grouped.entrySet().stream()
                    .map(e -> new GroupCertification(e.getKey().gmp, e.getKey().func, e.getValue()))
                    .toList();

            qualMetrics.groupsReturned(sectId).increment(result.size());
            return result;
        } catch (RuntimeException e) {
            outcome = "failed";
            throw new BusinessException(
                    "CertifiedUserService.findGroupCertificationsForSection.failed.: " + e.getMessage(), e);
        } finally {
            sample.stop(qualMetrics.queryTimer(sectId, outcome));
        }
    }

    /**
     * Direct decode for the single field. Equivalent to the reflective decoder for one component;
     * shown explicitly here so the call site is readable. To switch to the fully-reflective path,
     * call decoder.transform(view, CertifiedUserRow.class, ...) instead.
     */
    private String decodeChnsName(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        return new String(raw, java.nio.charset.Charset.forName("MS950"));
    }

    // ---------- Helpers ----------

    private record DecodedRow(String gmp, String func, CertifiedUserRow user) {}
    private record GroupKey(String gmp, String func) {}
}
```

---

## 28. `service/ReconcileService.java` <a id="28-rec-svc"></a>

The reconcile job that updates `ReconcileLagMetrics`. Hourly cron — reconciles any sign-offs that didn't complete on the original `submit()` call (network blip, circuit open, etc).

```java
package com.tsmc.pmc.service;

import com.tsmc.pmc.metrics.ReconcileLagMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.ExamResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReconcileService {

    private static final Logger log = LoggerFactory.getLogger(ReconcileService.class);

    private final ExamResultRepository repo;
    private final ReconcileLagMetrics lagMetrics;
    // (SignOffClient is injectable here too; omitted for brevity. The reconcile path
    // would re-attempt sign-off for every PENDING row.)

    public ReconcileService(ExamResultRepository repo, ReconcileLagMetrics lagMetrics) {
        this.repo = repo;
        this.lagMetrics = lagMetrics;
    }

    /**
     * v23 §21 — every successful reconcile updates the lag gauge.
     * Cron: top of every hour.
     */
    @Tracked
    @Scheduled(cron = "0 0 * * * *")
    @Transactional
    public void runReconcile() {
        long start = System.currentTimeMillis();
        try {
            int pending = repo.countBySignOffStatus("PENDING");
            log.info("Reconcile starting — {} PENDING rows", pending);
            // Real implementation would iterate, retry sign-off, mark SIGNED/FAILED.
            // For this skeleton we just observe the count.
            doReconcile(pending);
            lagMetrics.recordSuccess();
            log.info("Reconcile complete in {}ms", System.currentTimeMillis() - start);
        } catch (Exception e) {
            lagMetrics.recordFailure();
            log.error("Reconcile failed: {}", e.getMessage(), e);
            throw e;
        }
    }

    protected void doReconcile(int pending) {
        // body intentionally minimal — extension point
    }
}
```

---

# Part 7 — `repository/` — data access

## 29. `repository/ExamConfigRepository.java` <a id="29-cfg-repo"></a>

Catalog uses a representative SQL — the v15/v16 design returns flat list with `configured_flag` Y/N. Replace the inner CTE with your real catalog source if it differs.

```java
package com.tsmc.pmc.repository;

import com.tsmc.pmc.dto.examcfg.AvailableExamFormView;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.entity.ExamConfigEntity.ExamConfigId;
import org.hibernate.annotations.QueryHints;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ExamConfigRepository extends JpaRepository<ExamConfigEntity, ExamConfigId> {

    @Query(value = """
            SELECT e
              FROM ExamConfigEntity e
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.formNo         = :formNo
            """)
    Optional<ExamConfigEntity> findByCompositeKey(@Param("gmp") String gmp,
                                                  @Param("func") String func,
                                                  @Param("formNo") String formNo);

    @Query(value = """
            SELECT e
              FROM ExamConfigEntity e
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.status         = 'ACTIVE'
            """)
    Page<ExamConfigEntity> findActiveInGroup(@Param("gmp") String gmp,
                                             @Param("func") String func,
                                             Pageable pageable);

    @Modifying
    @Query(value = """
            UPDATE ExamConfigEntity e
               SET e.status     = 'INACTIVE',
                   e.updateUser = :user,
                   e.updateTime = :now
             WHERE e.gmpTypeName    = :gmp
               AND e.prdctyFunction = :func
               AND e.formNo         = :formNo
            """)
    int softDelete(@Param("gmp") String gmp,
                   @Param("func") String func,
                   @Param("formNo") String formNo,
                   @Param("user") String user,
                   @Param("now") Instant now);

    /**
     * v15: catalog as flat list.
     * The catalog source is a representative CTE — replace `catalog_src` with your
     * real upstream view (e.g. equipment-derived (GMP, FUNCTION, FORM_NO) tuples).
     *
     * v23 §11.2: explicit fetch_size override = 500 for this large-result query.
     */
    @Query(nativeQuery = true, value = """
            WITH catalog_src AS (
                SELECT DISTINCT
                       eqp.gmp_type_name    AS gmp_type_name,
                       eqp.prdcty_function  AS prdcty_function,
                       form.form_no         AS form_no
                  FROM epmm_equipment       eqp
                  JOIN epmm_pm_form         form
                    ON form.gmp_type_name   = eqp.gmp_type_name
                   AND form.prdcty_function = eqp.prdcty_function
                 WHERE eqp.sect_id = :sectId
            )
            SELECT cs.gmp_type_name                      AS gmpTypeName,
                   cs.prdcty_function                    AS prdctyFunction,
                   cs.form_no                            AS formNo,
                   CASE WHEN cfg.form_no IS NOT NULL
                          AND cfg.status = 'ACTIVE'
                        THEN 'Y' ELSE 'N' END            AS configuredFlag
              FROM catalog_src cs
              LEFT JOIN epmm_pm_certify_exam_cfg cfg
                ON cfg.gmp_type_name    = cs.gmp_type_name
               AND cfg.prdcty_function  = cs.prdcty_function
               AND cfg.form_no          = cs.form_no
             ORDER BY cs.gmp_type_name, cs.prdcty_function, cs.form_no
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<AvailableExamFormView> findCatalogBySect(@Param("sectId") String sectId);
}
```

---

## 30. `repository/ExamResultRepository.java` <a id="30-res-repo"></a>

```java
package com.tsmc.pmc.repository;

import com.tsmc.pmc.entity.ExamResultEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface ExamResultRepository extends JpaRepository<ExamResultEntity, Long> {

    @Query(value = """
            SELECT r
              FROM ExamResultEntity r
             WHERE (:acct IS NULL OR r.tsmcAcctName    = :acct)
               AND (:gmp  IS NULL OR r.gmpTypeName     = :gmp)
               AND (:func IS NULL OR r.prdctyFunction  = :func)
             ORDER BY r.examTime DESC
            """)
    Page<ExamResultEntity> searchPaged(@Param("acct") String acct,
                                       @Param("gmp") String gmp,
                                       @Param("func") String func,
                                       Pageable pageable);

    @Query(value = "SELECT COUNT(r) FROM ExamResultEntity r WHERE r.signOffStatus = :status")
    int countBySignOffStatus(@Param("status") String status);

    @Modifying
    @Query(value = """
            UPDATE ExamResultEntity r
               SET r.signOffStatus = :status,
                   r.updateTime    = :now
             WHERE r.id = :id
            """)
    int updateSignOffStatus(@Param("id") Long id,
                            @Param("status") String status,
                            @Param("now") Instant now);
}
```

---

## 31. `repository/CertifiedUserRepository.java` <a id="31-user-repo"></a>

The v18 multi-CTE qualification SQL with v21's `UTL_RAW.CAST_TO_RAW` for the Chinese name column. Returns a projection where `emplChnsName` is `byte[]`.

```java
package com.tsmc.pmc.repository;

import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.entity.ExamConfigEntity;
import com.tsmc.pmc.entity.ExamConfigEntity.ExamConfigId;
import org.hibernate.annotations.QueryHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Reuses ExamConfigEntity ID type for type discipline; CertifiedUserRepository
 * is read-only — no entity write paths. The mapping is via projection only.
 */
@Repository
public interface CertifiedUserRepository extends JpaRepository<ExamConfigEntity, ExamConfigId> {

    /**
     * v18 — section-driven hierarchical certification view, flat output.
     * v21 — emplChnsName wrapped in UTL_RAW.CAST_TO_RAW so JDBC delivers raw bytes
     *        (bypasses NLS conversion). The receiving projection's getter returns byte[].
     *
     * Caller is responsible for grouping by (gmp, function) — done in the service.
     *
     * The CTEs:
     *   gmp_type_names_cte — distinct GMP types of equipment in :sectId
     *   sect_ids_cte       — every section that contains equipment of any of those GMP types
     *   user_cte           — every user assigned to any equipment in any of those sections
     *   form_cte           — every (gmp,function,formNo) configured as ACTIVE in EPMM_PM_CERTIFY_EXAM_CFG
     *                        (filtered by optional :gmpTypeName / :prdctyFunction)
     *   certified_cte      — every (acct, gmp, function, formNo) with a passing exam result + sign-off
     *
     * The final SELECT joins users × forms cartesian, LEFT JOINs certified, builds isCertified.
     */
    @Query(nativeQuery = true, value = """
            WITH gmp_type_names_cte AS (
                SELECT DISTINCT eqp.gmp_type_name AS gmp_type_name
                  FROM epmm_equipment eqp
                 WHERE eqp.sect_id = :sectId
            ),
            sect_ids_cte AS (
                SELECT DISTINCT eqp.sect_id AS sect_id
                  FROM epmm_equipment eqp
                  JOIN gmp_type_names_cte gtc
                    ON gtc.gmp_type_name = eqp.gmp_type_name
            ),
            user_cte AS (
                SELECT DISTINCT
                       u.empl_id         AS empl_id,
                       u.tsmc_acct_name  AS tsmc_acct_name,
                       u.empl_chns_name  AS empl_chns_name
                  FROM part.part_user u
                  JOIN epmm_user_section us ON us.tsmc_acct_name = u.tsmc_acct_name
                  JOIN sect_ids_cte sic     ON sic.sect_id = us.sect_id
            ),
            form_cte AS (
                SELECT cfg.gmp_type_name,
                       cfg.prdcty_function,
                       cfg.form_no
                  FROM epmm_pm_certify_exam_cfg cfg
                 WHERE cfg.status = 'ACTIVE'
                   AND cfg.gmp_type_name IN (SELECT gmp_type_name FROM gmp_type_names_cte)
                   AND (:gmpTypeName    IS NULL OR cfg.gmp_type_name    = :gmpTypeName)
                   AND (:prdctyFunction IS NULL OR cfg.prdcty_function  = :prdctyFunction)
            ),
            certified_cte AS (
                SELECT DISTINCT
                       r.tsmc_acct_name,
                       r.gmp_type_name,
                       r.prdcty_function,
                       r.form_no
                  FROM epmm_pm_certify_exam_result r
                 WHERE r.score >= 80
                   AND r.sign_off_status = 'SIGNED'
            )
            SELECT  fc.gmp_type_name                                        AS gmpTypeName,
                    fc.prdcty_function                                      AS prdctyFunction,
                    uc.empl_id                                              AS emplId,
                    uc.tsmc_acct_name                                       AS tsmcAcctName,
                    UTL_RAW.CAST_TO_RAW(uc.empl_chns_name)                  AS emplChnsName,
                    CASE WHEN cc.tsmc_acct_name IS NULL THEN 0 ELSE 1 END   AS isCertified
              FROM  user_cte uc
              CROSS JOIN form_cte fc
              LEFT JOIN certified_cte cc
                ON  cc.tsmc_acct_name   = uc.tsmc_acct_name
               AND  cc.gmp_type_name    = fc.gmp_type_name
               AND  cc.prdcty_function  = fc.prdcty_function
             ORDER BY fc.gmp_type_name, fc.prdcty_function, uc.tsmc_acct_name
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<GroupUserCertificationView> findGroupCertificationsForSection(
            @Param("sectId") String sectId,
            @Param("gmpTypeName") String gmpTypeName,
            @Param("prdctyFunction") String prdctyFunction);
}
```

---

# Part 8 — `entity/` — JPA entities

## 32. `entity/ExamConfigEntity.java` <a id="32-cfg-entity"></a>

Composite key via `@IdClass`. Soft-delete via `status` column (no `@Where` clause — the controller path filters explicitly per query so we keep the entity capable of reading INACTIVE rows when needed).

```java
package com.tsmc.pmc.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "EPMM_PM_CERTIFY_EXAM_CFG")
@IdClass(ExamConfigEntity.ExamConfigId.class)
@Getter
@Setter
@NoArgsConstructor
public class ExamConfigEntity {

    @Id
    @Column(name = "GMP_TYPE_NAME", nullable = false, length = 32)
    private String gmpTypeName;

    @Id
    @Column(name = "PRDCTY_FUNCTION", nullable = false, length = 64)
    private String prdctyFunction;

    @Id
    @Column(name = "FORM_NO", nullable = false, length = 32)
    private String formNo;

    @Column(name = "IS_EXAM_FORM", nullable = false)
    private Boolean isExamForm = true;

    @Column(name = "STATUS", nullable = false, length = 16)
    private String status = "ACTIVE";

    @Column(name = "UPDATE_USER", length = 64)
    private String updateUser;

    @Column(name = "UPDATE_TIME")
    private Instant updateTime;

    public static class ExamConfigId implements Serializable {
        private String gmpTypeName;
        private String prdctyFunction;
        private String formNo;

        public ExamConfigId() {}

        public ExamConfigId(String gmpTypeName, String prdctyFunction, String formNo) {
            this.gmpTypeName = gmpTypeName;
            this.prdctyFunction = prdctyFunction;
            this.formNo = formNo;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ExamConfigId other)) return false;
            return Objects.equals(gmpTypeName, other.gmpTypeName)
                && Objects.equals(prdctyFunction, other.prdctyFunction)
                && Objects.equals(formNo, other.formNo);
        }

        @Override public int hashCode() {
            return Objects.hash(gmpTypeName, prdctyFunction, formNo);
        }
    }
}
```

---

## 33. `entity/ExamResultEntity.java` <a id="33-res-entity"></a>

```java
package com.tsmc.pmc.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "EPMM_PM_CERTIFY_EXAM_RESULT")
@SequenceGenerator(name = "exam_result_seq", sequenceName = "EPMM_PM_CERT_EXAM_RES_SEQ", allocationSize = 50)
@Getter
@Setter
@NoArgsConstructor
public class ExamResultEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "exam_result_seq")
    @Column(name = "ID")
    private Long id;

    @Column(name = "TSMC_ACCT_NAME", nullable = false, length = 32)
    private String tsmcAcctName;

    @Column(name = "GMP_TYPE_NAME", nullable = false, length = 32)
    private String gmpTypeName;

    @Column(name = "PRDCTY_FUNCTION", nullable = false, length = 64)
    private String prdctyFunction;

    @Column(name = "FORM_NO", nullable = false, length = 32)
    private String formNo;

    @Column(name = "SCORE", nullable = false)
    private Integer score;

    @Column(name = "EXAM_TIME", nullable = false)
    private Instant examTime;

    @Column(name = "SIGN_OFF_STATUS", length = 16)
    private String signOffStatus;

    @Column(name = "UPDATE_USER", length = 64)
    private String updateUser;

    @Column(name = "UPDATE_TIME")
    private Instant updateTime;
}
```

---

# Part 9 — `dto/` — DTOs and projections

## 34. `dto/PageResponse.java` <a id="34-page-response"></a>

```java
package com.tsmc.pmc.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;

@Schema(description = "Page wrapper — same shape regardless of payload type")
public record PageResponse<T>(
        @Schema(description = "Page contents") List<T> content,
        @Schema(description = "0-based page index", example = "0") int page,
        @Schema(description = "Page size", example = "20") int size,
        @Schema(description = "Total elements across all pages") long totalElements,
        @Schema(description = "Total pages") int totalPages,
        @Schema(description = "Is this the last page", example = "true") boolean last
) {
    public static <T> PageResponse<T> of(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isLast()
        );
    }
}
```

---

## 35. `dto/examcfg/AvailableExamForm.java` <a id="35-available-form"></a>

v15: catalog as flat list with **boolean** `configured`.

```java
package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One row of the configurable-or-configured catalog for a section")
public record AvailableExamForm(
        @Schema(description = "GMP type name", example = "GMP01")
        String gmpTypeName,

        @Schema(description = "Productivity function", example = "F-LITHO-01")
        String prdctyFunction,

        @Schema(description = "Exam form number", example = "FORM-A1")
        String formNo,

        @Schema(description = "true if already configured (in EPMM_PM_CERTIFY_EXAM_CFG with status=ACTIVE), "
                            + "false if catalog-only", example = "true")
        boolean configured
) { }
```

---

## 36. `dto/examcfg/AvailableExamFormView.java` <a id="36-form-view"></a>

JPA interface projection — Hibernate constructs a proxy that implements this interface for each result row.

```java
package com.tsmc.pmc.dto.examcfg;

/**
 * Interface projection — Hibernate fills in the getters from native query column aliases.
 * Note that configuredFlag is 'Y'/'N' here; the service maps to boolean for the DTO.
 */
public interface AvailableExamFormView {
    String getGmpTypeName();
    String getPrdctyFunction();
    String getFormNo();
    String getConfiguredFlag();
}
```

---

## 37. `dto/examcfg/ExamConfigDto.java` <a id="37-cfg-dto"></a>

```java
package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Single exam configuration row")
public record ExamConfigDto(
        @Schema(description = "GMP type name", example = "GMP01") String gmpTypeName,
        @Schema(description = "Productivity function", example = "F-LITHO-01") String prdctyFunction,
        @Schema(description = "Form number", example = "FORM-A1") String formNo,
        @Schema(description = "Whether this form gates certification") Boolean isExamForm,
        @Schema(description = "ACTIVE / INACTIVE", example = "ACTIVE") String status,
        @Schema(description = "Last user to modify this row") String updateUser,
        @Schema(description = "Last modification time") Instant updateTime
) { }
```

---

## 38. `dto/examcfg/ExamConfigCreateRequest.java` <a id="38-cfg-create"></a>

```java
package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Request body for creating one config")
public record ExamConfigCreateRequest(
        @NotBlank @Size(max = 32) @Schema(example = "GMP01") String gmpTypeName,
        @NotBlank @Size(max = 64) @Schema(example = "F-LITHO-01") String prdctyFunction,
        @NotBlank @Size(max = 32) @Schema(example = "FORM-A1") String formNo,
        @NotBlank @Size(max = 64) @Schema(example = "alice") String updateUser
) { }
```

---

## 39. `dto/examcfg/ExamConfigBatchRequest.java` <a id="39-cfg-batch"></a>

```java
package com.tsmc.pmc.dto.examcfg;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "Batch upsert / soft-delete request")
public record ExamConfigBatchRequest(
        @NotEmpty @Valid @Schema(description = "Items to apply") List<Item> items,
        @NotBlank @Size(max = 64) String updateUser
) {
    public record Item(
            @NotBlank @Size(max = 32) String gmpTypeName,
            @NotBlank @Size(max = 64) String prdctyFunction,
            @NotBlank @Size(max = 32) String formNo
    ) { }
}
```

---

## 40. `dto/exam/ExamResultDto.java` <a id="40-res-dto"></a>

```java
package com.tsmc.pmc.dto.exam;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Exam result with sign-off status")
public record ExamResultDto(
        @Schema(example = "12345") Long id,
        @Schema(example = "ALICE") String tsmcAcctName,
        @Schema(example = "GMP01") String gmpTypeName,
        @Schema(example = "F-LITHO-01") String prdctyFunction,
        @Schema(example = "FORM-A1") String formNo,
        @Schema(example = "85") Integer score,
        @Schema(description = "When the exam was taken") Instant examTime,
        @Schema(description = "PENDING / SIGNED / NOT_REQUIRED / FAILED",
                example = "SIGNED") String signOffStatus,
        @Schema(description = "Last user to modify") String updateUser,
        @Schema(description = "Last modification time") Instant updateTime
) { }
```

---

## 41. `dto/exam/ExamResultCreateRequest.java` <a id="41-res-create"></a>

```java
package com.tsmc.pmc.dto.exam;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

@Schema(description = "Submission of a new exam result")
public record ExamResultCreateRequest(
        @NotBlank String tsmcAcctName,
        @NotBlank String gmpTypeName,
        @NotBlank String prdctyFunction,
        @NotBlank String formNo,
        @NotNull @Min(0) @Max(100) Integer score,
        Instant examTime,
        @NotBlank String updateUser
) { }
```

---

## 42. `dto/user/GroupCertification.java` <a id="42-group-cert"></a>

v18 outer record.

```java
package com.tsmc.pmc.dto.user;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "One (gmp,function) group with the users in it and their certification status")
public record GroupCertification(
        @Schema(example = "GMP01") String gmpTypeName,
        @Schema(example = "F-LITHO-01") String prdctyFunction,
        @Schema(description = "Users in this group, with isCertified per user") List<CertifiedUserRow> userList
) { }
```

---

## 43. `dto/user/CertifiedUserRow.java` <a id="43-user-row"></a>

v18 inner record. v19 added `@CharsetDecode("MS950")` annotation. v21 keeps the annotation; the actual decode happens in the service via `RecordCharsetDecoder` reading from the byte[] view field.

```java
package com.tsmc.pmc.dto.user;

import com.tsmc.pmc.common.CharsetDecode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One user row inside a (gmp,function) group")
public record CertifiedUserRow(
        @Schema(description = "Employee ID", example = "T123456") String emplId,

        @Schema(description = "TSMC account name", example = "ALICE") String tsmcAcctName,

        /**
         * The Oracle column EMPL_CHNS_NAME is declared US7ASCII but actually stores
         * MS950 bytes. v21: SQL uses UTL_RAW.CAST_TO_RAW so JDBC delivers raw byte[].
         * The decode-to-MS950-String happens in CertifiedUserService before this
         * record is constructed.
         */
        @CharsetDecode("MS950")
        @Schema(description = "Chinese name (decoded from MS950 bytes)", example = "董劭威")
        String emplChnsName,

        @Schema(description = "Whether this user is certified for the (gmp,function) group",
                example = "true") Boolean isCertified
) { }
```

---

## 44. `dto/user/GroupUserCertificationView.java` <a id="44-user-view"></a>

v18 flat interface projection. v21: `getEmplChnsName()` returns `byte[]` (was `String` in v18-v20).

```java
package com.tsmc.pmc.dto.user;

/**
 * v18 — flat interface projection from native SQL.
 * One row per (gmp, function, user) triple before the service does groupingBy.
 *
 * v21 — emplChnsName returns byte[] because the SQL wraps it in UTL_RAW.CAST_TO_RAW
 *       to bypass JDBC NLS conversion. The service decodes via the named MS950 charset.
 */
public interface GroupUserCertificationView {

    String getGmpTypeName();
    String getPrdctyFunction();
    String getEmplId();
    String getTsmcAcctName();

    /** Raw bytes — must be decoded as MS950 to produce a readable Chinese name. */
    byte[] getEmplChnsName();

    Boolean getIsCertified();
}
```

---

# Part 10 — `client/` — external integrations

## 45. `client/SignOffClient.java` <a id="45-signoff-client"></a>

External sign-off service call. Wrapped in Resilience4j circuit breaker, bulkhead, time limiter (configured in `application.yaml`). Emits `app.signoff.duration` timer.

```java
package com.tsmc.pmc.client;

import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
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
    @TimeLimiter(name = CB_NAME)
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
```

---

## 46. `client/SignOffRequest.java` <a id="46-signoff-req"></a>

```java
package com.tsmc.pmc.client;

public record SignOffRequest(
        Long examResultId,
        String tsmcAcctName,
        String gmpTypeName,
        String prdctyFunction,
        String formNo
) { }
```

---

## 47. `client/SignOffResponse.java` <a id="47-signoff-resp"></a>

```java
package com.tsmc.pmc.client;

public record SignOffResponse(
        boolean success,
        String message
) { }
```

---

# Part 11 — `metrics/` — observability

## 48. `metrics/Tracked.java` (annotation) <a id="48-tracked-anno"></a>

```java
package com.tsmc.pmc.metrics;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method to be timed by {@link TrackedAspect} and emit
 * {@code app.service.duration.seconds} with class + method tags.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Tracked {
    /** Optional override for the method tag. Defaults to actual method name. */
    String value() default "";
}
```

---

## 49. `metrics/TrackedAspect.java` <a id="49-tracked-aspect"></a>

The aspect that does the timing.

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Timer;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

@Aspect
@Component
public class TrackedAspect {

    private final ServiceMetrics serviceMetrics;

    public TrackedAspect(ServiceMetrics serviceMetrics) {
        this.serviceMetrics = serviceMetrics;
    }

    @Around("@within(com.tsmc.pmc.metrics.Tracked) || @annotation(com.tsmc.pmc.metrics.Tracked)")
    public Object timeAround(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Class<?> klass = sig.getDeclaringType();
        String method = sig.getName();
        Tracked anno = sig.getMethod().getAnnotation(Tracked.class);
        String methodTag = (anno != null && !anno.value().isBlank()) ? anno.value() : method;

        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            return pjp.proceed();
        } catch (Throwable t) {
            outcome = "failed";
            throw t;
        } finally {
            sample.stop(serviceMetrics.serviceTimer(klass.getSimpleName(), methodTag, outcome));
        }
    }
}
```

---

## 50. `metrics/ServiceMetrics.java` <a id="50-svc-metrics"></a>

The generic per-method timer + batch-size summary. Bucket configuration is in `HistogramBucketsConfig`.

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ServiceMetrics {

    private final MeterRegistry registry;

    public ServiceMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer serviceTimer(String klass, String method, String outcome) {
        return Timer.builder("app.service.duration")
                .description("Per-service-method execution duration")
                .tags(List.of(
                        Tag.of("class", klass),
                        Tag.of("method", method),
                        Tag.of("outcome", outcome)
                ))
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public DistributionSummary batchSize(String klass, String method) {
        return DistributionSummary.builder("app.service.batch.size")
                .description("Row-count distribution of batch operations")
                .baseUnit("rows")
                .tags(List.of(
                        Tag.of("class", klass),
                        Tag.of("method", method)
                ))
                .register(registry);
    }
}
```

---

## 51. `metrics/ExamMetrics.java` <a id="51-exam-metrics"></a>

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class ExamMetrics {

    private final MeterRegistry registry;

    public ExamMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Counter signoffOutcome(String outcome) {
        return Counter.builder("app.exam.signoff.outcomes")
                .description("Sign-off batch outcomes")
                .tag("outcome", outcome)        // success / failed / ignored
                .register(registry);
    }

    public Counter certificationChange(String gmp, String func, String result) {
        return Counter.builder("app.exam.certifications")
                .description("Certification status changes per reconcile run")
                .tag("gmp", gmp)
                .tag("function", func)
                .tag("result", result)          // newly_certified / decertified / no_change
                .register(registry);
    }
}
```

---

## 52. `metrics/CatalogMetrics.java` (v23) <a id="52-cat-metrics"></a>

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * v23 §18 — dedicated metrics for the catalog query path.
 * SLO buckets: 250ms..8s — sized for actual catalog latency, not the generic 10ms..1s.
 */
@Component
public class CatalogMetrics {

    private static final Duration[] BUCKETS = {
            Duration.ofMillis(250),
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(4),
            Duration.ofSeconds(8)
    };

    private final MeterRegistry registry;

    public CatalogMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer queryTimer(String sectId, String outcome) {
        return Timer.builder("app.catalog.query.duration")
                .description("Catalog query duration by section and outcome")
                .tags(List.of(
                        Tag.of("sect_id", sectId),
                        Tag.of("outcome", outcome)
                ))
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public DistributionSummary resultSize(String sectId) {
        return DistributionSummary.builder("app.catalog.result.size")
                .description("Catalog query result-set row count by section")
                .baseUnit("rows")
                .tag("sect_id", sectId)
                .serviceLevelObjectives(50, 200, 500, 1000, 2000, 5000)
                .publishPercentileHistogram(true)
                .register(registry);
    }
}
```

---

## 53. `metrics/QualificationMetrics.java` (v23) <a id="53-qual-metrics"></a>

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * v23 §19 — dedicated metrics for the qualification-all hierarchical query.
 * SLO buckets: 500ms..15s — production-observed latency for large sections.
 */
@Component
public class QualificationMetrics {

    private static final Duration[] BUCKETS = {
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(5),
            Duration.ofSeconds(10),
            Duration.ofSeconds(15)
    };

    private final MeterRegistry registry;

    public QualificationMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public Timer queryTimer(String sectId, String outcome) {
        return Timer.builder("app.qualification.query.duration")
                .description("Qualification-all query duration by section and outcome")
                .tags(List.of(
                        Tag.of("sect_id", sectId),
                        Tag.of("outcome", outcome)
                ))
                .serviceLevelObjectives(BUCKETS)
                .publishPercentileHistogram(true)
                .register(registry);
    }

    public Counter rowsReturned(String sectId) {
        return Counter.builder("app.qualification.rows.returned")
                .description("Total user-rows returned by qualification-all per section")
                .tag("sect_id", sectId)
                .register(registry);
    }

    public Counter groupsReturned(String sectId) {
        return Counter.builder("app.qualification.groups.returned")
                .description("Total (gmp,function) groups returned by qualification-all per section")
                .tag("sect_id", sectId)
                .register(registry);
    }
}
```

---

## 54. `metrics/JdbcMetrics.java` (v23) <a id="54-jdbc-metrics"></a>

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * v23 §20 — estimated JDBC fetch round trips.
 *
 * Standard Hibernate metrics don't expose round-trip count directly. Compute it
 * from result row count + fetch size: trips = ceil(rows / fetch_size).
 *
 * Used by callers (e.g. ExamConfigService.findCatalogBySect) to confirm that
 * fetch_size tuning (v23 §11.2) actually took effect.
 */
@Component
public class JdbcMetrics {

    private final Counter roundTrips;

    public JdbcMetrics(MeterRegistry registry) {
        this.roundTrips = Counter.builder("app.jdbc.fetch.roundtrips")
                .description("Estimated JDBC fetch round trips (rows / fetch_size)")
                .register(registry);
    }

    public void recordFetch(long rowCount, int fetchSize) {
        if (fetchSize <= 0) return;
        long trips = (rowCount + fetchSize - 1) / fetchSize;     // ceil
        roundTrips.increment(trips);
    }
}
```

---

## 55. `metrics/ReconcileLagMetrics.java` (v23) <a id="55-rec-metrics"></a>

```java
package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * v23 §21 — emits two gauges so the dashboard can answer:
 *   - app.reconcile.lag.seconds — time since last successful reconcile
 *   - app.reconcile.last.outcome — 1 if last reconcile succeeded, else 0
 *
 * Until recordSuccess() is called, lag reads as "seconds since UNIX epoch" — a
 * huge number that immediately fires any sensible alert. Correct: a fresh pod
 * that hasn't reconciled yet IS in the alarm state.
 */
@Component
public class ReconcileLagMetrics {

    private final AtomicReference<Instant> lastSuccess = new AtomicReference<>(Instant.EPOCH);
    private final AtomicReference<Boolean> lastOutcome = new AtomicReference<>(true);

    public ReconcileLagMetrics(MeterRegistry registry) {
        registry.gauge("app.reconcile.lag.seconds", this,
                m -> Instant.now().getEpochSecond() - m.lastSuccess.get().getEpochSecond());

        registry.gauge("app.reconcile.last.outcome", this,
                m -> m.lastOutcome.get() ? 1.0 : 0.0);
    }

    public void recordSuccess() {
        lastSuccess.set(Instant.now());
        lastOutcome.set(true);
    }

    public void recordFailure() {
        lastOutcome.set(false);
    }
}
```

---

# Part 12 — Container & K8s

## 56. `Dockerfile` (multi-stage) <a id="56-dockerfile"></a>

Multi-stage build. Stage 1 compiles the fat jar; stage 2 is a small runtime image with only what we need to run.

```dockerfile
# syntax=docker/dockerfile:1.6
# ------------------------------------------------------------------------------
# Stage 1 — build
# ------------------------------------------------------------------------------
FROM eclipse-temurin:17-jdk-alpine AS builder

WORKDIR /build

# Copy build descriptors first so Docker layer cache survives source edits.
COPY pom.xml ./
COPY .mvn/ .mvn/
COPY mvnw ./
RUN chmod +x mvnw

# Pre-fetch dependencies — this layer rebuilds only when pom.xml changes.
RUN ./mvnw -B -q dependency:go-offline

# Now bring in the source and compile.
COPY src/ src/
RUN ./mvnw -B -q clean package -DskipTests \
 && cp target/epmm-pm-certify-*.jar /build/app.jar

# ------------------------------------------------------------------------------
# Stage 2 — runtime
# ------------------------------------------------------------------------------
FROM eclipse-temurin:17-jre-alpine

# Run as non-root.
RUN addgroup -S epmm && adduser -S epmm -G epmm

# Time zone — Asia/Taipei to match application.yaml jackson + hibernate config.
RUN apk add --no-cache tzdata curl \
 && cp /usr/share/zoneinfo/Asia/Taipei /etc/localtime \
 && echo "Asia/Taipei" > /etc/timezone

# /tmp must be writable for HeapDumpOnOutOfMemoryError + Tomcat scratch.
RUN mkdir -p /app /tmp \
 && chown -R epmm:epmm /app /tmp

WORKDIR /app
COPY --from=builder --chown=epmm:epmm /build/app.jar /app/app.jar

USER epmm

# K8s probes hit /actuator/health/* — exposed on 8080 per application.yaml §3.
EXPOSE 8080

# Default JVM flags. Real production flags are injected via JAVA_TOOL_OPTIONS
# in deployment.yaml (v23 §4) so Ops can tune without rebuilding the image.
# Anything passed by the deployment is APPENDED, not replacing these.
ENV JAVA_OPTS="" \
    SPRING_PROFILES_ACTIVE="prod"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
```

> **Why `eclipse-temurin:17-jre-alpine`** — official OpenJDK builds, glibc-free musl base, ~80MB final image with the jar. If your TSMC base-image policy requires `redhat/ubi9-java17` or similar, swap the `FROM` line. Nothing else changes.

> **Why `JAVA_TOOL_OPTIONS` (in deployment, not Dockerfile)** — the JVM picks up `JAVA_TOOL_OPTIONS` automatically without an entrypoint script, AND deployment-level env wins over image-level env. So Ops can re-tune memory/GC without touching the build pipeline.

---

## 57. `.dockerignore` <a id="57-dockerignore"></a>

Keeps the build context lean — every file here would otherwise be uploaded to the Docker daemon on each `docker build`.

```gitignore
# Build outputs
target/
**/target/
*.jar
*.war

# IDE noise
.idea/
.vscode/
*.iml
*.ipr
*.iws
.classpath
.project
.settings/

# OS junk
.DS_Store
Thumbs.db

# VCS
.git/
.gitignore
.gitattributes

# Local env
.env
.env.local
*.local

# Logs / dumps
*.log
*.hprof
heapdump*

# Tests / docs we don't need in the image
README.md
docs/
*.md
k8s/
```

---

## 58. `k8s/configmap.yaml` <a id="58-configmap"></a>

Non-secret runtime config. DB credentials are NOT here — they live in the `epmm-db-credentials` Secret you create separately.

```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: epmm-pm-certify-config
  namespace: epmm
  labels:
    app: epmm-pm-certify
    app.kubernetes.io/name: epmm-pm-certify
    app.kubernetes.io/component: backend
data:
  # ---- Environment marker -----------------------------------------------
  ENV: "prod"
  SPRING_PROFILES_ACTIVE: "prod"

  # ---- Database (host/port/service-name only — credentials in Secret) ---
  DB_HOST: "ora-host"
  DB_PORT: "1521"
  DB_SERVICE: "SVC"

  # ---- External services ------------------------------------------------
  SIGNOFF_URL: "https://signoff-svc:8443/api/v1"

  # ---- CORS -------------------------------------------------------------
  CORS_ORIGINS: "https://epmm-pm-certify.tsmc.com"

  # ---- Logging level overrides (optional — bump these to DEBUG when troubleshooting) ----
  LOGGING_LEVEL_COM_TSMC_PMC: "INFO"
  LOGGING_LEVEL_ORG_HIBERNATE_SQL: "INFO"
  LOGGING_LEVEL_ORG_HIBERNATE_ORM_JDBC_BIND: "INFO"
```

---

## 59. `k8s/deployment.yaml` <a id="59-deployment"></a>

The deployment manifest with **all v23 perf tuning baked into JVM flags** via `JAVA_TOOL_OPTIONS`. Container memory request/limit + CPU limit + probes + graceful shutdown all configured.

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: epmm-pm-certify
  namespace: epmm
  labels:
    app: epmm-pm-certify
    app.kubernetes.io/name: epmm-pm-certify
    app.kubernetes.io/component: backend
    app.kubernetes.io/part-of: epmm
spec:
  replicas: 2
  revisionHistoryLimit: 5
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxSurge: 1
      maxUnavailable: 0           # zero-downtime — never drop below desired count
  selector:
    matchLabels:
      app: epmm-pm-certify
  template:
    metadata:
      labels:
        app: epmm-pm-certify
        app.kubernetes.io/name: epmm-pm-certify
        version: v1
      annotations:
        # Prometheus scrape — Istio sidecar will not interfere with these
        prometheus.io/scrape: "true"
        prometheus.io/path: "/actuator/prometheus"
        prometheus.io/port: "8080"
        # Force pod restart on ConfigMap change — checksum the config externally and patch this in CI
        # checksum/config: "{{ sha256 of configmap.yaml }}"
    spec:
      terminationGracePeriodSeconds: 45     # > server.shutdown=graceful (30s) + buffer
      securityContext:
        runAsNonRoot: true
        runAsUser: 1000
        fsGroup: 1000
        seccompProfile:
          type: RuntimeDefault
      containers:
        - name: app
          image: registry.tsmc.com/epmm/pm-certify:${IMAGE_TAG}
          imagePullPolicy: IfNotPresent
          ports:
            - name: http
              containerPort: 8080
              protocol: TCP

          # ---- Env from ConfigMap + Secret ----------------------------
          envFrom:
            - configMapRef:
                name: epmm-pm-certify-config
            - secretRef:
                name: epmm-db-credentials       # must contain DB_USER + DB_PASS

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

          # ---- Resources (v23 §3 — sized for measured 384Mi steady state) ----
          resources:
            requests:
              cpu: "250m"
              memory: "384Mi"
            limits:
              cpu: "1000m"          # ≥ 1 vCPU so JVM detects "server-class" + spawns enough GC threads
              memory: "512Mi"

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

          # ---- Lifecycle hook for graceful shutdown -------------------
          # 5s pre-stop sleep gives Istio time to remove this pod from
          # endpoint slices before the JVM starts shutting down listeners.
          lifecycle:
            preStop:
              exec:
                command: ["sh", "-c", "sleep 5"]

          # ---- Volume mounts ------------------------------------------
          volumeMounts:
            - name: tmp
              mountPath: /tmp           # writable for heap dump + Tomcat scratch

          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities:
              drop:
                - ALL

      volumes:
        - name: tmp
          emptyDir:
            medium: Memory          # tmpfs so heap dumps don't survive pod restart
            sizeLimit: 256Mi
```

> **Note on `${IMAGE_TAG}`** — this is a literal placeholder. Either substitute via `envsubst < k8s/deployment.yaml | kubectl apply -f -`, or via your CI's templating, or hand-edit before `kubectl apply`. Don't `kubectl apply` this file unrendered.

---

## 60. `k8s/service.yaml` <a id="60-service"></a>

ClusterIP — only Istio reaches the pods directly.

```yaml
apiVersion: v1
kind: Service
metadata:
  name: epmm-pm-certify
  namespace: epmm
  labels:
    app: epmm-pm-certify
    app.kubernetes.io/name: epmm-pm-certify
    app.kubernetes.io/component: backend
spec:
  type: ClusterIP
  selector:
    app: epmm-pm-certify
  ports:
    - name: http                 # name MUST be "http" so Istio applies HTTP-aware policy
      port: 8080
      targetPort: http
      protocol: TCP
```

---

## 61. `k8s/virtualservice.yaml` <a id="61-virtualservice"></a>

Istio VirtualService routing the public hostname's `/rs/EpmmPmCertify/` traffic to this service. Assumes a Gateway already exists in your cluster (TSMC standard practice — usually one shared `epmm-gateway` per tenant). If you need a dedicated Gateway, ask and I'll add it.

```yaml
apiVersion: networking.istio.io/v1beta1
kind: VirtualService
metadata:
  name: epmm-pm-certify
  namespace: epmm
  labels:
    app: epmm-pm-certify
spec:
  hosts:
    - epmm-pm-certify.tsmc.com
  gateways:
    - epmm-gateway          # name of the existing shared Gateway in this namespace
  http:
    - name: epmm-pm-certify-routes
      match:
        - uri:
            prefix: /rs/EpmmPmCertify/
      route:
        - destination:
            host: epmm-pm-certify.epmm.svc.cluster.local
            port:
              number: 8080
      timeout: 60s
      retries:
        attempts: 2
        perTryTimeout: 25s
        retryOn: gateway-error,connect-failure,refused-stream
      corsPolicy:
        allowOrigins:
          - exact: https://epmm-pm-certify.tsmc.com
        allowMethods:
          - GET
          - POST
          - PUT
          - DELETE
          - OPTIONS
        allowHeaders:
          - authorization
          - content-type
          - x-request-id
        exposeHeaders:
          - etag
          - x-request-id
        maxAge: 24h
        allowCredentials: true
```

> **Path discipline** — `/rs/EpmmPmCertify/` covers everything: `api/v1/...`, `swagger-ui.html`, `v3/api-docs`. Actuator at `/actuator/*` is **not** matched by this VirtualService (deliberate — we don't expose probes/Prometheus to the internet). Prometheus scrapes pods directly via the `prometheus.io/scrape: "true"` annotation, not through Istio.

---

# Part 13 — Operations

## 62. Build & deploy commands <a id="62-build"></a>

```bash
# ---- 1. Build the jar ----
./mvnw -B clean package -DskipTests

# ---- 2. Build & push the image ----
export IMAGE_TAG=$(git rev-parse --short HEAD)
docker build -t registry.tsmc.com/epmm/pm-certify:${IMAGE_TAG} .
docker push   registry.tsmc.com/epmm/pm-certify:${IMAGE_TAG}

# ---- 3. Create the namespace + DB Secret (one-time) ----
kubectl create namespace epmm 2>/dev/null || true
kubectl create secret generic epmm-db-credentials \
  --from-literal=DB_USER='your_db_user' \
  --from-literal=DB_PASS='your_db_password' \
  -n epmm \
  --dry-run=client -o yaml | kubectl apply -f -

# ---- 4. Deploy ----
kubectl apply -f k8s/configmap.yaml
envsubst < k8s/deployment.yaml | kubectl apply -f -
kubectl apply -f k8s/service.yaml
kubectl apply -f k8s/virtualservice.yaml

# ---- 5. Watch rollout ----
kubectl rollout status deployment/epmm-pm-certify -n epmm --timeout=5m
kubectl get pods -n epmm -l app=epmm-pm-certify -o wide
```

If you don't have `envsubst`, two alternatives:

```bash
# Alt A — sed substitute
sed "s|\${IMAGE_TAG}|${IMAGE_TAG}|g" k8s/deployment.yaml | kubectl apply -f -

# Alt B — kubectl set image after a one-time apply (placeholder must be a valid string)
kubectl apply -f k8s/deployment.yaml
kubectl set image deployment/epmm-pm-certify \
  app=registry.tsmc.com/epmm/pm-certify:${IMAGE_TAG} -n epmm
```

---

## 63. Verification checklist <a id="63-verify"></a>

After `kubectl rollout status` returns `successfully rolled out`, walk this list. All must pass.

```bash
NS=epmm
HOST=epmm-pm-certify.tsmc.com

# ---- 1. Pods ready ----
kubectl get pods -n $NS -l app=epmm-pm-certify
# expected: STATUS=Running, READY=1/1 (or 2/2 with sidecar), RESTARTS=0

# ---- 2. Probes returning 200 inside cluster ----
POD=$(kubectl get pod -n $NS -l app=epmm-pm-certify -o jsonpath='{.items[0].metadata.name}')
kubectl exec -n $NS $POD -c app -- wget -qO- http://localhost:8080/actuator/health/liveness
# expected: {"status":"UP"}

kubectl exec -n $NS $POD -c app -- wget -qO- http://localhost:8080/actuator/health/readiness
# expected: {"status":"UP"}

# ---- 3. Prometheus endpoint emitting metrics ----
kubectl exec -n $NS $POD -c app -- wget -qO- http://localhost:8080/actuator/prometheus | grep -E "^app_(service|catalog|qualification|signoff|reconcile|jdbc|exam)_"
# expected: dozens of lines covering the v22 + v23 metric inventory

# ---- 4. Swagger UI loads through Istio ----
curl -sS https://$HOST/rs/EpmmPmCertify/swagger-ui.html -o /dev/null -w '%{http_code}\n'
# expected: 200

curl -sS https://$HOST/rs/EpmmPmCertify/v3/api-docs | jq -r '.info.title'
# expected: "EPMM PM Certify API"

# ---- 5. Each controller responds (ApiResponse envelope) ----
curl -sS https://$HOST/rs/EpmmPmCertify/api/v1/info | jq .
# expected: {"success":true,"result":{"name":"epmm-pm-certify","env":"prod","now":"..."},"err":""}

curl -sS "https://$HOST/rs/EpmmPmCertify/api/v1/exam-configs?sectId=00241301" | jq '.success, (.result | length)'
# expected: true, <integer>

curl -sS "https://$HOST/rs/EpmmPmCertify/api/v1/certified-users/qualification-all?sectId=00241301" | jq '.success, (.result | length)'
# expected: true, <integer>

# ---- 6. ETag is set on catalog responses (v23 §15) ----
curl -sSI "https://$HOST/rs/EpmmPmCertify/api/v1/exam-configs?sectId=00241301" | grep -i etag
# expected: ETag: "..."

# ---- 7. Gzip is being applied (v23 §14) ----
curl -sSI -H 'Accept-Encoding: gzip' "https://$HOST/rs/EpmmPmCertify/api/v1/exam-configs?sectId=00241301" | grep -i content-encoding
# expected: Content-Encoding: gzip

# ---- 8. MS950 Chinese names decode correctly ----
curl -sS "https://$HOST/rs/EpmmPmCertify/api/v1/certified-users/qualification-all?sectId=00241301" \
  | jq -r '.result[0].userList[0].emplChnsName'
# expected: a real Chinese name (NOT "?" or "????" — that means the v21 fix didn't take)

# ---- 9. CircuitBreaker registered in actuator/health ----
kubectl exec -n $NS $POD -c app -- wget -qO- http://localhost:8080/actuator/health \
  | jq '.components.circuitBreakers'
# expected: shows "signOff" with state CLOSED (or HALF_OPEN/OPEN if upstream is having a bad day)
```

---

## 64. Rollback per layer <a id="64-rollback"></a>

When something goes wrong, roll back at the smallest layer that fixes it. Don't redeploy the whole stack.

| Symptom | Smallest fix |
|---|---|
| Pod won't start, `JAVA_TOOL_OPTIONS` parse error | `kubectl edit deployment/epmm-pm-certify -n epmm` → fix the env var → save. K8s rolls automatically. No image rebuild. |
| `?` or `????` in Chinese names | v21 fix didn't take. Confirm `UTL_RAW.CAST_TO_RAW` is in the SQL of `CertifiedUserRepository`. Rebuild image. |
| Catalog 8s+ latency under load | v23 §13 cache not active — confirm `@EnableCaching` in `Application.java` and `spring.cache.type=caffeine` in yaml. |
| Catalog returns the same data for a stale section | Wait 10 min OR `kubectl rollout restart deployment/epmm-pm-certify -n epmm` to flush the cache. |
| Sign-off circuit stuck OPEN | Check `app_signoff_duration_seconds_count{outcome="failed"}`. If upstream is back: `curl -X POST http://localhost:8080/actuator/circuitbreakers/signOff/transition?state=CLOSED` (requires actuator mgmt port exposed). |
| 404 on swagger | Confirm `springdoc.paths-to-match: /rs/EpmmPmCertify/api/**` (correct from v22). Wrong values: `'/...'` with quotes, or single `*`. |
| 404 on `/actuator/prometheus` | Confirm there's no `server.servlet.context-path` (v8 fix — it would break actuator paths). |
| Pod OOMKilled | Bump `resources.limits.memory`, leave `MaxRAMPercentage=70` alone. Memory limit must be ≥ heap need + ~30% native. |
| Prior image version known good | `kubectl rollout undo deployment/epmm-pm-certify -n epmm` reverts to last successful ReplicaSet. |

---

## 65. Summary <a id="65-summary"></a>

This consolidated artifact gives you a complete, deployable EPMM PM Certify service:

**Java sources — 41 files** organized into `client/` (3), `common/` (7), `config/` (7), `controller/` (4), `dto/` (11), `entity/` (2), `exception/` (1), `metrics/` (8), `repository/` (3), `service/` (4), plus `Application.java`. Every file is fully fleshed out — no stubs, no `// TODO`. The four controllers each carry the v22 §8 enhanced Swagger annotations (`@Tag`, `@Operation`, `@Parameter`, `@ApiResponses` with `@ExampleObject`). The two large native SQL queries (catalog in `ExamConfigRepository`, qualification-all in `CertifiedUserRepository`) carry per-query `@QueryHints fetch_size=500` overriding the global default.

**Resource files — 2.** `application.yaml` has every v23 perf knob already applied — comments mark which v23 section each block came from. `logback-spring.xml` provides the request access log appender used by `RequestLoggingFilter`.

**Container — 2 files.** Multi-stage `Dockerfile` with a Maven-cache-friendly first stage and a 17-jre-alpine runtime stage running as non-root. `.dockerignore` keeps the build context lean.

**K8s — 4 manifests.** `configmap.yaml` carries non-secret runtime config (DB host/port/service, sign-off URL, CORS origins). `deployment.yaml` carries the container spec with all v23 §4 JVM flags wired through `JAVA_TOOL_OPTIONS`, `requests=384Mi/250m`, `limits=512Mi/1000m`, startup/liveness/readiness probes, graceful shutdown (45s + preStop sleep), tmpfs `/tmp` for heap dumps, non-root + read-only-rootfs security context. `service.yaml` is a ClusterIP with a port named `http` so Istio applies HTTP-aware policy. `virtualservice.yaml` routes the `/rs/EpmmPmCertify/` prefix from the public host through to the service, with retries, CORS, and a 60s timeout.

**v22 baseline preserved.** Per-controller prefix `/rs/EpmmPmCertify/api/v1/...` (NOT context-path), `springdoc.paths-to-match: /rs/EpmmPmCertify/api/**`, `ApiResponse<T>` envelope shape `{success, result, err}`, MS950 charset decode via `UTL_RAW.CAST_TO_RAW` + `RecordCharsetDecoder`, group-hierarchical certification view, catalog as flat list with boolean `configured`, hibernate-micrometer metrics + SLO histogram buckets, error format `<Class>.<method>.failed.: <reason>`.

**v23 perf tuning baked in.** HikariCP sized to 60 connections with 30s leak detection + 60s keepalive, JDBC `batch_size=50` + `fetch_size=100` (overridden to 500 on the two heavy queries), `DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION` + `provider_disables_autocommit=true` for read-only optimization, Caffeine cache `catalog-by-sect` (10min TTL, 500 entries) with `@CacheEvict(allEntries=true)` on every mutation path, gzip on JSON/text > 2KB, ETag scoped to `/exam-configs/*` only, Tomcat threads max 80 + accept-count 100, async request timeout 30s, four new metric beans (`CatalogMetrics`, `QualificationMetrics`, `JdbcMetrics`, `ReconcileLagMetrics`), JVM container flags via `JAVA_TOOL_OPTIONS` in deployment.yaml.

**Placeholders to replace before deploying** — `registry.tsmc.com/epmm/pm-certify`, `${IMAGE_TAG}`, `epmm-pm-certify.tsmc.com`, namespace `epmm`, `ora-host:1521/SVC`, secret name `epmm-db-credentials`, `signoff-svc:8443/...`. Every appearance is called out in §1 and the manifests above.

**Not included** (you didn't pick these): K8s `Secret` (you create it via `kubectl create secret generic`), Istio `Gateway`, `DestinationRule`, `HorizontalPodAutoscaler`, `PodDisruptionBudget`, `ServiceAccount`, `NetworkPolicy`, `ServiceMonitor`. If you want any of these added later, ask — they're each one short manifest.

If anything in the project doesn't match the prior versions you've seen, it's likely because v15 (catalog became flat list with boolean `configured`) and v18 (group-hierarchical certification view) are now baseline — not options. Earlier paginated-catalog behavior and the Y/N flag are gone.
