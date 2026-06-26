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