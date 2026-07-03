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
