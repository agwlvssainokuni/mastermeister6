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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.AccessService.Access;
import cherry.mastermeister.permission.TableAccess;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** データの表示（REC-001〜003）。 */
@Service
public class RecordService {

    static final int DEFAULT_SIZE = 50;
    private static final Set<Integer> SIZES = Set.of(20, 50, 100, 200);
    private static final int MAX_PAGE = 1_000_000;

    /** 一覧で返す文字の長さの上限。全文は1行の詳細で読む */
    private static final int MAX_TEXT = 1000;

    public record Sort(String column, boolean descending) {}

    /** @param key 主キーの値。主キーで行を指せないテーブルでは null */
    public record Row(Map<String, String> key, Map<String, String> values, List<String> truncated) {}

    public record Page(List<Row> items, int page, int size, long total) {}

    private final AccessService accessService;
    private final TargetDatabases databases;
    private final AuditService audit;
    private final AppProperties properties;

    RecordService(
            AccessService accessService, TargetDatabases databases, AuditService audit, AppProperties properties) {
        this.accessService = accessService;
        this.databases = databases;
        this.audit = audit;
        this.properties = properties;
    }

    public Page search(
            long userId, long connectionId, String schema, String table, List<Sort> sorts, Integer page, Integer size) {
        Access access = accessService.require(userId, connectionId);
        TableAccess tableAccess = access.require(schema, table);
        int pageNumber = page == null ? 1 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageNumber < 1 || pageNumber > MAX_PAGE) {
            throw ApiException.validation("page", FieldError.OUT_OF_RANGE);
        }
        if (!SIZES.contains(pageSize)) {
            throw ApiException.validation("size", FieldError.INVALID_VALUE);
        }
        Dialect dialect = access.connection().getDbType().dialect();
        List<ColumnMeta> columns = tableAccess.readableColumns();
        String from = " FROM " + dialect.qualified(schema, table);
        String order = orderBy(dialect, tableAccess, sorts);
        Page result;
        try {
            result = databases.run(access.connection(), connection -> {
                long total = count(connection, from);
                long offset = (long) (pageNumber - 1) * pageSize;
                List<Row> items = offset >= total
                        ? List.of()
                        : read(connection, dialect, tableAccess, columns, from + order, pageSize, offset);
                return new Page(items, pageNumber, pageSize, total);
            });
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e);
        }
        if (result.items().size() >= properties.audit().bulkAccessThreshold()) {
            audit.success(AuditEntry.of(AuditType.BULK_DATA_READ, userId)
                    .connection(connectionId)
                    .target(schema + "." + table)
                    .with("rows", result.items().size()));
        }
        return result;
    }

    /** 指定した並びの後ろに主キーを足し、同じ値の行の順が変わらないようにする。 */
    private static String orderBy(Dialect dialect, TableAccess access, List<Sort> sorts) {
        Map<String, Boolean> keys = new LinkedHashMap<>();
        for (Sort sort : sorts) {
            ColumnMeta column = access.readableColumns().stream()
                    .filter(c -> c.name().equals(sort.column()))
                    .findFirst()
                    .orElseThrow(() -> ApiException.validation("sort", FieldError.NOT_ALLOWED));
            if (column.valueType() == ValueType.BINARY || column.valueType() == ValueType.OTHER) {
                throw ApiException.validation("sort", FieldError.NOT_ALLOWED);
            }
            keys.putIfAbsent(column.name(), !sort.descending());
        }
        access.table().primaryKey().stream()
                .filter(column -> column.valueType().isEditable())
                .forEach(column -> keys.putIfAbsent(column.name(), true));
        if (keys.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        keys.forEach((name, ascending) -> parts.add(dialect.orderBy(dialect.quote(name), ascending)));
        return " ORDER BY " + String.join(", ", parts);
    }

    private long count(Connection connection, String from) throws SQLException {
        try (PreparedStatement statement = prepare(connection, "SELECT COUNT(*)" + from);
                ResultSet rs = statement.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private List<Row> read(
            Connection connection,
            Dialect dialect,
            TableAccess access,
            List<ColumnMeta> columns,
            String fromAndOrder,
            int limit,
            long offset)
            throws SQLException {
        String select = String.join(
                ", ",
                columns.stream()
                        .map(column -> ValueReader.expression(dialect, column.name(), column.valueType()))
                        .toList());
        boolean hasKey = access.rowRestriction().isEmpty();
        try (PreparedStatement statement =
                prepare(connection, "SELECT " + select + fromAndOrder + " LIMIT ? OFFSET ?")) {
            statement.setInt(1, limit);
            statement.setLong(2, offset);
            try (ResultSet rs = statement.executeQuery()) {
                List<Row> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(row(dialect, rs, access, columns, hasKey));
                }
                return rows;
            }
        }
    }

    private static Row row(Dialect dialect, ResultSet rs, TableAccess access, List<ColumnMeta> columns, boolean hasKey)
            throws SQLException {
        Map<String, String> full = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            full.put(
                    columns.get(i).name(),
                    ValueReader.read(dialect, rs, i + 1, columns.get(i).valueType()));
        }
        Map<String, String> key = null;
        if (hasKey) {
            key = new LinkedHashMap<>();
            for (ColumnMeta column : access.table().primaryKey()) {
                key.put(column.name(), full.get(column.name()));
            }
        }
        List<String> truncated = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();
        full.forEach((name, value) -> {
            if (value != null && value.length() > MAX_TEXT && value.codePointCount(0, value.length()) > MAX_TEXT) {
                truncated.add(name);
                values.put(name, value.substring(0, value.offsetByCodePoints(0, MAX_TEXT)));
            } else {
                values.put(name, value);
            }
        });
        return new Row(key, values, truncated);
    }

    private PreparedStatement prepare(Connection connection, String sql) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        statement.setQueryTimeout((int) properties.target().statementTimeout().toSeconds());
        return statement;
    }
}
