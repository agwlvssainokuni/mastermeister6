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
import cherry.mastermeister.common.csv.CsvWriter;
import cherry.mastermeister.common.csv.Spool;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.connection.Deadline;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.TargetErrors;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.value.ValueReader;
import cherry.mastermeister.record.RecordTable.RecordColumn;
import cherry.mastermeister.record.RecordTables.Target;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 絞り込んだ全件を CSV にする（REC-040）。 */
@Service
class RecordExportService {

    /** @param guardFormulas 数式として動く文字の先頭に {@code '} を付けるか。省くと付けない */
    record ExportRequest(
            String schema,
            String table,
            List<RecordQuery.Condition> conditions,
            String where,
            List<RecordQuery.Sort> sort,
            String orderBy,
            Boolean guardFormulas) {}

    private final RecordTables tables;
    private final TargetDatabases databases;
    private final AuditService audit;
    private final AppProperties properties;

    RecordExportService(RecordTables tables, TargetDatabases databases, AuditService audit, AppProperties properties) {
        this.tables = tables;
        this.databases = databases;
        this.audit = audit;
        this.properties = properties;
    }

    /** すべて書き終えたものを返す。閉じるのは呼び出し元 */
    Spool export(long userId, long connectionId, ExportRequest request) throws IOException {
        Target target = tables.require(userId, connectionId, request.schema(), request.table());
        AuditEntry entry = AuditEntry.of(AuditType.RECORDS_EXPORTED, userId)
                .connection(connectionId)
                .target(target.name());
        RecordQuery query = new RecordQuery(request.conditions(), request.where(), request.sort(), request.orderBy());
        Spool spool = new Spool();
        boolean done = false;
        try {
            long rows = export(connectionId, target, query, Boolean.TRUE.equals(request.guardFormulas()), spool);
            audit.success(entry.with("rows", rows));
            done = true;
            return spool;
        } catch (ApiException e) {
            audit.failure(entry, e.code().name());
            throw e;
        } finally {
            if (!done) {
                spool.close();
            }
        }
    }

    private long export(long connectionId, Target target, RecordQuery query, boolean guard, Spool spool) {
        Dialect dialect = target.dialect();
        Sql from = new Sql().append(" FROM " + target.sqlName()).append(query.whereClause(dialect, target.table()));
        String order = query.orderByClause(dialect, target.table());
        try {
            return databases.runInTransaction(target.connection(), RecordExportService::begin, connection -> {
                dialect.limitTime(connection, properties.target().statementTimeout());
                long count = count(connection, dialect, from);
                int max = properties.csv().maxExportRows();
                if (count > max) {
                    throw tooMany("TOO_MANY_ROWS", count, max);
                }
                try {
                    write(connection, target, from, order, guard, spool);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return count;
            });
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, query.handwritten());
        }
    }

    /** 数えたときと読むときで、行がずれないようにする。少しずつ受け取るためにも、トランザクションが要る。 */
    private static void begin(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
    }

    static ApiException tooMany(String reason, long count, int max) {
        return new ApiException(
                ErrorCode.CONFLICT, List.of(), Map.of("reason", reason, "count", count, "max", max), null);
    }

    private long count(Connection connection, Dialect dialect, Sql from) throws SQLException {
        try (PreparedStatement statement = new Sql()
                        .append("SELECT COUNT(*)")
                        .append(from)
                        .prepare(connection, dialect, properties.target().statementTimeout());
                ResultSet rs = statement.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void write(Connection connection, Target target, Sql from, String order, boolean guard, Spool spool)
            throws SQLException, IOException {
        Dialect dialect = target.dialect();
        List<RecordColumn> columns = target.table().columns().stream()
                .filter(column -> column.meta().valueType() != ValueType.BINARY)
                .toList();
        CsvWriter csv = new CsvWriter(spool.output());
        csv.row(columns.stream().map(RecordColumn::name).toList());
        // すべての列がバイナリなら、書くものが無い
        String select = columns.isEmpty()
                ? "1"
                : columns.stream()
                        .map(column -> ValueReader.expression(
                                dialect, column.name(), column.meta().valueType()))
                        .collect(Collectors.joining(", "));
        Sql sql = new Sql().append("SELECT " + select).append(from).append(order);
        try (PreparedStatement statement =
                sql.prepare(connection, dialect, properties.target().statementTimeout())) {
            statement.setFetchSize(dialect.streamingFetchSize());
            Deadline deadline = Deadline.after(properties.target().statementTimeout());
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    deadline.check();
                    List<String> values = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        ValueType type = columns.get(i).meta().valueType();
                        String value = ValueReader.read(dialect, rs, i + 1, type);
                        // 負の数にまで付けると、数として扱えなくなる
                        boolean text = type == ValueType.STRING || type == ValueType.OTHER;
                        values.add(guard && text ? CsvWriter.guardFormula(value) : value);
                    }
                    csv.row(values);
                }
            }
        }
        csv.flush();
    }
}
