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
package cherry.mastermeister.query;

import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.connection.Deadline;
import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.TargetErrors;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.value.ValueReader;
import cherry.mastermeister.query.sql.BoundQuery;
import cherry.mastermeister.query.sql.Rejection;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 確かめた SQL を、書き込みのできないトランザクションで実行する（QRY-003）。最後は必ず取り消す。 */
@Component
class QueryRunner {

    record ResultColumn(String name, ValueType valueType) {}

    /** 結果の受け取り先 */
    interface Sink {
        void columns(List<ResultColumn> columns) throws IOException;

        void row(List<String> values) throws IOException;
    }

    private static final int MAX_MESSAGE = 500;

    private final TargetDatabases databases;
    private final AppProperties properties;

    QueryRunner(TargetDatabases databases, AppProperties properties) {
        this.databases = databases;
        this.properties = properties;
    }

    /**
     * @param sql 利用者が書いた SQL。誤りの位置を示すために使う
     * @param skip 読み飛ばす行の数
     * @param limit 受け取り先に渡す行の数の上限
     */
    void run(TargetConnection target, String schema, String sql, BoundQuery query, int skip, int limit, Sink sink) {
        Dialect dialect = target.getDbType().dialect();
        try {
            databases.runInTransaction(target, dialect::beginReadOnly, connection -> {
                // テーブルには完全な名前を付けてあるが、関数と型のために切り替える
                dialect.switchSchema(connection, schema);
                dialect.limitTime(connection, properties.target().statementTimeout());
                try {
                    read(connection, dialect, query, skip, limit, sink);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return null;
            });
        } catch (SQLException e) {
            throw failure(target.getId(), dialect, e, sql, query);
        }
    }

    private void read(Connection connection, Dialect dialect, BoundQuery query, int skip, int limit, Sink sink)
            throws SQLException, IOException {
        try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
            statement.setEscapeProcessing(false);
            statement.setQueryTimeout(
                    (int) properties.target().statementTimeout().toSeconds());
            int max = skip + limit;
            statement.setMaxRows(max);
            // 上限の行の数より大きい値は、断るドライバーがある
            statement.setFetchSize(Math.min(dialect.streamingFetchSize(), max));
            for (int i = 0; i < query.values().size(); i++) {
                dialect.bind(statement, i + 1, query.values().get(i));
            }
            Deadline deadline = Deadline.after(properties.target().statementTimeout());
            try (ResultSet rs = statement.executeQuery()) {
                List<ResultColumn> columns = columns(dialect, rs.getMetaData());
                sink.columns(columns);
                for (int number = 1; rs.next(); number++) {
                    deadline.check();
                    if (number <= skip) {
                        continue;
                    }
                    List<String> values = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        values.add(ValueReader.readResult(
                                dialect, rs, i + 1, columns.get(i).valueType()));
                    }
                    sink.row(values);
                }
            }
        }
    }

    private static List<ResultColumn> columns(Dialect dialect, ResultSetMetaData meta) throws SQLException {
        List<ResultColumn> result = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            result.add(new ResultColumn(
                    meta.getColumnLabel(i),
                    dialect.classify(meta.getColumnType(i), meta.getColumnTypeName(i), meta.getPrecision(i))));
        }
        return result;
    }

    /** SQL のせいで失敗したら、対象DB の文言を返す（QRY-012）。書いた本人にしか見せない。 */
    private static ApiException failure(
            long connectionId, Dialect dialect, SQLException e, String sql, BoundQuery query) {
        String state = String.valueOf(e.getSQLState());
        boolean lost = state.startsWith("08")
                || e instanceof SQLNonTransientConnectionException
                || e instanceof SQLRecoverableException;
        if (lost || TargetErrors.isTimeout(e)) {
            return TargetErrors.reading(connectionId, e, false);
        }
        String message = dialect.errorMessage(e);
        Map<String, Object> details = new HashMap<>();
        details.put(
                "databaseMessage", message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) + "…" : message);
        int position = dialect.errorPosition(e);
        if (position > 0) {
            details.putAll(Rejection.lineAndColumn(sql, query.originalPosition(position - 1)));
        }
        return new ApiException(ErrorCode.SQL_FAILED, List.of(), details, null);
    }
}
