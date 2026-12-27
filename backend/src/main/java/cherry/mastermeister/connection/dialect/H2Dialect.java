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
package cherry.mastermeister.connection.dialect;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** TCP のサーバーとして動く H2。ファイルやメモリの H2 には接続しない（CON-001）。 */
public class H2Dialect implements Dialect {

    @Override
    public int defaultPort() {
        return 9092;
    }

    /** H2 では、サーバーの中のパス（{@code ~/sales}）か {@code mem:名前} がデータベースの名前になる。 */
    @Override
    public Pattern databasePattern() {
        return Pattern.compile("(mem:)?[A-Za-z0-9._~/-]+");
    }

    @Override
    public String jdbcUrl(String host, int port, String database) {
        return "jdbc:h2:tcp://" + host + ":" + port + "/" + database;
    }

    @Override
    public Map<String, String> fixedParameters() {
        return Map.of();
    }

    @Override
    public Set<String> forbiddenParameters() {
        return Set.of(
                "init",
                "trace_level_file",
                "trace_level_system_out",
                "database_event_listener",
                "auto_server",
                "script",
                "authrealm",
                "authenticator",
                "cipher",
                "ifexists",
                "forbid_creation");
    }

    @Override
    public String initialSql() {
        return "SET TIME ZONE 'UTC'";
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return schema.equals("INFORMATION_SCHEMA");
    }

    @Override
    public void switchSchema(Connection connection, String schema) throws SQLException {
        connection.setSchema(schema);
    }

    /** 後ろに付いている、SQL の全文と番号を除く。 */
    @Override
    public String errorMessage(SQLException e) {
        return String.valueOf(e.getMessage()).replaceFirst("(?s);? SQL statement:.*", "");
    }

    @Override
    public SqlSyntax syntax() {
        return new SqlSyntax(false, false, false, true, false, true, false, false);
    }

    @Override
    public String foldName(String name) {
        return name.toUpperCase(Locale.ENGLISH);
    }

    @Override
    public Optional<WriteFailure> classifyWriteFailure(SQLException e) {
        return switch (e.getErrorCode()) {
            case 23506 -> Optional.of(WriteFailure.REFERENCE_NOT_FOUND);
            case 23503 -> Optional.of(WriteFailure.REFERENCED);
            case 90096 -> Optional.of(WriteFailure.DENIED_BY_DATABASE);
            default -> Dialect.super.classifyWriteFailure(e);
        };
    }

    @Override
    public ConnectFailure classifyConnectFailure(SQLException e) {
        return switch (e.getErrorCode()) {
            case 28000 -> ConnectFailure.AUTHENTICATION_FAILED;
            case 90146, 90149, 90013 -> ConnectFailure.DATABASE_NOT_FOUND;
            case 90067 -> ConnectFailure.HOST_UNREACHABLE;
            default -> Dialect.super.classifyConnectFailure(e);
        };
    }
}
