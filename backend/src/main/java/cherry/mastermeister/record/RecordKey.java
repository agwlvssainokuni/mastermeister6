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
package cherry.mastermeister.record;

import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.record.RecordTables.Target;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** 1行を指す主キーの値（REC-022）。主キーの列が、過不足なくそろっているものだけを作る。 */
record RecordKey(Map<String, Object> values) {

    /** 後ろを空白で埋める、固定長の文字の型 */
    private static final Set<String> PADDED = Set.of("bpchar", "char", "character", "nchar");

    static RecordKey parse(RecordTable table, Map<String, String> key, List<FieldError> errors) {
        Set<String> names = table.primaryKey().stream().map(ColumnMeta::name).collect(Collectors.toSet());
        if (key == null || !key.keySet().equals(names)) {
            errors.add(new FieldError("key", FieldError.INVALID_VALUE));
            return null;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (ColumnMeta column : table.primaryKey()) {
            String text = key.get(column.name());
            ValueParser.Result parsed = ValueParser.parse(column, text);
            if (parsed.value() == null) {
                errors.add(new FieldError(
                        "key." + column.name(), parsed.reason() == null ? FieldError.REQUIRED : parsed.reason()));
            }
            values.put(column.name(), parsed.value());
        }
        return new RecordKey(values);
    }

    /** 書き方の違い（1 と 1.0、固定長の文字の後ろの空白）を除いて、主キーを比べるための形 */
    List<Object> identity(RecordTable table) {
        List<Object> result = new ArrayList<>();
        for (ColumnMeta column : table.primaryKey()) {
            Object value = values.get(column.name());
            result.add(
                    switch (value) {
                        case BigDecimal decimal -> decimal.stripTrailingZeros();
                        case String text
                        when PADDED.contains(column.typeName().toLowerCase(Locale.ROOT)) -> text.stripTrailing();
                        case java.time.OffsetDateTime instant -> instant.toInstant();
                        default -> value;
                    });
        }
        return result;
    }

    /** {@code WHERE} から始まる句 */
    Sql where(Dialect dialect) {
        return new Sql().append(" WHERE ").append(condition(dialect));
    }

    /** この行だけに当たる条件。かっこで囲んである */
    Sql condition(Dialect dialect) {
        Sql sql = new Sql();
        values.forEach((name, value) -> sql.append(sql.isEmpty() ? "(" : " AND ")
                .append(dialect.quote(name) + " = ")
                .value(value));
        return sql.append(")");
    }

    /** @param lock 読んだ行を、トランザクションの終わりまで排他するか */
    Optional<RecordRow> find(Connection connection, Target target, boolean lock, Duration timeout) throws SQLException {
        Dialect dialect = target.dialect();
        Sql sql = new Sql()
                .append("SELECT " + RecordRow.select(dialect, target.table()) + " FROM "
                        + dialect.qualified(
                                target.table().table().schema(),
                                target.table().table().name()))
                .append(where(dialect))
                .append(lock ? " FOR UPDATE" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql.text())) {
            statement.setQueryTimeout((int) timeout.toSeconds());
            sql.bind(dialect, statement);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? Optional.of(RecordRow.read(dialect, rs, target.table())) : Optional.empty();
            }
        }
    }
}
