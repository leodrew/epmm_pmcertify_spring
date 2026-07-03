package com.tsmc.pmc.support;

import com.tsmc.pmc.common.CharsetEncode;
import com.tsmc.pmc.common.RecordCharsetEncoder;
import com.tsmc.pmc.common.Us7AsciiCharsetCodec;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regression: the encoder must be able to read accessors of NON-PUBLIC records
 * declared outside com.tsmc.pmc.common — accessor methods are public, but the
 * declaring class isn't, so reflection needs setAccessible (same trap the
 * decoder already guards against).
 */
class RecordCharsetEncoderCrossPackageTest {

    /** Package-private record in a DIFFERENT package than the encoder. */
    record ForeignWriteRow(String emplId, @CharsetEncode("MS950") String emplChnsName) {}

    @Test
    void nonPublicRecordInOtherPackage_isEncodable() {
        Map<String, Object> params = new RecordCharsetEncoder()
                .toParams(new ForeignWriteRow("T123456", "王小明"));

        assertThat(params.get("emplId")).isEqualTo("T123456");
        assertThat(Us7AsciiCharsetCodec.decode((byte[]) params.get("emplChnsName"), "MS950"))
                .isEqualTo("王小明");
    }
}
