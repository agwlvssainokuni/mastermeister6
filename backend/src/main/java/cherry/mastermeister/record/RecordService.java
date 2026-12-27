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
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.record.RecordTables.Target;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** データの表示（REC-001〜005）。 */
@Service
class RecordService {

    static final int DEFAULT_SIZE = 50;
    private static final Set<Integer> SIZES = Set.of(20, 50, 100, 200);
    private static final int MAX_PAGE = 1_000_000;

    record Page(List<RecordRow> items, int page, int size, long total, String definitionVersion) {}

    private final RecordTables tables;
    private final TargetDatabases databases;
    private final AuditService audit;
    private final AppProperties properties;

    RecordService(RecordTables tables, TargetDatabases databases, AuditService audit, AppProperties properties) {
        this.tables = tables;
        this.databases = databases;
        this.audit = audit;
        this.properties = properties;
    }

    RecordDefinition definition(long userId, long connectionId, String schema, String table) {
        return RecordDefinition.of(
                tables.require(userId, connectionId, schema, table).table());
    }

    Page search(
            long userId,
            long connectionId,
            String schema,
            String table,
            RecordQuery query,
            Integer page,
            Integer size) {
        Target target = tables.require(userId, connectionId, schema, table);
        int pageNumber = page == null ? 1 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageNumber < 1 || pageNumber > MAX_PAGE) {
            throw ApiException.validation("page", FieldError.OUT_OF_RANGE);
        }
        if (!SIZES.contains(pageSize)) {
            throw ApiException.validation("size", FieldError.INVALID_VALUE);
        }
        Dialect dialect = target.dialect();
        Sql from = new Sql()
                .append(" FROM " + dialect.qualified(schema, table))
                .append(query.whereClause(dialect, target.table()));
        String order = query.orderByClause(dialect, target.table());
        String version = RecordDefinition.of(target.table()).version();
        Page result;
        try {
            result = databases.run(target.connection(), connection -> {
                long total = count(connection, dialect, from);
                long offset = (long) (pageNumber - 1) * pageSize;
                List<RecordRow> items =
                        offset >= total ? List.of() : read(connection, target, from, order, pageSize, offset);
                return new Page(items, pageNumber, pageSize, total, version);
            });
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, query.handwritten());
        }
        if (result.items().size() >= properties.audit().bulkAccessThreshold()) {
            audit.success(AuditEntry.of(AuditType.BULK_DATA_READ, userId)
                    .connection(connectionId)
                    .target(target.name())
                    .with("rows", result.items().size()));
        }
        return result;
    }

    private long count(Connection connection, Dialect dialect, Sql from) throws SQLException {
        try (PreparedStatement statement = prepare(connection, "SELECT COUNT(*)" + from.text())) {
            from.bind(dialect, statement);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private List<RecordRow> read(Connection connection, Target target, Sql from, String order, int limit, long offset)
            throws SQLException {
        Dialect dialect = target.dialect();
        String sql = "SELECT " + RecordRow.select(dialect, target.table()) + from.text() + order + " LIMIT ? OFFSET ?";
        try (PreparedStatement statement = prepare(connection, sql)) {
            int next = from.bind(dialect, statement);
            statement.setInt(next, limit);
            statement.setLong(next + 1, offset);
            try (ResultSet rs = statement.executeQuery()) {
                List<RecordRow> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(RecordRow.read(dialect, rs, target.table(), false));
                }
                return rows;
            }
        }
    }

    /** 主キーで1行の全文を返す（REC-005）。 */
    RecordRow get(long userId, long connectionId, String schema, String table, Map<String, String> key) {
        Target target = tables.require(userId, connectionId, schema, table);
        if (target.table().rowRestriction() != null) {
            throw ApiException.notFound();
        }
        List<FieldError> errors = new ArrayList<>();
        RecordKey recordKey = RecordKey.parse(target.table(), key, errors);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        try {
            return databases.run(
                    target.connection(),
                    connection -> recordKey
                            .find(connection, target, false, properties.target().statementTimeout())
                            .orElseThrow(ApiException::notFound));
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, false);
        }
    }

    private PreparedStatement prepare(Connection connection, String sql) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        statement.setQueryTimeout((int) properties.target().statementTimeout().toSeconds());
        return statement;
    }
}
