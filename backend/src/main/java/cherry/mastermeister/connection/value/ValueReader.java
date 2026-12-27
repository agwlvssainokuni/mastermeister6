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

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.function.Function;

/** 対象DB の値を、やり取りする文字の形に直す（REC-004）。 */
public final class ValueReader {

    private static final DateTimeFormatter TIME = new DateTimeFormatterBuilder()
            .appendPattern("HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .toFormatter();
    private static final DateTimeFormatter DATETIME = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendLiteral('T')
            .append(TIME)
            .toFormatter();

    private ValueReader() {}

    /** SELECT に書く式。バイナリは値を読まない。 */
    public static String expression(Dialect dialect, String column, ValueType type) {
        String quoted = dialect.quote(column);
        return type == ValueType.BINARY ? "CASE WHEN " + quoted + " IS NULL THEN 0 ELSE 1 END" : quoted;
    }

    public static String read(Dialect dialect, ResultSet rs, int index, ValueType type) throws SQLException {
        return switch (type) {
            case STRING, UUID, OTHER -> rs.getString(index);
            case INTEGER -> {
                BigDecimal value = rs.getBigDecimal(index);
                yield value == null ? null : value.toBigInteger().toString();
            }
            case DECIMAL -> {
                try {
                    BigDecimal value = rs.getBigDecimal(index);
                    yield value == null ? null : value.toPlainString();
                } catch (SQLException | NumberFormatException e) {
                    // NaN など、10 進で表せない値
                    yield rs.getString(index);
                }
            }
            case BOOLEAN -> {
                boolean value = rs.getBoolean(index);
                yield rs.wasNull() ? null : Boolean.toString(value);
            }
            case DATE ->
                temporal(
                        rs, index, (r, i) -> r.getObject(i, LocalDate.class), DateTimeFormatter.ISO_LOCAL_DATE::format);
            case TIME -> temporal(rs, index, (r, i) -> r.getObject(i, LocalTime.class), TIME::format);
            case DATETIME -> temporal(rs, index, (r, i) -> r.getObject(i, LocalDateTime.class), DATETIME::format);
            case DATETIME_TZ ->
                temporal(
                        rs,
                        index,
                        dialect::readInstant,
                        value -> DATETIME.format(value.withOffsetSameInstant(ZoneOffset.UTC)) + "Z");
            case BINARY -> rs.getInt(index) == 0 ? null : "";
        };
    }

    private interface Getter<T> {
        T get(ResultSet rs, int index) throws SQLException;
    }

    private static <T> String temporal(ResultSet rs, int index, Getter<T> getter, Function<T, String> format)
            throws SQLException {
        try {
            T value = getter.get(rs, index);
            // MariaDB のドライバーは 0000-00-00 を NULL として返す。本当の NULL なら、文字で読んでも NULL になる
            return value == null ? rs.getString(index) : format.apply(value);
        } catch (SQLException | DateTimeException e) {
            // MySQL の 0000-00-00 など、日時として読めない値。そのセルだけ文字のまま出す
            return rs.getString(index);
        }
    }
}
