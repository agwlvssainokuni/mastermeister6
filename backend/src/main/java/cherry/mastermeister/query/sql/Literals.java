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
package cherry.mastermeister.query.sql;

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.connection.value.ValueReader;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** 値を SQL に直接書く形にする（QRY-021）。 */
final class Literals {

    static final String INSTANT_TYPE = "TIMESTAMP WITH TIME ZONE";

    private Literals() {}

    /** 長さや範囲の決まりは、比べる値には当てはめない。型だけを見る。 */
    static ValueParser.Result parse(ValueType type, String text) {
        ColumnMeta any = new ColumnMeta("", "bigint", type, null, null, null, true, null, false, false, null, null);
        return ValueParser.parse(any, text);
    }

    /** @param value {@link #parse} が返した値 */
    static String write(Dialect dialect, Object value) {
        return switch (value) {
            case BigDecimal number -> number.toPlainString();
            case Number number -> number.toString();
            case Boolean bool -> bool ? "TRUE" : "FALSE";
            case java.time.LocalDate date -> "DATE '" + ValueReader.format(date) + "'";
            case java.time.LocalTime time -> "TIME '" + ValueReader.format(time) + "'";
            case LocalDateTime dateTime -> timestamp(dateTime);
            case OffsetDateTime instant -> {
                LocalDateTime utc =
                        instant.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
                // MySQL では、セッションのタイムゾーンを UTC にそろえてある
                yield dialect.catalogIsSchema()
                        ? timestamp(utc)
                        : "CAST('" + ValueReader.format(utc).replace('T', ' ') + "+00:00' AS " + INSTANT_TYPE + ")";
            }
            default -> dialect.stringLiteral(value.toString());
        };
    }

    private static String timestamp(LocalDateTime value) {
        return "TIMESTAMP '" + ValueReader.format(value).replace('T', ' ') + "'";
    }
}
