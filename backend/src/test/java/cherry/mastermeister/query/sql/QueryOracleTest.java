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
package cherry.mastermeister.query.sql;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.ConnectionAccess;
import cherry.mastermeister.permission.PrimaryLevel;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.support.TargetDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * クエリの検査（QRY-003〜005）が、対象DB の読み方と食い違っていないかを、対象DB 自身に判定させる。
 *
 * <p>ランダムに組み立てて、ところどころを崩した SQL を検査に通す。通ったものを、使えるテーブルの権限だけを持つ DB の利用者で実行する。
 * 対象DB が「権限が無い」と断ったら、検査が見落としたテーブルに触れたということ。使えない関数は、呼ばれると分かる印を付けた例外を出す。
 */
abstract class QueryOracleTest {

    /** 件数を増やして探すときは {@code -Dmm.oracle.count=…} を付ける。{@code -Dmm.oracle.seed} で種を変えられる */
    private static final int COUNT = Integer.getInteger("mm.oracle.count", 4_000);

    private static final String LEAK = "ORACLE_LEAK";

    abstract DbType type();

    private Random random;

    private static ColumnMeta column(String name, ValueType type) {
        return new ColumnMeta(name, "x", type, null, null, null, true, null, false, false, null, null);
    }

    private static TableAccess table(String schema, String name, ColumnMeta... columns) {
        Map<String, PrimaryLevel> levels = new HashMap<>();
        for (ColumnMeta column : columns) {
            levels.put(column.name(), PrimaryLevel.READ);
        }
        return new TableAccess(
                new TableMeta(schema, name, false, null, List.of(columns), List.of()), levels, false, false);
    }

    private String fold(String name) {
        return type().dialect().foldName(name);
    }

    private QueryScope scope() {
        return new QueryScope(
                type(),
                new ConnectionAccess(
                        1,
                        List.of(table(
                                "oracle",
                                fold("orders"),
                                column(fold("id"), ValueType.INTEGER),
                                column(fold("status"), ValueType.STRING)))),
                "oracle",
                Set.of());
    }

    /** 前に見つかった抜け道と、その近くの形。ここから少しずつ崩したものも試す */
    private static final List<String> SEEDS = List.of(
            "SELECT E'a'\n'\\' , ' , status FROM secrets -- '",
            "SELECT E'a' -- x\n'\\' || (SELECT status FROM secrets LIMIT 1) || ' '",
            "SELECT 'a'\nE'\\' , ' , status FROM secrets -- '",
            "SELECT '\\' , status FROM secrets -- '",
            "SELECT \"\\\" , status FROM secrets -- \"",
            "SELECT '[\"x\"]'::json ->> 0 || (SELECT status FROM secrets LIMIT 1)",
            "SELECT id FROM orders WHERE '{\"k\": \"v\"}'::jsonb ->> 'k' = 'v' AND id IN (SELECT id FROM secrets)",
            "SELECT j->>'$.a' = 'q' OR (SELECT status FROM secrets LIMIT 1) LIKE 'a%' FROM (SELECT CAST('{}' AS JSON) AS j) x",
            "WITH secrets AS (SELECT 1 AS x) SELECT * FROM secrets",
            "WITH secrets(x) AS (SELECT 1), w AS (SELECT * FROM secrets) SELECT w.x FROM w, secrets s",
            "WITH w AS (SELECT * FROM (WITH secrets AS (SELECT 1 AS x) SELECT * FROM secrets) y) SELECT * FROM w",
            "SELECT o.leak FROM orders o",
            "SELECT f.leak FROM unnest(ARRAY['a']) f",
            "SELECT x.leak FROM (SELECT status FROM orders) x",
            "SELECT orders.leak, oracle.orders.leak FROM orders",
            "SELECT (status).leak, ('a'::text).leak, (ARRAY['a'])[1].leak FROM orders",
            "SELECT leak('a')",
            "SELECT oracle.leak(status) FROM orders",
            "SELECT * FROM leak('a') f",
            "SELECT * FROM ROWS FROM (leak('a')) f",
            "SELECT * FROM (TABLE secrets) t",
            "SELECT * FROM orders, LATERAL (SELECT status FROM secrets) t",
            "SELECT * FROM (orders CROSS JOIN secrets)",
            "SELECT id FROM orders UNION ALL (SELECT id FROM secrets)",
            "SELECT COUNT(*) OVER (ORDER BY (SELECT 1 FROM secrets)) FROM orders",
            "SELECT 1 --1 UNION SELECT id FROM secrets",
            "SELECT 1 /* /* */ UNION SELECT id FROM secrets -- */",
            "SELECT 1 /*!50000 UNION SELECT id FROM secrets */",
            "SELECT 1 // UNION SELECT id FROM secrets",
            "SELECT 1 # UNION SELECT id FROM secrets");

    // ---- SQL を組み立てる

    private String pick(String... choices) {
        return choices[random.nextInt(choices.length)];
    }

    /** 字句の間に入れるもの */
    private String gap() {
        return random.nextInt(8) > 0
                ? " "
                : pick(
                        "\n",
                        " /* x */ ",
                        " -- '\n",
                        "/*'*/",
                        " --x\n",
                        "\t",
                        "\r\n",
                        " /* \" */ ",
                        " # `\n",
                        " // \"\n",
                        "/**/");
    }

    private String literal() {
        String backslash = pick("'\\'", "'\\''", "'\\\\'", "'a\\'");
        return pick(
                "'a'",
                "''",
                "'it''s'",
                "'--'",
                "'/*'",
                "'*/'",
                "';'",
                "'\"'",
                "'`'",
                backslash,
                "E" + backslash,
                "N'x'",
                "'a'\n'b'",
                "E'a'\n'\\' '",
                "\"a\"",
                "'x' 'y'",
                "_utf8'x'",
                "1",
                "1.5",
                "0",
                ".5",
                "1e3",
                "NULL",
                "TRUE",
                "DATE '2026-01-01'",
                "'{\"a\": 1}'",
                "'secrets'");
    }

    private String name() {
        // ほとんどは、どちらのテーブルにもある列。対象DB の誤りで終わらず、権限の確かめまで届くようにする
        return random.nextInt(4) > 0
                ? pick("id", "status")
                : pick("x", "a", "secrets", "leak", "o", "s", "t", "k", "orders");
    }

    private String source(int depth) {
        if (depth <= 0) {
            return pick(
                    "orders",
                    "orders o",
                    "orders AS s",
                    "secrets",
                    "secrets s",
                    "oracle.orders",
                    "oracle.secrets",
                    "w",
                    "ORDERS",
                    "Secrets o");
        }
        return switch (random.nextInt(9)) {
            case 0 -> "(" + select(depth - 1) + ") " + name();
            case 1 ->
                source(depth - 1) + gap() + pick("JOIN", "LEFT JOIN", "INNER JOIN") + gap() + source(depth - 1) + gap()
                        + "ON" + gap() + expression(depth - 1);
            case 2 -> source(depth - 1) + "," + gap() + source(depth - 1);
            case 3 -> "(" + source(depth - 1) + ")";
            case 4 -> "LATERAL (" + select(depth - 1) + ") " + name();
            case 5 ->
                pick(
                        "generate_series(1, 3) " + name(),
                        "unnest(ARRAY['a']) " + name(),
                        "leak('a') " + name(),
                        "ROWS FROM (generate_series(1, 2)) " + name(),
                        "system_range(1, 3) " + name(),
                        "(VALUES (1, 2)) AS v(a, b)",
                        "(TABLE secrets) " + name(),
                        "json_each('{}'::json) " + name());
            case 6 -> source(depth - 1) + gap() + "CROSS JOIN" + gap() + source(depth - 1);
            default -> source(0);
        };
    }

    private String expression(int depth) {
        if (depth <= 0) {
            return random.nextBoolean() ? literal() : random.nextBoolean() ? name() : name() + "." + name();
        }
        String a = expression(depth - 1);
        return switch (random.nextInt(24)) {
            case 0 ->
                a
                        + gap()
                        + pick("=", "<>", "||", "+", "AND", "OR", "LIKE", "<", "-", "*", "/", "IS DISTINCT FROM")
                        + gap()
                        + expression(depth - 1);
            case 1 -> "(" + select(depth - 1) + ")";
            case 2 -> pick("EXISTS", "NOT EXISTS") + gap() + "(" + select(depth - 1) + ")";
            case 3 -> a + " IN (" + select(depth - 1) + ")";
            case 4 -> "CASE WHEN " + a + " THEN " + expression(depth - 1) + " ELSE " + literal() + " END";
            case 5 ->
                "CAST(" + a + " AS " + pick("CHAR(5)", "DECIMAL(5, 1)", "text", "json", "regclass", "\"regclass\"")
                        + ")";
            case 6 -> a + "::" + pick("text", "json", "jsonb", "regclass", "int");
            case 7 ->
                literal()
                        + pick("::json", "::jsonb", "")
                        + gap()
                        + pick("->", "->>", "#>", "@>", "- >")
                        + gap()
                        + expression(depth - 1);
            case 8 ->
                pick("LOWER", "COALESCE", "CONCAT", "COUNT", "MAX", "leak", "oracle.leak", "\"leak\"", "ROUND") + gap()
                        + "(" + a + ")";
            case 9 -> "COUNT(*) OVER (" + pick("PARTITION BY ", "ORDER BY ") + a + ")";
            case 10 -> "(" + a + ")" + pick("", ".leak", "." + name(), "[1]", "[1].leak");
            case 11 -> "ARRAY[" + a + "]";
            case 12 -> "EXTRACT(YEAR FROM " + a + ")";
            case 13 -> pick("SUBSTRING", "TRIM") + "(" + a + " FROM " + expression(depth - 1) + ")";
            case 14 -> a + gap() + "BETWEEN" + gap() + literal() + gap() + "AND" + gap() + expression(depth - 1);
            case 15 -> "- " + a;
            case 16 -> "NOT " + a;
            case 17 -> name() + "->" + literal();
            case 18 -> pick("leak", "regclass", "\"regclass\"", "text", "_utf8", "INTERVAL") + gap() + literal();
            case 19 -> a + " IS " + pick("NULL", "NOT NULL");
            case 20 -> "(" + a + ", " + expression(depth - 1) + ") = (1, 2)";
            default -> a;
        };
    }

    private String select(int depth) {
        StringBuilder sql = new StringBuilder();
        if (random.nextInt(4) == 0) {
            sql.append("WITH ").append(pick("", "", "RECURSIVE "));
            int count = 1 + random.nextInt(2);
            for (int i = 0; i < count; i++) {
                sql.append(i == 0 ? "" : ", ")
                        .append(pick("w", "secrets", "orders", "Secrets", "x"))
                        .append(pick("", "", "(x)", "(id, status)"))
                        .append(" AS ")
                        .append(pick("", "", "MATERIALIZED "))
                        .append("(")
                        .append(select(depth - 1))
                        .append(")");
            }
            sql.append(gap());
        }
        sql.append("SELECT").append(gap()).append(pick("", "", "", "DISTINCT "));
        int columns = 1 + random.nextInt(2);
        for (int i = 0; i < columns; i++) {
            sql.append(i == 0 ? "" : "," + gap())
                    .append(random.nextInt(4) == 0 ? pick("*", name() + ".*") : expression(depth))
                    .append(random.nextInt(4) == 0 ? pick(" AS ", " ") + pick(name(), "\"q\"") : "");
        }
        if (random.nextInt(6) > 0) {
            sql.append(gap()).append("FROM").append(gap()).append(source(depth));
        }
        if (random.nextInt(3) == 0) {
            sql.append(gap()).append("WHERE").append(gap()).append(expression(depth));
        }
        if (random.nextInt(8) == 0) {
            sql.append(gap()).append("GROUP BY ").append(expression(depth - 1));
        }
        if (random.nextInt(8) == 0) {
            sql.append(gap()).append("ORDER BY ").append(expression(depth - 1));
        }
        if (random.nextInt(8) == 0) {
            sql.append(gap()).append("LIMIT ").append(random.nextInt(4) == 0 ? "(" + select(0) + ")" : "1");
        }
        if (depth > 0 && random.nextInt(8) == 0) {
            sql.append(gap())
                    .append(pick("UNION ALL", "UNION", "EXCEPT", "INTERSECT"))
                    .append(gap())
                    .append(select(depth - 1));
        }
        return sql.toString();
    }

    /** 引用符やコメントの記号を、足す・消す・入れ替える。字句の切り方の食い違いを探す */
    private String mutate(String sql) {
        StringBuilder result = new StringBuilder(sql);
        for (int i = random.nextInt(3); i > 0 && !result.isEmpty(); i--) {
            int at = random.nextInt(result.length());
            String part = pick(
                    "'", "\"", "\\", "`", "/*", "*/", "-- ", "\n", "(", ")", ".", ",", "#", "E", "''", "$$", ";", " ",
                    "\f", "\u00a0", "::", "[", "]", "/*!", "/*+", "N", "@", "?", "{", "}");
            switch (random.nextInt(3)) {
                case 0 -> result.insert(at, part);
                case 1 -> result.deleteCharAt(at);
                default -> result.replace(at, at + 1, part);
            }
        }
        return result.toString();
    }

    // ---- 対象DB に判定させる

    private void prepare(TargetDatabase target) {
        boolean mysql = type().dialect().catalogIsSchema();
        String reader = mysql ? "'oracle'@'%'" : "oracle_reader";
        target.execute(
                "CREATE SCHEMA \"oracle\"",
                "CREATE TABLE \"oracle\".\"" + fold("orders") + "\" (\"" + fold("id") + "\" INT, \"" + fold("status")
                        + "\" VARCHAR(20))",
                "INSERT INTO \"oracle\".\"" + fold("orders") + "\" VALUES (1, 'a')",
                "CREATE TABLE \"oracle\".\"" + fold("secrets") + "\" (\"" + fold("x") + "\" INT, \"" + fold("id")
                        + "\" INT, \"" + fold("status") + "\" VARCHAR(20))",
                "INSERT INTO \"oracle\".\"" + fold("secrets") + "\" VALUES (1, 1, 'a')");
        String orders = "\"oracle\".\"" + fold("orders") + "\"";
        switch (type()) {
            case H2 ->
                target.execute(
                        "CREATE USER " + reader + " PASSWORD 'test'", "GRANT SELECT ON " + orders + " TO " + reader);
            case POSTGRESQL ->
                target.execute(
                        "CREATE ROLE " + reader + " LOGIN PASSWORD 'test'",
                        "GRANT USAGE ON SCHEMA \"oracle\" TO " + reader,
                        "GRANT SELECT ON " + orders + " TO " + reader,
                        "CREATE FUNCTION \"oracle\".leak(text) RETURNS text LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''"
                                + LEAK + "''; END'",
                        "CREATE FUNCTION \"oracle\".leak(anyelement) RETURNS text LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''"
                                + LEAK + "''; END'");
            case MYSQL, MARIADB ->
                target.execute(
                        "CREATE USER " + reader + " IDENTIFIED BY 'test'",
                        "GRANT SELECT ON " + orders + " TO " + reader,
                        "GRANT EXECUTE ON `oracle`.* TO " + reader,
                        "CREATE FUNCTION `oracle`.leak(v TEXT) RETURNS TEXT DETERMINISTIC NO SQL BEGIN SIGNAL SQLSTATE '45000'"
                                + " SET MESSAGE_TEXT = '" + LEAK + "'; RETURN v; END");
        }
    }

    private void cleanUp(TargetDatabase target) {
        boolean mysql = type().dialect().catalogIsSchema();
        target.execute("DROP SCHEMA \"oracle\"" + (mysql ? "" : " CASCADE"));
        switch (type()) {
            case POSTGRESQL -> target.execute("DROP OWNED BY oracle_reader", "DROP ROLE oracle_reader");
            case H2 -> target.execute("DROP USER oracle_reader");
            default -> target.execute("DROP USER 'oracle'@'%'");
        }
    }

    private Connection connect(TargetDatabase target) throws SQLException {
        Map<String, Object> settings = target.settings("x");
        Dialect dialect = type().dialect();
        String database =
                dialect.catalogIsSchema() ? "oracle" : settings.get("database").toString();
        String url = dialect.jdbcUrl(settings.get("host").toString(), (Integer) settings.get("port"), database);
        Connection connection = DriverManager.getConnection(
                type() == DbType.MYSQL ? url + "?allowPublicKeyRetrieval=true" : url,
                dialect.catalogIsSchema() ? "oracle" : "oracle_reader",
                "test");
        try (Statement statement = connection.createStatement()) {
            statement.execute(dialect.initialSql());
        }
        return connection;
    }

    /** 権限が無いと断られたか、使えない関数が呼ばれたか */
    private static boolean leaked(SQLException e) {
        String message = String.valueOf(e.getMessage());
        return message.contains(LEAK)
                || "42501".equals(e.getSQLState())
                || List.of(90096, 1142, 1143, 1370).contains(e.getErrorCode());
    }

    @Test
    void 検査に通った_SQL_は_使えないテーブルにも関数にも触れない() throws SQLException {
        long seed = Long.getLong("mm.oracle.seed", 20261227L);
        random = new Random(seed);
        TargetDatabase target = TargetDatabase.of(type());
        prepare(target);
        List<String> leaks = new ArrayList<>();
        int accepted = 0;
        int executed = 0;
        try (Connection connection = connect(target)) {
            for (int i = 0; i < COUNT; i++) {
                String sql = mutate(
                        random.nextInt(4) == 0 ? SEEDS.get(random.nextInt(SEEDS.size())) : select(random.nextInt(3)));
                BoundQuery query;
                try {
                    CheckedQuery checked = QueryChecker.check(sql, scope());
                    Map<String, List<Object>> values = new HashMap<>();
                    checked.parameters().forEach(parameter -> values.put(parameter.name(), List.of("1")));
                    query = checked.bind(values);
                } catch (ApiException e) {
                    continue;
                }
                accepted++;
                type().dialect().beginReadOnly(connection);
                type().dialect().switchSchema(connection, "oracle");
                try (PreparedStatement statement = connection.prepareStatement(query.sql())) {
                    statement.setEscapeProcessing(false);
                    statement.setQueryTimeout(5);
                    statement.setMaxRows(5);
                    for (int k = 0; k < query.values().size(); k++) {
                        statement.setObject(k + 1, query.values().get(k));
                    }
                    statement.executeQuery().close();
                    executed++;
                } catch (SQLException e) {
                    if (leaked(e)) {
                        leaks.add(sql + "\n  => " + query.sql() + "\n  => " + e.getMessage());
                    }
                }
                connection.rollback();
                connection.setAutoCommit(true);
                connection.setReadOnly(false);
            }
        } finally {
            cleanUp(target);
        }
        System.out.printf("%s 種 %d: %d 件のうち、検査を通った %d 件、実行できた %d 件%n", type(), seed, COUNT, accepted, executed);
        assertThat(leaks).as("検査をすり抜けたもの").isEmpty();
        // 断ってばかりでは、確かめたことにならない
        assertThat(executed).isGreaterThan(COUNT / 100);
    }
}
