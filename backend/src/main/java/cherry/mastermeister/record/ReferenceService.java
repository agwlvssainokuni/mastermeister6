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

import cherry.mastermeister.audit.BulkReads;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.TargetErrors;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.connection.value.ValueReader;
import cherry.mastermeister.customization.Label;
import cherry.mastermeister.record.RecordTables.Target;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** 参照先の行を検索する（REC-031）。 */
@Service
class ReferenceService {

    /**
     * 検索の条件。参照先のテーブルの名前は受け取らない。
     *
     * @param column 値を選びたい列
     * @param fixed 変えられない列の今の値。この値と合う行だけを出す
     */
    record Request(String schema, String table, String column, Map<String, String> fixed, String text, Integer page) {}

    /** @param sets この値が入る列。見出しの列なら null */
    record Column(String name, Label label, String remarks, ValueType valueType, String sets) {}

    /** @param rows columns と同じ順の値 */
    record Page(List<Column> columns, List<List<String>> rows, int page, boolean hasNext) {}

    private static final int SIZE = 20;
    private static final int MAX_PAGE = 1_000;
    private static final int MAX_TEXT = 200;
    private static final Set<ValueType> SEARCHABLE =
            EnumSet.of(ValueType.STRING, ValueType.INTEGER, ValueType.DECIMAL, ValueType.UUID);

    private final RecordTables tables;
    private final TargetDatabases databases;
    private final BulkReads bulkReads;
    private final AppProperties properties;

    ReferenceService(RecordTables tables, TargetDatabases databases, BulkReads bulkReads, AppProperties properties) {
        this.tables = tables;
        this.databases = databases;
        this.bulkReads = bulkReads;
        this.properties = properties;
    }

    Page search(long userId, long connectionId, Request request) {
        Target target = tables.require(userId, connectionId, request.schema(), request.table());
        Reference reference =
                request.column() == null ? null : target.references().get(request.column());
        if (reference == null) {
            throw ApiException.notFound();
        }
        int page = request.page() == null ? 1 : request.page();
        if (page < 1 || page > MAX_PAGE) {
            throw ApiException.validation("page", FieldError.OUT_OF_RANGE);
        }
        List<ColumnMeta> selected = Stream.concat(reference.refColumns().stream(), reference.labels().stream())
                .toList();
        Sql sql = select(target.dialect(), reference, selected, request)
                .append(" LIMIT " + (SIZE + 1) + " OFFSET " + (page - 1) * SIZE);
        List<List<String>> rows;
        try {
            rows = databases.run(
                    target.connection(),
                    connection -> read(
                            connection,
                            target.dialect(),
                            sql,
                            selected,
                            reference.refColumns().size()));
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, false);
        }
        boolean hasNext = rows.size() > SIZE;
        List<List<String>> shown = hasNext ? rows.subList(0, SIZE) : rows;
        bulkReads.check(userId, connectionId, nameOf(reference), shown.size());
        return new Page(columns(reference, selected), shown, page, hasNext);
    }

    private static String nameOf(Reference reference) {
        return reference.target().table().schema() + "."
                + reference.target().table().name();
    }

    private static List<Column> columns(Reference reference, List<ColumnMeta> selected) {
        List<Column> result = new ArrayList<>();
        for (int i = 0; i < selected.size(); i++) {
            ColumnMeta column = selected.get(i);
            result.add(new Column(
                    column.name(),
                    reference.target().labelOf(column),
                    column.remarks(),
                    column.valueType(),
                    i < reference.columns().size() ? reference.columns().get(i) : null));
        }
        return result;
    }

    private static Sql select(Dialect dialect, Reference reference, List<ColumnMeta> selected, Request request) {
        Sql sql = new Sql()
                .append("SELECT "
                        + selected.stream()
                                .map(column -> ValueReader.expression(dialect, column.name(), column.valueType()))
                                .collect(Collectors.joining(", ")))
                .append(" FROM "
                        + dialect.qualified(
                                reference.target().table().schema(),
                                reference.target().table().name()));
        // 値が NULL の行は、選んでも意味が無い
        String separator = " WHERE ";
        for (ColumnMeta column : reference.refColumns()) {
            sql.append(separator + dialect.quote(column.name()) + " IS NOT NULL");
            separator = " AND ";
        }
        fixed(dialect, reference, request, sql);
        text(dialect, selected, request.text(), sql);
        List<String> order = selected.stream()
                .filter(column -> SEARCHABLE.contains(column.valueType())
                        || reference.refColumns().contains(column))
                .map(column -> dialect.orderBy(dialect.quote(column.name()), true))
                .toList();
        return sql.append(" ORDER BY " + String.join(", ", order));
    }

    private static void fixed(Dialect dialect, Reference reference, Request request, Sql sql) {
        if (request.fixed() == null) {
            return;
        }
        List<FieldError> errors = new ArrayList<>();
        request.fixed().forEach((name, text) -> {
            int index = reference.columns().indexOf(name);
            ColumnMeta column = index < 0 ? null : reference.refColumns().get(index);
            ValueParser.Result value = column == null ? null : ValueParser.parse(column, text);
            if (value == null || !value.isValid()) {
                errors.add(new FieldError("fixed", FieldError.INVALID_VALUE));
            } else if (value.value() != null) {
                sql.append(" AND " + dialect.quote(column.name()) + " = ").value(value.value());
            } else {
                // 変えられない列が NULL なら、どの行を選んでも合わない
                sql.append(" AND 1 = 0");
            }
        });
        if (!errors.isEmpty()) {
            throw ApiException.validation(List.of(errors.getFirst()));
        }
    }

    private static void text(Dialect dialect, List<ColumnMeta> selected, String text, Sql sql) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (text.length() > MAX_TEXT) {
            throw ApiException.validation("text", FieldError.TOO_LONG);
        }
        if (text.indexOf('\0') >= 0) {
            throw ApiException.validation("text", FieldError.INVALID_CHARACTER);
        }
        String pattern =
                "%" + text.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        String separator = " AND (";
        for (ColumnMeta column : selected) {
            if (SEARCHABLE.contains(column.valueType())) {
                String quoted = dialect.quote(column.name());
                String operand = column.valueType() == ValueType.STRING
                        ? dialect.likeOperand(quoted, column.typeName())
                        : dialect.castToText(quoted);
                sql.append(separator + "LOWER(" + operand + ") LIKE LOWER(")
                        .value(pattern)
                        .append(") ESCAPE '!'");
                separator = " OR ";
            }
        }
        // 検索できる列が1つも無ければ、何も当たらない
        sql.append(separator.equals(" OR ") ? ")" : " AND 1 = 0");
    }

    private List<List<String>> read(
            Connection connection, Dialect dialect, Sql sql, List<ColumnMeta> selected, int valueColumns)
            throws SQLException {
        try (PreparedStatement statement =
                        sql.prepare(connection, dialect, properties.target().statementTimeout());
                ResultSet rs = statement.executeQuery()) {
            List<List<String>> rows = new ArrayList<>();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 0; i < selected.size(); i++) {
                    String value =
                            ValueReader.read(dialect, rs, i + 1, selected.get(i).valueType());
                    // 値の列は、そのまま入れるので切らない
                    row.add(i < valueColumns ? value : shorten(value));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    private static String shorten(String value) {
        return value == null || value.codePointCount(0, value.length()) <= MAX_TEXT
                ? value
                : value.substring(0, value.offsetByCodePoints(0, MAX_TEXT)) + "…";
    }
}
