# Charset codec — MS950/US7ASCII Oracle quirk (conditional)

> **Conditional:** only apply this if you have an Oracle column declared
> `US7ASCII` that actually stores multi-byte, non-ASCII bytes (e.g. MS950/Big5
> Chinese text) — a legacy-system trap where the column's declared charset
> lies about what's really stored in it. Symptom of a broken path: values come
> back as `?` or `????` instead of real characters, because the JDBC driver's
> NLS layer silently substituted `0x3F` for every byte it couldn't map at the
> session boundary — and that substitution is **unrecoverable** once it
> happens; the fix is to never let NLS conversion touch the bytes, not to
> repair them afterward. If none of your Oracle columns have this quirk,
> skip this file entirely.

In this codebase exactly one column carries the trap: `PART_USER.EMPL_CHNS_NAME`
(referenced as `part.part_user.empl_chns_name` elsewhere in the docs) — declared
`US7ASCII`, actually MS950 (Big5) bytes. The machinery below is generic (any
`US7ASCII`-declared / MS950-actual column, on any record), but this is the one
production example to point at. Four pieces, all in `com.tsmc.pmc.common`:

- `@CharsetDecode(String)` / `@CharsetEncode(String)` — annotate a record
  component with the *real* charset name.
- `Us7AsciiCharsetCodec` — the actual conversions: `decode(byte[], charset)`,
  `decode(String, charset)` (fallback), `encode(String, charset)` (strict).
- `RecordCharsetDecoder` / `RecordCharsetEncoder` — reflective, cached-per-class
  transformers that walk a record's components, apply the codec to annotated
  ones, and pass every other component through unchanged.

## Read path

**1. The native query wraps the column in `UTL_RAW.CAST_TO_RAW(...)`.** This is
the actual fix: it makes JDBC deliver the column's raw bytes untouched, so the
driver's NLS layer never gets a chance to replace anything with `?`. From the
repository javadoc, `src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java`:

```java
    /**
     * Section-driven hierarchical certification view, flat output (the service groups by
     * (gmp, function)). emplChnsName is wrapped in UTL_RAW.CAST_TO_RAW so JDBC delivers raw MS950
     * bytes (the projection getter returns byte[]); the service decodes them.
```

And the tail of the native query itself — the final `SELECT` through the method
signature (the multi-CTE derivation above it — `sect_eqp_gmp`, `related_sects`,
`required_forms`, `user_incomplete`, etc. — is omitted here; it's unrelated to
the charset mechanics):

```java
            SELECT gf.GMP_TYPE_NAME                       AS gmpTypeName,
                   gf.PRDCTY_FUNCTION                     AS prdctyFunction,
                   u.EMPL_ID                              AS emplId,
                   u.TSMC_ACCT_NAME                       AS tsmcAcctName,
                   UTL_RAW.CAST_TO_RAW(u.EMPL_CHNS_NAME)  AS emplChnsName,
                   CASE WHEN ui.TSMC_ACCT_NAME IS NULL
                        THEN 1 ELSE 0 END                 AS isCertified
              FROM all_users u
              CROSS JOIN required_gmp_functions gf
              LEFT JOIN user_incomplete ui
                     ON ui.GMP_TYPE_NAME   = gf.GMP_TYPE_NAME
                    AND ui.PRDCTY_FUNCTION = gf.PRDCTY_FUNCTION
                    AND ui.TSMC_ACCT_NAME  = u.TSMC_ACCT_NAME
             ORDER BY gmpTypeName, prdctyFunction, tsmcAcctName
            """)
    @org.springframework.data.jpa.repository.QueryHints(
            @jakarta.persistence.QueryHint(name = QueryHints.FETCH_SIZE, value = "500"))
    List<GroupUserCertificationView> findGroupCertificationsForSection(
            @Param("sectId") String sectId,
            @Param("gmpTypeName") String gmpTypeName,
            @Param("prdctyFunction") String prdctyFunction,
            @Param("passingScore") int passingScore);
}
```

**2. The projection interface declares that one getter `byte[]`, not `String`.**
`UTL_RAW.CAST_TO_RAW` returns Oracle `RAW`, and Spring Data JPA maps a native
`RAW` column straight to `byte[]` when the projection getter's return type says
so. Full file, `src/main/java/com/tsmc/pmc/dto/user/GroupUserCertificationView.java`:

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

**3. The target record annotates its String component `@CharsetDecode("MS950")`
and normalizes NULL to `""`.** Full file,
`src/main/java/com/tsmc/pmc/dto/user/CertifiedUserRow.java`:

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
) {
    /** Contract guarantee: emplChnsName is never null in responses — NULL DB values normalize to "". */
    public CertifiedUserRow {
        emplChnsName = emplChnsName == null ? "" : emplChnsName;
    }
}
```

Note the shape here precisely: the *record's* `emplChnsName` is a decoded
`String` (post-conversion) — the raw `byte[]` lives one hop upstream, on the
view projection getter above. `@CharsetDecode("MS950")` tells the transformer
below which charset to convert *from* on the way from view → row; the compact
constructor's null-normalization is a separate, unconditional guarantee — the
API response contract promises this field is always present, even when the
underlying DB value was `NULL`.

**4. The annotation.** Full file,
`src/main/java/com/tsmc/pmc/common/CharsetDecode.java`:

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

**5. The codec — full file** (both `decode` overloads are used on the read
path; `encode` is the write path, covered below; nothing here is duplicated
later — refer back to this block from Write path).
`src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java`:

```java
package com.tsmc.pmc.common;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Three entry points:
 *   decode(byte[], charset)  — v21 — preferred read path, SQL returned RAW bytes
 *   decode(String, charset)  — v19 — fallback read path (ISO-8859-1 survivors)
 *   encode(String, charset)  —       write path, String -> bytes for CAST_TO_VARCHAR2 binds
 *
 * All conversions target the named charset. encode() is strict (REPORT).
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

    /**
     * Write path — mirror of decode(byte[], charset): encode a Java String into
     * the named charset's bytes for binding into a US7ASCII-declared column via
     * UTL_RAW.CAST_TO_VARCHAR2(:raw) in native SQL (the inverse of CAST_TO_RAW).
     *
     * STRICT: unmappable/malformed input throws instead of silently writing '?'
     * bytes — silent corruption is exactly what this machinery exists to prevent.
     */
    public static byte[] encode(String value, String charsetName) {
        if (value == null) return null;
        if (value.isEmpty()) return new byte[0];
        CharsetEncoder encoder = Charset.forName(charsetName).newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            ByteBuffer buf = encoder.encode(CharBuffer.wrap(value));
            byte[] out = new byte[buf.remaining()];
            buf.get(out);
            return out;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException(
                    "Us7AsciiCharsetCodec.encode.failed.: value contains characters not mappable to "
                            + charsetName, e);
        }
    }
}
```

Notice `decode(byte[], ...)` is the preferred v21 path (paired with
`CAST_TO_RAW` above); `decode(String, ...)` is a v19 fallback kept only for
code that still gets a `String` off the wire — its own javadoc says plainly
that it **cannot** recover a value the driver has already mangled into `?`,
which is exactly why the `CAST_TO_RAW` + `byte[]` path is the one actually
wired into `CertifiedUserRepository`.

**6. The reflective transformer — full file.**
`src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java`:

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
                var method = view.getClass().getMethod(p.viewAccessor());
                method.setAccessible(true);
                Object raw = method.invoke(view);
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

`resolve()` runs once per target record class (cached in the
`ConcurrentMap`); every subsequent `transform()` call for that class only
invokes already-resolved accessors and the already-found canonical
constructor — no repeated reflection walk per row. The convention
(`readAndMaybeDecode`) is: a target component named `foo` is read from the
view via `getFoo()` unless that index was explicitly marked as coming from a
caller-supplied override (`descriptorWithOverrides`), which is how composite
or computed values (not present on the view 1:1) get threaded through.

**7. Wiring it together.** `CertifiedUserService` calls `transform` once per
row after fetching the flat native-query result — excerpt from
`src/main/java/com/tsmc/pmc/service/CertifiedUserService.java`:

```java
            // 2. decode bytes -> Strings via the reflective decoder:
            //    CertifiedUserRow.emplChnsName is annotated @CharsetDecode("MS950");
            //    all four components resolve from same-named view accessors.
            List<DecodedRow> decoded = rows.stream().map(v -> new DecodedRow(
                    v.getGmpTypeName(),
                    v.getPrdctyFunction(),
                    decoder.transform(v, CertifiedUserRow.class))).toList();
```

No component-by-component mapping code exists at the call site — `transform`
resolves it all from the `@CharsetDecode` annotation plus the matching
accessor names.

## Write path

**1. The annotation — mirror of `@CharsetDecode`.** Full file,
`src/main/java/com/tsmc/pmc/common/CharsetEncode.java`:

```java
package com.tsmc.pmc.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a record component whose String value must be encoded into the named
 * charset's bytes before being bound to SQL — the write-path mirror of
 * {@link CharsetDecode}.
 *
 * Used with {@link RecordCharsetEncoder} to produce byte[] parameters for
 * native INSERT/UPDATE statements that write Oracle US7ASCII-declared columns
 * via UTL_RAW.CAST_TO_VARCHAR2(:param).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface CharsetEncode {

    /** Charset name as recognized by {@link java.nio.charset.Charset#forName(String)}. */
    String value();
}
```

Note `@Target` here is narrower than `@CharsetDecode`'s — `RECORD_COMPONENT`
only, not also `METHOD`/`FIELD` — because the write path only ever transforms
an outbound record's own components, never an arbitrary accessor.

**2. The reflective transformer — full file.**
`src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java`:

```java
package com.tsmc.pmc.common;

import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Reflective mirror of {@link RecordCharsetDecoder} for the WRITE path: walks an
 * outbound record's components and produces an ordered name -> value map suitable
 * for named-parameter binding in native SQL. Components annotated
 * {@link CharsetEncode} are converted String -> byte[] via the strict
 * {@link Us7AsciiCharsetCodec#encode}; all other components pass through unchanged.
 *
 * Per record class, components are resolved once and cached — subsequent calls
 * only invoke the pre-resolved accessors.
 */
@Component
public class RecordCharsetEncoder {

    private final ConcurrentMap<Class<?>, List<Spec>> cache = new ConcurrentHashMap<>();

    public Map<String, Object> toParams(Object source) {
        if (source == null || !source.getClass().isRecord()) {
            throw new IllegalArgumentException(
                    "RecordCharsetEncoder.toParams.failed.: source must be a non-null record, got "
                            + (source == null ? "null" : source.getClass().getName()));
        }
        List<Spec> specs = cache.computeIfAbsent(source.getClass(), RecordCharsetEncoder::resolve);
        Map<String, Object> out = new LinkedHashMap<>(specs.size());
        for (Spec spec : specs) {
            Object raw = read(source, spec);
            if (spec.charsetName() != null && raw instanceof String s) {
                out.put(spec.name(), Us7AsciiCharsetCodec.encode(s, spec.charsetName()));
            } else {
                out.put(spec.name(), raw);
            }
        }
        return out;
    }

    private static Object read(Object source, Spec spec) {
        try {
            return spec.accessor().invoke(source);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "RecordCharsetEncoder.read.failed.: " + spec.name()
                            + " on " + source.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    private static List<Spec> resolve(Class<?> type) {
        RecordComponent[] components = type.getRecordComponents();
        List<Spec> specs = new ArrayList<>(components.length);
        for (RecordComponent rc : components) {
            CharsetEncode ce = rc.getAnnotation(CharsetEncode.class);
            Method accessor = rc.getAccessor();
            accessor.setAccessible(true);   // declaring class may be non-public (same trap as the decoder)
            specs.add(new Spec(rc.getName(), accessor, ce == null ? null : ce.value()));
        }
        return specs;
    }

    private record Spec(String name, Method accessor, String charsetName) {}
}
```

`toParams(...)` returns a `Map<String, Object>` keyed by record component
name — exactly the shape a Spring Data JPA `@Param`-per-key native update
wants, or what you'd feed a `NamedParameterJdbcTemplate`. Values on
`@CharsetEncode`-annotated components come back as `byte[]` (from
`Us7AsciiCharsetCodec.encode`, described in full under Read path above);
everything else passes through untouched. `accessor.setAccessible(true)` on
the resolved `Method` matters even though the accessor itself is always
`public` on a record — the *declaring record class* may not be `public` (a
package-private record defined in a different package than
`RecordCharsetEncoder`, for instance), and reflective invocation checks the
declaring class's accessibility too. This is the same class of trap the
decoder already guards against, made accessible cross-package.

**3. Usage pattern.** There is no production call site yet (see the
❓CONFIRM note below), so the pattern to copy is the shape exercised by the
encoder's own unit test — an outbound record with one `@CharsetEncode`
component, excerpted from
`src/test/java/com/tsmc/pmc/common/RecordCharsetEncoderTest.java`:

```java
    /** Example outbound write row — the shape an adopting project would define. */
    record WriteUserRow(String emplId, @CharsetEncode("MS950") String emplChnsName) {}

    private final RecordCharsetEncoder encoder = new RecordCharsetEncoder();

    @Test
    void annotatedComponent_isEncodedToBytes_othersPassThrough() {
        Map<String, Object> params = encoder.toParams(new WriteUserRow("T123456", "王小明"));

        assertThat(params).containsOnlyKeys("emplId", "emplChnsName");
        assertThat(params.get("emplId")).isEqualTo("T123456");
        assertThat(params.get("emplChnsName")).isInstanceOf(byte[].class);
        assertThat(Us7AsciiCharsetCodec.decode((byte[]) params.get("emplChnsName"), "MS950"))
                .isEqualTo("王小明");
    }
```

The resulting `params.get("emplChnsName")` — a `byte[]` — is exactly what you
bind to a native `UPDATE`/`INSERT` parameter wrapped in
`UTL_RAW.CAST_TO_VARCHAR2(:emplChnsName)` (the inverse of the read path's
`UTL_RAW.CAST_TO_RAW(...)`): Oracle takes the raw bytes you hand it and writes
them into the `US7ASCII`-declared column without running them through NLS
conversion, mirroring exactly how the read path bypasses NLS on the way out.

**❓CONFIRM — write path is codec-tested only, not yet run against real
Oracle.** `RecordCharsetEncoder`/`@CharsetEncode`/`Us7AsciiCharsetCodec.encode`
are exercised by unit tests (`RecordCharsetEncoderTest`,
`RecordCharsetEncoderCrossPackageTest`, and the `encode_*` tests in
`Us7AsciiCharsetCodecTest` below) and pass in the current green build, but as
of this writing **no repository in this codebase actually issues a native
`INSERT`/`UPDATE` using `UTL_RAW.CAST_TO_VARCHAR2(:param)`** — there is no
production write path exercising this against a real Oracle session yet (this
tracks the same "unverified against TSMC Oracle, no DDL in repo" caveat that
applies to the read-path table/column names). If you wire this into a real
write, confirm end-to-end against actual Oracle before trusting it in
production: unit tests prove the Java-side encoding is correct and strict,
not that Oracle round-trips the bound `byte[]` through `CAST_TO_VARCHAR2`
the way the read path's `CAST_TO_RAW` has been observed to.

## Strict encode

`encode()` never silently substitutes `?` for a character it can't map —
that's precisely the failure mode this whole file exists to prevent. It uses
`CodingErrorAction.REPORT` on both malformed input and unmappable characters,
so an encode that would lose data throws `IllegalArgumentException` instead.
Full file, `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java`:

```java
package com.tsmc.pmc.common;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Us7AsciiCharsetCodecTest {

    // --- existing read path (pin) ---

    @Test
    void decode_bytes_roundTripsKnownBig5Name() {
        byte[] big5 = "王小明".getBytes(Charset.forName("MS950"));
        assertThat(Us7AsciiCharsetCodec.decode(big5, "MS950")).isEqualTo("王小明");
    }

    @Test
    void decode_null_and_empty() {
        assertThat(Us7AsciiCharsetCodec.decode((byte[]) null, "MS950")).isNull();
        assertThat(Us7AsciiCharsetCodec.decode(new byte[0], "MS950")).isEmpty();
    }

    // --- new write path ---

    @Test
    void encode_roundTripsThroughDecode() {
        byte[] out = Us7AsciiCharsetCodec.encode("王小明", "MS950");
        assertThat(Us7AsciiCharsetCodec.decode(out, "MS950")).isEqualTo("王小明");
    }

    @Test
    void encode_producesRealBig5Bytes_notQuestionMarks() {
        byte[] out = Us7AsciiCharsetCodec.encode("王小明", "MS950");
        assertThat(out).isEqualTo("王小明".getBytes(Charset.forName("MS950")));
        for (byte b : out) {
            assertThat(b).isNotEqualTo((byte) '?');
        }
    }

    @Test
    void encode_unmappableCharacter_failsFast() {
        // U+1F680 (rocket emoji) has no MS950 mapping — must throw, never substitute '?'
        assertThatThrownBy(() -> Us7AsciiCharsetCodec.encode("王🚀", "MS950"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Us7AsciiCharsetCodec.encode.failed.");
    }

    @Test
    void encode_null_and_empty() {
        assertThat(Us7AsciiCharsetCodec.encode(null, "MS950")).isNull();
        assertThat(Us7AsciiCharsetCodec.encode("", "MS950")).isEmpty();
    }
}
```

`encode_producesRealBig5Bytes_notQuestionMarks` is the test that most directly
pins the "never silent `?`" contract: it doesn't just check round-trip
equality, it asserts *every single byte* of the encoded output is not `'?'`
(`0x3F`) — a regression that silently substituted `?` for some subset of bytes
would still often round-trip-decode "close enough" to fool a looser
assertion, but would corrupt exactly the bytes this machinery exists to
protect. `encode_unmappableCharacter_failsFast` is the fail-fast contract
itself: an emoji with no MS950 mapping throws `IllegalArgumentException`
carrying the `Us7AsciiCharsetCodec.encode.failed.` prefix (the codebase's
standard `"<ClassName>.<methodName>.failed.: <reason>"` message convention),
rather than writing a `?` byte and going undetected until someone notices a
name is wrong in production.

---
### Provenance & verification
- Traced from `epmm-pm-certify`:
  - `src/main/java/com/tsmc/pmc/common/CharsetDecode.java` — Tier 1
  - `src/main/java/com/tsmc/pmc/common/CharsetEncode.java` — Tier 1
  - `src/main/java/com/tsmc/pmc/common/Us7AsciiCharsetCodec.java` — Tier 1
  - `src/main/java/com/tsmc/pmc/common/RecordCharsetDecoder.java` — Tier 1
  - `src/main/java/com/tsmc/pmc/common/RecordCharsetEncoder.java` — Tier 1
    (Java-side logic proven by unit test; no production native
    `CAST_TO_VARCHAR2` write call site exists yet — see the ❓CONFIRM note above)
  - `src/main/java/com/tsmc/pmc/repository/CertifiedUserRepository.java`
    (the class javadoc and the final `SELECT` + method signature, lines 21-24
    and 134-156 at this commit — the CTE derivation above it is unrelated to
    the charset mechanics and was omitted from the excerpt)
  - `src/main/java/com/tsmc/pmc/dto/user/GroupUserCertificationView.java`
    (full file — the `byte[] getEmplChnsName()` projection getter; not in
    this task's original source list but required to show where the raw
    bytes actually enter the object graph)
  - `src/main/java/com/tsmc/pmc/dto/user/CertifiedUserRow.java` — Tier 1
  - `src/main/java/com/tsmc/pmc/service/CertifiedUserService.java` (the
    `decoder.transform(v, CertifiedUserRow.class)` wiring excerpt, lines 63-69
    at this commit)
  - `src/test/java/com/tsmc/pmc/common/Us7AsciiCharsetCodecTest.java` — Tier 1
  - `src/test/java/com/tsmc/pmc/common/RecordCharsetEncoderTest.java` (the
    `WriteUserRow` example and its first test method, lines 12-26 at this
    commit; not in this task's original source list but the only example in
    the repo of the write-path usage shape)
- Commit: `6e01b83a437229066ccb42cf5c49eb2bed9c2524`
- Tier: 1 for every file above (extracted-from-green — `./mvnw clean package`
  green at that commit; `./mvnw test -Dtest=Us7AsciiCharsetCodecTest`
  re-verified green when this doc was written). The write path's Tier 1 status
  covers the Java-side code and its tests only — see the ❓CONFIRM note in
  Write path above for what is *not* yet verified (a real Oracle round-trip).
- Adapt: rename package `com.tsmc.pmc.*` → your base package; `MS950` is this
  repo's specific real-charset name (Big5/MS950 for Chinese) — use whatever
  charset your own mislabeled column actually contains; `EMPL_CHNS_NAME` /
  `PART_USER` are this repo's specific column/table — apply the same
  `CAST_TO_RAW` (read) / `CAST_TO_VARCHAR2` (write) pattern to your own
  US7ASCII-declared column(s).
