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
