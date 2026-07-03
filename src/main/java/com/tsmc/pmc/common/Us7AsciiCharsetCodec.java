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