# Web contract — envelope, single advice, throw-don't-handle

Every endpoint returns the same `{success, result, err}` shape, and exactly one
`@RestControllerAdvice` is responsible for turning any exception into that shape.
Business code never builds an error response itself — it throws, and the advice maps
the throw to a status code.

## The envelope

`ApiResponse<T>` is the only return type any controller method produces (wrapped
directly, or as the payload of `ResponseEntity` inside the advice). Every endpoint
returns it — success and failure alike.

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

`@JsonInclude(ALWAYS)` on the record matters: without it, a null/empty `err` on a
success response could be dropped by Jackson, and clients that expect the key to
always exist would break. `ok(T)` / `ok()` / `error(String)` are the only three ways
any code should construct a response — controllers never build the record literal
by hand.

`BusinessException` is the one exception type that means "domain-rule violation,"
distinct from input validation and from infrastructure failure:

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

## One advice maps everything

A single `@RestControllerAdvice` owns every exception→envelope mapping in the
service. There is no per-controller `try/catch` and no second advice class.

```java
package com.tsmc.pmc.common;

import com.tsmc.pmc.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.stream.Collectors;

/**
 * Single advice mapping every exception into the {success,result,err} envelope.
 * Status semantics: 400 = request defects, 422 = business-rule failures
 * (BusinessException only), 500 = infrastructure failures.
 *
 * 500 bodies are deliberately generic: internals (driver/SQL error text, class
 * names, raw messages) stay in the server log, correlated by the MDC traceId
 * that RequestLoggingFilter sets; the client gets "(ref: <traceId>)" to quote
 * when reporting the problem.
 */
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

    /** Constraint violations on @Validated components outside controllers. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException ex,
                                                              HttpServletRequest req) {
        log.warn("400 [{}] constraint: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage()));
    }

    /** Spring 6.1+ built-in method validation on controller params (@NotBlank etc.). */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleParamValidation(HandlerMethodValidationException ex,
                                                                   HttpServletRequest req) {
        String msg = ex.getAllErrors().stream()
                .map(MessageSourceResolvable::getDefaultMessage)
                .collect(Collectors.joining("; "));
        log.warn("400 [{}] param validation: {}", req.getRequestURI(), msg);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: " + msg));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex,
                                                                HttpServletRequest req) {
        log.warn("400 [{}] missing param: {}", req.getRequestURI(), ex.getParameterName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(
                        "validation.failed.: missing required parameter '" + ex.getParameterName() + "'"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                                HttpServletRequest req) {
        log.warn("400 [{}] type mismatch: {}", req.getRequestURI(), ex.getName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(
                        "validation.failed.: parameter '" + ex.getName() + "' has an invalid value"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex,
                                                              HttpServletRequest req) {
        log.warn("400 [{}] unreadable body: {}", req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("validation.failed.: malformed request body"));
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
        // full detail (root cause, stack) stays server-side, keyed by traceId
        log.error("500 [{}] db: {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("db.failed.: internal database error (ref: " + traceRef() + ")"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAny(Exception ex, HttpServletRequest req) {
        log.error("500 [{}] {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("unhandled.failed.: internal error (ref: " + traceRef() + ")"));
    }

    private static String traceRef() {
        String t = MDC.get("traceId");
        return (t == null || t.isBlank()) ? "n/a" : t;
    }
}
```

**Status table:**

| Status | Trigger | Handler |
|--------|---------|---------|
| 400 | Body validation (`@Valid` failures), path/query param constraint failures, missing required param, param type mismatch, malformed JSON body | `handleBadArg`, `handleValidation`, `handleConstraint`, `handleParamValidation`, `handleMissingParam`, `handleTypeMismatch`, `handleUnreadable` |
| 422 | `BusinessException` only | `handleBusiness` |
| 500 | `DataAccessException` (DB/JDBC failures) or any other unexpected `Exception` | `handleDb`, `handleAny` |

## Sanitized 500s

500 responses never leak driver text, SQL, stack traces, or class names to the
client. The exception is logged in full server-side; the client gets a generic
message plus a `(ref: <traceId>)` tag it can quote back when filing a ticket:

```java
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleDb(DataAccessException ex,
                                                      HttpServletRequest req) {
        // full detail (root cause, stack) stays server-side, keyed by traceId
        log.error("500 [{}] db: {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("db.failed.: internal database error (ref: " + traceRef() + ")"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleAny(Exception ex, HttpServletRequest req) {
        log.error("500 [{}] {}", req.getRequestURI(), ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("unhandled.failed.: internal error (ref: " + traceRef() + ")"));
    }

    private static String traceRef() {
        String t = MDC.get("traceId");
        return (t == null || t.isBlank()) ? "n/a" : t;
    }
```

`traceRef()` reads `traceId` out of the MDC — the same value the logging filter
attaches to every log line for that request, so a client-reported `(ref: ...)`
lets you `grep` the logs straight to the failing request. See `logging.md` for
where `traceId` gets set.

## Message convention

Every `BusinessException` message follows `<ClassName>.<methodName>.failed.:
<reason>` — the class and method that raised it, then the reason. This makes every
422 (and, by the same convention, every 400 thrown as `IllegalArgumentException`)
greppable straight back to its throw site. Two real guards from
`ExamConfigService`:

```java
    @Cacheable(value = CATALOG_BY_SECT, key = "#sectId")
    @Tracked
    public List<AvailableExamForm> findCatalogBySect(String sectId) {
        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            List<AvailableExamFormView> views = repo.findCatalogBySect(sectId);
            if (views.size() > catalogMaxRows) {
                throw new BusinessException(
                        "ExamConfigService.findCatalogBySect.failed.: result size " + views.size()
                                + " exceeds app.catalog.max-rows " + catalogMaxRows);
            }
            jdbcMetrics.recordFetch(views.size(), FETCH_SIZE);
            List<AvailableExamForm> result = views.stream()
                    .map(v -> new AvailableExamForm(
                            v.getGmpTypeName(),
                            v.getPrdctyFunction(),
                            v.getFormNo(),
                            "Y".equalsIgnoreCase(v.getConfiguredFlag())))
                    .toList();
            catalogMetrics.resultSize().record(result.size());
            return result;
        } catch (RuntimeException e) {
            outcome = "failed";
            throw e;   // infrastructure failures must surface as 500, not 422 (spec D3)
        } finally {
            sample.stop(catalogMetrics.queryTimer(outcome));
        }
    }
```

```java
    @Tracked
    @Transactional
    @CacheEvict(value = CATALOG_BY_SECT, allEntries = true)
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
```

Note `findCatalogBySect`'s `catch (RuntimeException e) { throw e; }`: it rethrows
unchanged, purely to record the `"failed"` outcome tag on the timer in the
`finally` block — it does **not** translate the exception into anything, so a
`DataAccessException` still propagates untouched to `handleDb` and becomes a 500,
not a 422. See "Throw, don't handle" below for why that distinction matters.

## Edge validation

Two validation mechanisms are in play, and they don't overlap:

**`@Valid @RequestBody`** — Bean Validation on the request body, handled by
`handleValidation` (`MethodArgumentNotValidException`):

```java
    @PostMapping
    public ApiResponse<ExamConfigDto> create(@Valid @RequestBody ExamConfigCreateRequest req) {
        return ApiResponse.ok(service.create(req));
    }
```

```java
    @PostMapping("/batch")
    public ApiResponse<List<ExamConfigDto>> batchUpsert(@Valid @RequestBody ExamConfigBatchRequest req) {
        return ApiResponse.ok(service.batchUpsert(req));
    }
```

**Path/query param constraints** — `@NotBlank` directly on a `@PathVariable` or
`@RequestParam`, with **no `@Validated` on the controller class**. Spring 6.1's
built-in method validation intercepts these automatically and raises
`HandlerMethodValidationException`, which `handleParamValidation` maps to 400.
Adding `@Validated` here is redundant with — and can conflict with — that
built-in mechanism, so don't add it.

```java
    @GetMapping("/{gmp}/{func}/{formNo}")
    public ApiResponse<ExamConfigDto> get(
            @Parameter(example = "GMP01") @PathVariable @NotBlank String gmp,
            @Parameter(example = "F-LITHO-01") @PathVariable @NotBlank String func,
            @Parameter(example = "FORM-A1") @PathVariable @NotBlank String formNo) {
        return ApiResponse.ok(service.get(gmp, func, formNo));
    }
```

The same pattern applies to required query params:

```java
    @GetMapping("/qualification-all")
    public ApiResponse<List<GroupCertification>> qualificationAll(
            @Parameter(description = "Section ID — required.", example = "00241301", required = true)
            @RequestParam @NotBlank String sectId,

            @Parameter(description = "Optional filter — only this GMP type.", example = "GMP01")
            @RequestParam(required = false) String gmpTypeName,

            @Parameter(description = "Optional filter — only this function.", example = "F-LITHO-01")
            @RequestParam(required = false) String prdctyFunction) {

        return ApiResponse.ok(
                service.findGroupCertificationsForSection(sectId, gmpTypeName, prdctyFunction));
    }
```

## Throw, don't handle

Business logic **raises** exceptions; it never builds an error response or swallows
one. Every exception propagates to the single `@RestControllerAdvice`, the only place
that turns an exception into the envelope + HTTP status. The **only** sanctioned
`catch` is a deliberate domain translation into `BusinessException`.

```java
// GOOD — throw a domain error; the advice maps it to 422 + envelope.
public GroupCertification qualificationAll(String sectId) {
    if (sectId == null || sectId.isBlank()) {
        throw new BusinessException(
            "CertifiedUserService.qualificationAll.failed.: sectId is required");
    }
    ... // let any DataAccessException propagate untouched → advice maps it to 500
}

// GOOD — the ONLY sanctioned catch: translate a low-level condition to a domain error.
try {
    return externalParser.parse(payload);
} catch (ParseException e) {
    throw new BusinessException(
        "CertifiedUserService.qualificationAll.failed.: malformed payload");
}
```

```java
// BAD — per-endpoint error body. Duplicates the advice; drifts from the envelope.
try {
    return service.qualificationAll(sectId);
} catch (Exception e) {
    return ApiResponse.error("something went wrong");   // ❌ never do this
}

// BAD — swallow-and-null hides the failure from the advice and the client.
try {
    return service.qualificationAll(sectId);
} catch (DataAccessException e) {
    log.error("db error", e);
    return null;                                          // ❌
}
```

This governs the **throw site**, complementing "one advice maps everything." It does
not contradict "never wrap infrastructure exceptions in `BusinessException`": you only
translate genuine domain conditions to 422; `DataAccessException` and the unexpected
stay untouched and become 500. This is not hypothetical — the reference repo once
caught every `RuntimeException` in a service and wrapped it into `BusinessException`,
mis-reporting DB failures (e.g. `ORA-00942`) as 422; that catch was removed so infra
errors surface as 500. In current code, services throw `BusinessException` only via
**direct validation guards** (see `ExamConfigService`), never from a catch.

> The two GOOD snippets above are authored illustrations of the pattern (not extracted
> from a single file). The real, extractable direct-throw form is `ExamConfigService`'s
> guards; keep these illustrations verbatim as written.

## Records both ways + real Swagger examples

Both request and response bodies are `record` types — immutable boundary DTOs,
never the JPA entity. Requests are Bean-Validated at the edge with `@Valid` plus
per-component constraints (`@NotBlank`, `@NotNull`, `@Min`/`@Max`); every
component — request or response — carries a real-value `@Schema(example=…)` so
Swagger renders concrete payloads instead of empty schemas; and operations with
more than one realistic scenario add named `@ExampleObject` entries so the docs
show actual shapes, not just per-field examples stitched together.

**Request record — validation at the edge:**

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

Paired with `@Valid @RequestBody ExamResultCreateRequest req` on the controller
method, a violation of any of these constraints never reaches the service — it
short-circuits into `MethodArgumentNotValidException`, which `handleValidation`
(above) maps to 400 with `err = "validation.failed.: <field>: <message>"`.

**Response record — real values on every component:**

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

Every domain-meaningful field (`id`, `tsmcAcctName`, the composite-key parts,
`score`, `signOffStatus`) carries an `example` — a consumer reading the
generated OpenAPI doc sees `"ALICE"` / `"GMP01"` / `"SIGNED"`, not a bare
`"string"` placeholder. Fields where a realistic value wouldn't add information
(`examTime`, `updateUser`, `updateTime`) still get a `description` so the
field's meaning is documented even without an example.

**Named examples for multi-scenario responses:**

`ExamConfigController.list` is dual-mode (see "Edge validation" above), so a
single per-field `@Schema(example=…)` on the return type can't show both
shapes — the endpoint attaches two named `@ExampleObject` entries to the 200
response instead. The excerpt below is the `@ApiResponses` block on `list`,
from the annotation through its closing brace immediately preceding
`@GetMapping` (`ExamConfigController.java`, current lines 54–98):

```java
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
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
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", ref = "#/components/responses/ValidationError"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
    })
```

> Fidelity note: the block above decorates the **200 response** of `list`, a
> `GET` endpoint — `GET` has no request body, so these two named examples show
> the catalog-mode vs. group-mode *response* shapes, not a request body. The
> `content = @Content(examples = { @ExampleObject(...) })` mechanism is
> identical wherever it's applied; on a `POST` endpoint such as `create` or
> `batchUpsert`, the same construct hangs off `@RequestBody` instead of a
> response `@ApiResponse`.

**Tier-2 (research-backed):** Java `record`s are the recommended Spring Boot 3
DTO shape for both directions of a controller boundary — immutable, Jackson
serializes/deserializes them natively, and Bean Validation annotations on the
components are enforced by `@Valid` the same as on a class. Pair field-level
`@Schema(example=…)` (documents every field, even in a mostly-empty payload)
with operation-level `@ExampleObject` (documents whole realistic
payloads/scenarios) for complete, real-value OpenAPI docs:
- https://www.baeldung.com/spring-rest-openapi-documentation
- https://springdoc.org/faq.html
- https://bell-sw.com/blog/ultimate-guide-to-using-dtos-with-spring-boot/

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/common/ApiResponse.java`
  - `src/main/java/com/tsmc/pmc/exception/BusinessException.java`
  - `src/main/java/com/tsmc/pmc/common/GlobalExceptionHandler.java`
  - `src/main/java/com/tsmc/pmc/controller/ExamConfigController.java`
  - `src/main/java/com/tsmc/pmc/controller/CertifiedUserController.java`
  - `src/main/java/com/tsmc/pmc/service/ExamConfigService.java`
  - `src/main/java/com/tsmc/pmc/dto/exam/ExamResultCreateRequest.java` (added for "Records both ways + real Swagger examples")
  - `src/main/java/com/tsmc/pmc/dto/exam/ExamResultDto.java` (added for "Records both ways + real Swagger examples")
- Commit: `23abfba3e3ce20784a779209444e0c2d9cd6b973` (original sections above); `b7bcb3c5f4e4b07fb28c26bb29ed7980799ad460` ("Records both ways + real Swagger examples" section, added 2026-07-08 — current HEAD as of that addition)
- Tier: 1 (extracted-from-green — `./mvnw clean package` + `./mvnw test` green at that commit) for every `.java` source listed above, including the two added for "Records both ways + real Swagger examples" and the reused `ExamConfigController.java` excerpt
- Tier: 2 (research-backed) for the DTO/records best-practice note in "Records both ways + real Swagger examples" — https://www.baeldung.com/spring-rest-openapi-documentation , https://springdoc.org/faq.html , https://bell-sw.com/blog/ultimate-guide-to-using-dtos-with-spring-boot/
- Adapt: rename package `com.tsmc.pmc.*` → your base package; bean/property names noted inline.
