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
import java.sql.Types;
import java.util.Map;
import java.util.Set;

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
        return Map.of("stringtype", "unspecified", "connectTimeout", "5", "ApplicationName", "mastermeister");
    }

    @Override
    public Set<String> forbiddenParameters() {
        return Set.of(
                "socketfactory",
                "socketfactoryarg",
                "sslfactory",
                "sslfactoryarg",
                "sslpasswordcallback",
                "authenticationpluginclassname",
                "loggerlevel",
                "loggerfile",
                "service",
                "options");
    }

    @Override
    public String initialSql() {
        return "SET TIME ZONE 'UTC'";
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
