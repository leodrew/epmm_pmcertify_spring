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
