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
package cherry.mastermeister.support;

import cherry.mastermeister.connection.DbType;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.h2.tools.Server;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 対象DB の見本。4種類に同じ形の表と行を作る。1回の実行で、種類ごとに1つだけ起動する。 */
public final class TargetDatabase {

    /** {@code "名前"} の引用符と {@code ${…}} の部分だけが、DB の種類で変わる。 */
    private static final String SCHEMA = """
            CREATE TABLE "sales"."customers" (
                "code" VARCHAR(10) NOT NULL PRIMARY KEY,
                "name" VARCHAR(100) NOT NULL,
                "city" VARCHAR(50),
                "phone" VARCHAR(20),
                CONSTRAINT "uq_customers" UNIQUE ("name", "city")
            );
            CREATE TABLE "sales"."orders" (
                "id" ${ID} PRIMARY KEY,
                "status" VARCHAR(20) DEFAULT 'NEW' NOT NULL,
                "customer_code" VARCHAR(10) NOT NULL,
                "amount" DECIMAL(12, 2) NOT NULL,
                "order" INT,
                "note" ${TEXT},
                CONSTRAINT "fk_orders_customer" FOREIGN KEY ("customer_code") REFERENCES "sales"."customers" ("code")
            );
            CREATE TABLE "sales"."order_items" (
                "order_id" BIGINT NOT NULL,
                "line_no" INT NOT NULL,
                "quantity" INT NOT NULL,
                PRIMARY KEY ("order_id", "line_no"),
                CONSTRAINT "fk_items_order" FOREIGN KEY ("order_id") REFERENCES "sales"."orders" ("id")
            );
            CREATE TABLE "sales"."item_notes" (
                "note_id" INT NOT NULL PRIMARY KEY,
                "line" INT NOT NULL,
                "ord" BIGINT NOT NULL,
                CONSTRAINT "fk_notes_item" FOREIGN KEY ("ord", "line")
                    REFERENCES "sales"."order_items" ("order_id", "line_no")
            );
            CREATE TABLE "sales"."商品マスタ" ("商品コード" VARCHAR(10) NOT NULL PRIMARY KEY, "商品名" VARCHAR(50));
            CREATE TABLE "sales"."MixedCase" ("CamelCol" INT NOT NULL PRIMARY KEY, "with space" VARCHAR(10));
            CREATE TABLE "sales"."no_key" ("a" INT, "b" VARCHAR(10));
            CREATE TABLE "sales"."typed" (
                "id" INT NOT NULL PRIMARY KEY,
                "big" BIGINT,
                "dec" DECIMAL(20, 5),
                "dbl" DOUBLE PRECISION,
                "flag" BOOLEAN,
                "d" DATE,
                "t" TIME,
                "dt" ${DATETIME},
                "dtz" ${DATETIME_TZ},
                "uid" ${UUID},
                "bin" ${BINARY},
                "js" JSON
            );
            CREATE TABLE "hr"."customers" ("id" INT NOT NULL PRIMARY KEY, "salary" INT);
            CREATE VIEW "sales"."order_view" AS SELECT "id", "status" FROM "sales"."orders";
            INSERT INTO "sales"."customers" VALUES ('C001', '山田商店', '東京', '03-0000-0001');
            INSERT INTO "sales"."customers" VALUES ('C002', '鈴木工業', NULL, NULL);
            INSERT INTO "sales"."orders" ("status", "customer_code", "amount", "order", "note")
                VALUES ('NEW', 'C001', 500, 3, NULL);
            INSERT INTO "sales"."orders" ("status", "customer_code", "amount", "order", "note")
                VALUES ('DONE', 'C002', 1200.5, NULL, '');
            INSERT INTO "sales"."orders" ("status", "customer_code", "amount", "order", "note")
                VALUES ('NEW', 'C002', 99, 1, '午前中');
            INSERT INTO "sales"."商品マスタ" VALUES ('P1', 'りんご');
            INSERT INTO "sales"."MixedCase" VALUES (1, 'x');
            INSERT INTO "sales"."no_key" VALUES (1, 'a');
            INSERT INTO "sales"."typed" VALUES (1, 9223372036854775807, 123456789012345.12345, 1.5, TRUE,
                DATE '2026-12-27', TIME '09:30:00', TIMESTAMP '2026-12-27 09:30:00.123456', ${DATETIME_TZ_VALUE},
                '0b0c0d0e-0000-4000-8000-0000000000ff', ${BINARY_VALUE}, ${JSON_VALUE});
            INSERT INTO "sales"."typed" ("id") VALUES (2);
            INSERT INTO "hr"."customers" VALUES (1, 100)
            """;

    private static final Map<String, String> STANDARD = Map.ofEntries(
            Map.entry("ID", "BIGINT GENERATED BY DEFAULT AS IDENTITY"),
            Map.entry("TEXT", "TEXT"),
            Map.entry("DATETIME", "TIMESTAMP(6)"),
            Map.entry("DATETIME_TZ", "TIMESTAMP(6) WITH TIME ZONE"),
            Map.entry("UUID", "UUID"),
            Map.entry("BINARY", "BYTEA"),
            Map.entry("DATETIME_TZ_VALUE", "TIMESTAMP WITH TIME ZONE '2026-12-27 09:30:00.123456+09:00'"),
            Map.entry("BINARY_VALUE", "'\\x0102'"),
            Map.entry("JSON_VALUE", "'{\"a\": 1}'"));

    private static final Map<String, String> MYSQL = Map.ofEntries(
            Map.entry("ID", "BIGINT AUTO_INCREMENT"),
            Map.entry("TEXT", "TEXT"),
            Map.entry("DATETIME", "DATETIME(6)"),
            Map.entry("DATETIME_TZ", "TIMESTAMP(6) NULL"),
            Map.entry("UUID", "CHAR(36)"),
            Map.entry("BINARY", "VARBINARY(100)"),
            Map.entry("DATETIME_TZ_VALUE", "TIMESTAMP '2026-12-27 00:30:00.123456'"),
            Map.entry("BINARY_VALUE", "X'0102'"),
            Map.entry("JSON_VALUE", "'{\"a\": 1}'"));

    private static final Supplier<TargetDatabase> H2 = once(TargetDatabase::startH2);
    private static final Supplier<TargetDatabase> POSTGRESQL = once(() -> {
        var container = new PostgreSQLContainer("postgres:18.7").withDatabaseName("app");
        return start(DbType.POSTGRESQL, container, 5432, "", STANDARD);
    });
    private static final Supplier<TargetDatabase> MYSQL_DB = once(() -> {
        var container = new MySQLContainer("mysql:26.10.0")
                .withDatabaseName("app")
                .withUsername("root")
                .withPassword("test");
        return start(
                DbType.MYSQL,
                container,
                3306,
                "?allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
                MYSQL);
    });
    private static final Supplier<TargetDatabase> MARIADB = once(() -> {
        var container = new MariaDBContainer("mariadb:11.8.10")
                .withDatabaseName("app")
                .withUsername("root")
                .withPassword("test");
        return start(DbType.MARIADB, container, 3306, "?timezone=UTC", MYSQL);
    });

    private final DbType type;
    private final String host;
    private final int port;
    private final String database;
    private final String username;
    private final String password;
    private final String url;

    private TargetDatabase(
            DbType type, String host, int port, String database, String username, String password, String url) {
        this.type = type;
        this.host = host;
        this.port = port;
        this.database = database;
        this.username = username;
        this.password = password;
        this.url = url;
    }

    public static TargetDatabase of(DbType type) {
        return switch (type) {
            case H2 -> H2.get();
            case POSTGRESQL -> POSTGRESQL.get();
            case MYSQL -> MYSQL_DB.get();
            case MARIADB -> MARIADB.get();
        };
    }

    private static <T> Supplier<T> once(Supplier<T> supplier) {
        return new Supplier<>() {
            private T value;

            @Override
            public synchronized T get() {
                if (value == null) {
                    value = supplier.get();
                }
                return value;
            }
        };
    }

    private static TargetDatabase startH2() {
        try {
            String database = "mem:target-" + UUID.randomUUID();
            Server server =
                    Server.createTcpServer("-tcpPort", "0", "-ifNotExists").start();
            String url = "jdbc:h2:tcp://localhost:" + server.getPort() + "/" + database;
            var target = new TargetDatabase(DbType.H2, "localhost", server.getPort(), database, "sa", "test", url);
            target.execute("SET DB_CLOSE_DELAY -1");
            target.create(new java.util.HashMap<>(STANDARD) {
                private static final long serialVersionUID = 1L;

                {
                    put("BINARY", "VARBINARY(100)");
                    put("BINARY_VALUE", "X'0102'");
                    put("JSON_VALUE", "JSON '{\"a\": 1}'");
                }
            });
            return target;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TargetDatabase start(
            DbType type, JdbcDatabaseContainer<?> container, int port, String options, Map<String, String> tokens) {
        container.start();
        var target = new TargetDatabase(
                type,
                container.getHost(),
                container.getMappedPort(port),
                "app",
                container.getUsername(),
                container.getPassword(),
                type.dialect().jdbcUrl(container.getHost(), container.getMappedPort(port), "app") + options);
        target.create(tokens);
        return target;
    }

    private void create(Map<String, String> tokens) {
        String sql = SCHEMA;
        for (var token : tokens.entrySet()) {
            sql = sql.replace("${" + token.getKey() + "}", token.getValue());
        }
        execute("CREATE SCHEMA \"sales\"", "CREATE SCHEMA \"hr\"");
        execute(sql.split(";\\s*\\n"));
    }

    /** SQL を順に流す。名前は二重引用符で書く（MySQL と MariaDB ではバッククォートに直す）。 */
    public void execute(String... statements) {
        try (Connection connection = open();
                Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(translate(sql));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public String queryString(String sql) {
        try (Connection connection = open();
                Statement statement = connection.createStatement();
                var rs = statement.executeQuery(translate(sql))) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    private String translate(String sql) {
        if (!type.dialect().catalogIsSchema()) {
            return sql;
        }
        // JSON の値の中の二重引用符は残す
        return sql.replaceAll("\"(?=[^\"{}]*\"(?!:))([^\"]+)\"", "`$1`");
    }

    public DbType type() {
        return type;
    }

    /** 接続を登録する API の本文 */
    public Map<String, Object> settings(String name) {
        return Map.of(
                "name", name,
                "type", type.name(),
                "host", host,
                "port", port,
                "database", database,
                "schemas", List.of("sales", "hr"),
                "parameters", type == DbType.MYSQL ? List.of("allowPublicKeyRetrieval=true") : List.of(),
                "username", username,
                "password", password);
    }
}
