/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cherry.mastermeister.connection.value;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import java.math.BigDecimal;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 値の検証（REC-022）。 */
class ValueParserTest {

    private static ColumnMeta column(
            ValueType type, String typeName, Integer length, Integer precision, Integer scale) {
        return new ColumnMeta("c", typeName, type, length, precision, scale, true, null, false, false, null, null);
    }

    private static String reason(ColumnMeta column, String text) {
        ValueParser.Result result = ValueParser.parse(column, text);
        return result.isValid() ? "OK" : result.reason();
    }

    @ParameterizedTest
    @CsvSource({
        "int4, 2147483647, OK",
        "int4, 2147483648, OUT_OF_RANGE",
        "INTEGER, -2147483649, OUT_OF_RANGE",
        "int8, 9223372036854775807, OK",
        "int8, 9223372036854775808, OUT_OF_RANGE",
        "BIGINT UNSIGNED, 18446744073709551615, OK",
        "BIGINT UNSIGNED, -1, OUT_OF_RANGE",
        "TINYINT, 128, OUT_OF_RANGE",
        "TINYINT UNSIGNED, 255, OK",
        "MEDIUMINT, 8388607, OK",
        "SMALLINT, 32768, OUT_OF_RANGE",
        "int4, 1.5, INVALID_VALUE",
        "int4, １, INVALID_VALUE",
        "int4, 1e3, INVALID_VALUE",
    })
    void 整数は_型の範囲で確かめる(String type, String text, String expected) {
        assertThat(reason(column(ValueType.INTEGER, type, null, null, null), text))
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "1234567890.12, OK",
        "1234567890.120, OK",
        "0.123, TOO_MANY_DIGITS",
        "12345678901, OUT_OF_RANGE",
        "-.5, OK",
        "1e9, OK",
        "1e10, OUT_OF_RANGE",
        "1e999999999, INVALID_VALUE",
        "NaN, INVALID_VALUE",
        "'1,000', INVALID_VALUE",
    })
    void 小数は_桁数で確かめる(String text, String expected) {
        assertThat(reason(column(ValueType.DECIMAL, "numeric", null, 12, 2), text))
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "DATE, 2026-02-28, OK",
        "DATE, 2026-02-29, INVALID_VALUE",
        "DATE, 26-02-28, INVALID_VALUE",
        "DATE, +12026-02-28, INVALID_VALUE",
        "TIME, 23:59:59, OK",
        "TIME, 24:00:00, INVALID_VALUE",
        "DATETIME, 2026-12-27T09:30:00.123, OK",
        "DATETIME, 2026-12-27 09:30:00, OK",
        "DATETIME, 2026-12-27T09:30:00.1234, TOO_MANY_DIGITS",
        "DATETIME, 2026-12-27T09:30:00Z, INVALID_VALUE",
        "DATETIME_TZ, 2026-12-27T00:30:00Z, OK",
        "DATETIME_TZ, 2026-12-27T00:30:00, INVALID_VALUE",
        "BOOLEAN, true, OK",
        "BOOLEAN, 1, INVALID_VALUE",
        "UUID, 0b0c0d0e-0000-4000-8000-0000000000ff, OK",
        "UUID, 0b0c0d0e, INVALID_VALUE",
        "BINARY, x, NOT_ALLOWED",
    })
    void ほかの型(ValueType type, String text, String expected) {
        assertThat(reason(column(type, "x", null, null, 3), text)).isEqualTo(expected);
    }

    @Test
    void 文字数は_Unicode_の文字で数え_空の文字は文字の列だけで残る() {
        ColumnMeta text = column(ValueType.STRING, "varchar", 3, null, null);
        assertThat(reason(text, "𠮷野家")).isEqualTo("OK");
        assertThat(reason(text, "𠮷野家だ")).isEqualTo("TOO_LONG");
        assertThat(reason(text, "a\0")).isEqualTo("INVALID_CHARACTER");
        assertThat(ValueParser.parse(text, "").value()).isEqualTo("");
        assertThat(ValueParser.parse(text, null)).isEqualTo(new ValueParser.Result(null, null));
        assertThat(ValueParser.parse(column(ValueType.DATE, "date", null, null, null), ""))
                .isEqualTo(new ValueParser.Result(null, null));
    }

    @Test
    void 数は_書き方が違っても同じとみなす() {
        assertThat(ValueParser.same(new BigDecimal("1.0"), new BigDecimal("1"))).isTrue();
        assertThat(ValueParser.same(BigInteger.ONE, BigInteger.TWO)).isFalse();
    }
}
