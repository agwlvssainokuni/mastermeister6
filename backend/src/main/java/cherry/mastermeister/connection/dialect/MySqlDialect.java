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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

    @Override
    public Set<String> forbiddenParameters() {
        return Set.of(
                "allowloadlocalinfile",
                "allowloadlocalinfileinpath",
                "allowurlinlocalinfile",
                "autodeserialize",
                "queryinterceptors",
                "exceptioninterceptors",
                "connectionlifecycleinterceptors",
                "socketfactory",
                "authenticationplugins",
                "defaultauthenticationplugin",
                "propertiestransform",
                "logger",
                "allowmultiqueries",
                "clientinfoprovider",
                "loadbalancestrategy",
                "serverconfigcachefactory");
    }

    @Override
    public String initialSql() {
        return "SET time_zone = '+00:00'";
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
        // setSchema は既定の設定では何もしない
        connection.setCatalog(schema);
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
