package com.tsmc.pmc.common;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordCharsetEncoderTest {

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

    @Test
    void nullAnnotatedComponent_staysNull() {
        Map<String, Object> params = encoder.toParams(new WriteUserRow("T123456", null));
        assertThat(params.get("emplChnsName")).isNull();
    }

    @Test
    void nonRecord_isRejected() {
        assertThatThrownBy(() -> encoder.toParams("not a record"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RecordCharsetEncoder.toParams.failed.");
    }

    @Test
    void unmappableCharacter_propagatesStrictFailure() {
        assertThatThrownBy(() -> encoder.toParams(new WriteUserRow("T1", "王🚀")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Us7AsciiCharsetCodec.encode.failed.");
    }
}
