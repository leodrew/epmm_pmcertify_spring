package com.tsmc.pmc.common;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Two entry points:
 *   decode(byte[], charset)  ??v21 ??preferred, used when SQL returned RAW bytes
 *   decode(String, charset)  ??v19 ??fallback, used when bytes survived as ISO-8859-1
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
     * UTL_RAW.CAST_TO_RAW in your SELECT ??the byte[] overload is the cure.
     */
    public static String decode(String raw, String charsetName) {
        if (raw == null) return null;
        if (raw.isEmpty()) return "";
        byte[] iso = raw.getBytes(StandardCharsets.ISO_8859_1);
        return new String(iso, Charset.forName(charsetName));
    }
}