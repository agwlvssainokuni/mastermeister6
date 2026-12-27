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

import cherry.mastermeister.connection.ValueType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

public class PostgreSqlDialect implements Dialect {

    @Override
    public int defaultPort() {
        return 5432;
    }

    @Override
    public String jdbcUrl(String host, int port, String database) {
        return "jdbc:postgresql://" + host + ":" + port + "/" + database;
    }

    @Override
    public Map<String, String> fixedParameters() {
        // 文字で渡した値を、列の型（uuid・列挙型など）に合わせてサーバーに変換させる
        return Map.of(
                "stringtype",
                "unspecified",
                "connectTimeout",
                "5",
                "ApplicationName",
                "mastermeister",
                // 読み取り専用を、トランザクションだけでなく、接続の間ずっと効かせる
                "readOnlyMode",
                "always");
    }

    @Override
    public Set<String> allowedParameters() {
        return Set.of(
                "sslmode",
                "sslrootcert",
                "sslcert",
                "sslkey",
                "sslnegotiation",
                "channelbinding",
                "gssencmode",
                "tcpkeepalive",
                "sockettimeout",
                "logintimeout",
                "preparethreshold",
                "preparedstatementcachequeries",
                "preparedstatementcachesizemib",
                "targetservertype");
    }

    @Override
    public String initialSql() {
        // 2つ目は既定の値だが、対象DB の設定で変えられていると、文字の中の \\ の意味が変わる
        return "SET TIME ZONE 'UTC'; SET standard_conforming_strings = on";
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return schema.equals("information_schema") || schema.startsWith("pg_");
    }

    @Override
    public void switchSchema(Connection connection, String schema) throws SQLException {
        connection.setSchema(schema);
    }

    @Override
    public String errorMessage(SQLException e) {
        ServerErrorMessage server = serverError(e);
        if (server == null || server.getMessage() == null) {
            return String.valueOf(e.getMessage());
        }
        return server.getHint() == null ? server.getMessage() : server.getMessage() + "\n" + server.getHint();
    }

    @Override
    public int errorPosition(SQLException e) {
        ServerErrorMessage server = serverError(e);
        return server == null ? 0 : server.getPosition();
    }

    private static ServerErrorMessage serverError(SQLException e) {
        return e instanceof PSQLException postgres ? postgres.getServerErrorMessage() : null;
    }

    @Override
    public SqlSyntax syntax() {
        return new SqlSyntax(false, false, false, true, false, false, false, true);
    }

    /** 続きの行を取り出すたびに、数え直される。全体は、受け取る側で数える。 */
    @Override
    public void limitTime(Connection connection, Duration limit) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET LOCAL statement_timeout = " + limit.toMillis());
        }
    }

    @Override
    public boolean attributesCallFunctions() {
        return true;
    }

    /** 英字だけを小文字にする。UTF-8 のデータベースでは、ほかの文字は変わらない。 */
    @Override
    public String foldName(String name) {
        StringBuilder result = new StringBuilder(name);
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                result.setCharAt(i, (char) (c + ('a' - 'A')));
            }
        }
        return result.toString();
    }

    private static final Set<String> TEXT_TYPES = Set.of("varchar", "text", "bpchar", "name", "citext");

    @Override
    public String likeOperand(String quotedColumn, String typeName) {
        return TEXT_TYPES.contains(typeName) ? quotedColumn : castToText(quotedColumn);
    }

    @Override
    public Optional<WriteFailure> classifyWriteFailure(SQLException e) {
        String state = Dialect.sqlState(e);
        if (state.equals("23001")) {
            // ON DELETE RESTRICT（PostgreSQL 18 から）
            return Optional.of(WriteFailure.REFERENCED);
        }
        if (state.equals("23503")) {
            // 参照する側とされる側で、同じ番号になる
            return Optional.of(
                    String.valueOf(e.getMessage()).contains("still referenced")
                            ? WriteFailure.REFERENCED
                            : WriteFailure.REFERENCE_NOT_FOUND);
        }
        // トリガーの RAISE EXCEPTION
        return state.equals("P0001") ? Optional.of(WriteFailure.VALUE_REJECTED) : Dialect.super.classifyWriteFailure(e);
    }

    @Override
    public Optional<String> violatedTable(SQLException e) {
        ServerErrorMessage server = serverError(e);
        return server == null ? Optional.empty() : Optional.ofNullable(server.getTable());
    }

    @Override
    public ValueType classify(int jdbcType, String typeName, int size) {
        return switch (typeName) {
            case "bool" -> ValueType.BOOLEAN;
            case "bit", "varbit", "timetz", "money" -> ValueType.OTHER;
            case "timestamptz" -> ValueType.DATETIME_TZ;
            case "bytea" -> ValueType.BINARY;
            default -> jdbcType == Types.SQLXML ? ValueType.OTHER : Dialect.super.classify(jdbcType, typeName, size);
        };
    }
}
