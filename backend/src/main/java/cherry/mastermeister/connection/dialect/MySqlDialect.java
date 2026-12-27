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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public class MySqlDialect implements Dialect {

    private static final Set<String> SYSTEM = Set.of("information_schema", "mysql", "performance_schema", "sys");

    @Override
    public int defaultPort() {
        return 3306;
    }

    @Override
    public String jdbcUrl(String host, int port, String database) {
        return "jdbc:mysql://" + host + ":" + port + "/" + database;
    }

    @Override
    public Map<String, String> fixedParameters() {
        return Map.of(
                "connectTimeout", "5000",
                "connectionTimeZone", "UTC",
                "forceConnectionTimeZoneToSession", "true",
                "allowLoadLocalInfile", "false",
                "allowMultiQueries", "false",
                // 値の変わらない更新も1行と数える（REC-024 の行数の確かめ）
                "useAffectedRows", "false",
                "yearIsDateType", "false");
    }

    /** 文字コードにかかわるものは入れない。文字の終わりの読み方が変わることがある。 */
    @Override
    public Set<String> allowedParameters() {
        return Set.of(
                "sslmode",
                "tlsversions",
                "tlsciphersuites",
                "trustcertificatekeystoreurl",
                "trustcertificatekeystoretype",
                "fallbacktosystemtruststore",
                "allowpublickeyretrieval",
                "sockettimeout",
                "tcpkeepalive",
                "usecompression",
                "cacheprepstmts",
                "prepstmtcachesize",
                "useserverprepstmts");
    }

    /** 引用符や {@code \\} の意味を変えるモードと、それを含むモード */
    private static final List<String> SYNTAX_MODES =
            List.of("ANSI_QUOTES", "NO_BACKSLASH_ESCAPES", "ANSI", "DB2", "MAXDB", "MSSQL", "ORACLE", "POSTGRESQL");

    /**
     * 長すぎる値などを、黙って切り詰めて入れさせない。また、引用符と {@code \\} の意味を、いつも既定のものにする（{@link #syntax()} と
     * {@link #stringLiteral} が頼っている）。
     */
    @Override
    public String initialSql() {
        String modes = "CONCAT(',', @@sql_mode, ',STRICT_ALL_TABLES,')";
        for (String mode : SYNTAX_MODES) {
            modes = "REPLACE(" + modes + ", '," + mode + ",', ',')";
        }
        return "SET time_zone = '+00:00', sql_mode = TRIM(BOTH ',' FROM " + modes + ")";
    }

    @Override
    public SqlSyntax syntax() {
        return new SqlSyntax(true, true, true, false, true, false, true, false);
    }

    /** テーブルの名前の大文字と小文字を区別するかは、サーバーの設定で変わる。ここでは変えない。 */
    @Override
    public String foldName(String name) {
        return name;
    }

    /** MariaDB のドライバーの {@code setReadOnly} は、サーバーに伝わらないことがある。 */
    @Override
    public void beginReadOnly(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("START TRANSACTION READ ONLY");
        }
    }

    @Override
    public boolean catalogIsSchema() {
        return true;
    }

    @Override
    public boolean isSystemSchema(String schema) {
        return SYSTEM.contains(schema.toLowerCase(Locale.ROOT));
    }

    @Override
    public String quote(String identifier) {
        return '`' + identifier.replace("`", "``") + '`';
    }

    @Override
    public String orderBy(String column, boolean ascending) {
        // NULLS LAST が無いため、「NULL か」を先に並べる
        return ascending ? column + " IS NULL, " + column + " ASC" : column + " IS NOT NULL, " + column + " DESC";
    }

    @Override
    public void switchSchema(Connection connection, String schema) throws SQLException {
        // setSchema は既定の設定では何もしない。setCatalog は、サーバーの設定によっては、今は使えない引用符で名前を囲む
        try (Statement statement = connection.createStatement()) {
            statement.execute("USE " + quote(schema));
        }
    }

    /**
     * {@code OffsetDateTime} で受け取らない。MariaDB のドライバーは、このアプリが動くマシンのタイムゾーンの時刻とみなして返す。
     * セッションを UTC にそろえてあるので、日時をそのまま読んで UTC とみなす。
     */
    @Override
    public OffsetDateTime readInstant(ResultSet rs, int index) throws SQLException {
        LocalDateTime value = rs.getObject(index, LocalDateTime.class);
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    @Override
    public void bind(PreparedStatement statement, int index, Object value) throws SQLException {
        switch (value) {
            // 読むときと同じ理由で、UTC の日時として渡す
            case OffsetDateTime instant ->
                statement.setObject(
                        index, instant.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
            case UUID uuid -> statement.setString(index, uuid.toString());
            default -> Dialect.super.bind(statement, index, value);
        }
    }

    @Override
    public void limitTime(Connection connection, Duration limit) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET SESSION max_execution_time = " + limit.toMillis());
        }
    }

    /** 既定の設定では、{@code ||} は「または」になる。 */
    @Override
    public String concat(String left, String right) {
        return "CONCAT(" + left + ", " + right + ")";
    }

    /** Connector/J は、既定値が式の列（{@code DEFAULT CURRENT_TIMESTAMP} など）も、計算で決まる列とみなす。 */
    @Override
    public Optional<Set<List<String>>> generatedColumns(Connection connection, String schema) throws SQLException {
        Set<List<String>> result = new HashSet<>();
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT TABLE_NAME, COLUMN_NAME FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = ? AND GENERATION_EXPRESSION <> ''")) {
            statement.setString(1, schema);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(List.of(rs.getString(1), rs.getString(2)));
                }
            }
        }
        return Optional.of(result);
    }

    @Override
    public String castToText(String expression) {
        return "CAST(" + expression + " AS CHAR)";
    }

    /** Connector/J は、この値のときだけ1行ずつ受け取る。 */
    @Override
    public int streamingFetchSize() {
        return Integer.MIN_VALUE;
    }

    /** 既定では、\\ も引用符を打ち消す文字として働く。 */
    @Override
    public String stringLiteral(String value) {
        return Dialect.super.stringLiteral(value.replace("\\", "\\\\"));
    }

    @Override
    public Optional<WriteFailure> classifyWriteFailure(SQLException e) {
        return switch (e.getErrorCode()) {
            case 1062, 1586 -> Optional.of(WriteFailure.DUPLICATE);
            case 1216, 1452 -> Optional.of(WriteFailure.REFERENCE_NOT_FOUND);
            case 1217, 1451 -> Optional.of(WriteFailure.REFERENCED);
            case 1048, 1364 -> Optional.of(WriteFailure.NOT_NULL);
            case 1142, 1143, 1290 -> Optional.of(WriteFailure.DENIED_BY_DATABASE);
            // CHECK 制約、長さ・範囲・形の誤り、トリガーの SIGNAL
            case 3819, 4025, 1264, 1265, 1292, 1366, 1406, 1411, 1525, 1644 -> Optional.of(WriteFailure.VALUE_REJECTED);
            default -> Dialect.super.classifyWriteFailure(e);
        };
    }

    @Override
    public ValueType classify(int jdbcType, String typeName, int size) {
        String name = typeName.toUpperCase(Locale.ROOT);
        return switch (name) {
            case "TIMESTAMP" -> ValueType.DATETIME_TZ;
            case "DATETIME" -> ValueType.DATETIME;
            case "JSON", "SET", "GEOMETRY", "VECTOR" -> ValueType.OTHER;
            case "ENUM" -> ValueType.STRING;
            case "YEAR" -> ValueType.INTEGER;
            default -> Dialect.super.classify(jdbcType, typeName, size);
        };
    }

    @Override
    public ConnectFailure classifyConnectFailure(SQLException e) {
        return switch (e.getErrorCode()) {
            case 1045, 1698 -> ConnectFailure.AUTHENTICATION_FAILED;
            case 1044, 1049 -> ConnectFailure.DATABASE_NOT_FOUND;
            default -> Dialect.super.classifyConnectFailure(e);
        };
    }
}
