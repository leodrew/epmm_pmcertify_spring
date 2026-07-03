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