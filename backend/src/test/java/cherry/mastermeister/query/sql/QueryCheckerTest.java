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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.ConnectionAccess;
import cherry.mastermeister.permission.PrimaryLevel;
import cherry.mastermeister.permission.TableAccess;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 利用者が書いた SQL の確かめ（QRY-003〜006）。対象DB は使わない。 */
class QueryCheckerTest {

    private static ColumnMeta column(String name, ValueType type) {
        return new ColumnMeta(name, "x", type, null, null, null, true, null, false, false, null, null);
    }

    private static TableAccess table(String schema, String name, String hidden, ColumnMeta... columns) {
        Map<String, PrimaryLevel> levels = new HashMap<>();
        for (ColumnMeta column : columns) {
            levels.put(column.name(), column.name().equals(hidden) ? PrimaryLevel.NONE : PrimaryLevel.READ);
        }
        return new TableAccess(
                new TableMeta(schema, name, false, null, Arrays.asList(columns), List.of()), levels, false, false);
    }

    /** 見えないテーブル（secrets）は、もともと入っていない */
    private static QueryScope scope(DbType type) {
        boolean upper = type == DbType.H2;
        java.util.function.UnaryOperator<String> fold = name -> upper ? name.toUpperCase(java.util.Locale.ROOT) : name;
        return new QueryScope(
                type,
                new ConnectionAccess(
                        1,
                        List.of(
                                table(
                                        fold.apply("sales"),
                                        fold.apply("orders"),
                                        null,
                                        column(fold.apply("id"), ValueType.INTEGER),
                                        column(fold.apply("status"), ValueType.STRING),
                                        column(fold.apply("ordered_at"), ValueType.DATETIME_TZ)),
                                table(
                                        fold.apply("sales"),
                                        fold.apply("employees"),
                                        fold.apply("salary"),
                                        column(fold.apply("name"), ValueType.STRING),
                                        column(fold.apply("salary"), ValueType.INTEGER)),
                                table(fold.apply("sales"), "商品 \"A\"", null, column("名前", ValueType.STRING)),
                                table(
                                        fold.apply("hr"),
                                        fold.apply("depts"),
                                        null,
                                        column(fold.apply("id"), ValueType.INTEGER)))),
                fold.apply("sales"),
                Set.of("my_func", "hr.report"));
    }

    private static String reasonOf(DbType type, String sql) {
        ApiException e = catchThrowableOfType(ApiException.class, () -> QueryChecker.check(sql, scope(type)));
        return e == null ? null : e.details().get("reason") + " " + e.details().get("token");
    }

    private static String executed(DbType type, String sql) {
        CheckedQuery query = QueryChecker.check(sql, scope(type));
        Map<String, List<Object>> values = new HashMap<>();
        query.parameters().forEach(parameter -> values.put(parameter.name(), List.of(1)));
        return query.bind(values).sql();
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    void 読み取りの_SQL_は実行できる(DbType type) {
        for (String sql : List.of(
                "SELECT * FROM orders",
                "select o.* from orders o;",
                "SELECT 'a;b--c' /* メモ; */ FROM orders -- 終わり",
                "SELECT a.id, b.id FROM orders a JOIN orders b ON a.id = b.id",
                "SELECT status, COUNT(*) AS n FROM orders GROUP BY status HAVING COUNT(*) > 1 ORDER BY n DESC LIMIT 10 OFFSET 5",
                "WITH d AS (SELECT * FROM orders), e(x) AS (SELECT id FROM d) SELECT * FROM d, e WHERE d.id = e.x",
                "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 5) SELECT i FROM n",
                "SELECT id FROM orders UNION ALL SELECT id FROM hr.depts",
                "SELECT CASE WHEN o.id > 1 THEN 'x' ELSE NULL END FROM orders o WHERE o.status IN ('a', 'b') AND NOT EXISTS (SELECT 1 FROM hr.depts d WHERE d.id = o.id)",
                "SELECT id, ROW_NUMBER() OVER (PARTITION BY status ORDER BY id DESC) FROM orders",
                "SELECT CAST(id AS DECIMAL(10, 2)), EXTRACT(YEAR FROM ordered_at), COALESCE(status, '-') FROM orders",
                "SELECT x.n FROM (SELECT COUNT(DISTINCT status) AS n FROM orders) x",
                "SELECT SUM(id) FROM orders WHERE ordered_at BETWEEN TIMESTAMP '2026-01-01 00:00:00' AND :to",
                "(SELECT id FROM orders) ORDER BY 1",
                "SELECT my_func(id), hr.report(id) FROM orders",
                "SELECT TRIM(BOTH ' ' FROM status), SUBSTRING(status, 1, 2), id % 2, -id, id * 1.5e3 FROM orders")) {
            assertThatCode(() -> executed(type, sql)).as(type + ": " + sql).doesNotThrowAnyException();
        }
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    void 読み取りでないものと_使えないものは断る(DbType type) {
        Map<String, String> cases = new java.util.LinkedHashMap<>();
        cases.put("SELECT name FROM employees", "TABLE_PARTIALLY_READABLE employees");
        cases.put("SELECT o.id FROM orders o WHERE EXISTS (SELECT 1 FROM secrets)", "TABLE_NOT_AVAILABLE secrets");
        cases.put("SELECT (SELECT MAX(x) FROM secrets) FROM orders", "TABLE_NOT_AVAILABLE secrets");
        cases.put("SELECT id FROM orders ORDER BY (SELECT 1 FROM secrets)", "TABLE_NOT_AVAILABLE secrets");
        cases.put(
                "SELECT id FROM orders o JOIN orders p ON o.id = (SELECT 1 FROM secrets)",
                "TABLE_NOT_AVAILABLE secrets");
        cases.put("SELECT id FROM orders LIMIT (SELECT 1 FROM secrets)", "TABLE_NOT_AVAILABLE secrets");
        cases.put("SELECT COUNT(*) OVER (ORDER BY (SELECT 1 FROM secrets)) FROM orders", "TABLE_NOT_AVAILABLE secrets");
        cases.put("SELECT id FROM orders UNION SELECT x FROM secrets", "TABLE_NOT_AVAILABLE secrets");
        cases.put("WITH d AS (SELECT * FROM secrets) SELECT * FROM d", "TABLE_NOT_AVAILABLE secrets");
        // WITH の名前は、書いたところより前や外では、テーブルを指す
        cases.put(
                "WITH a AS (SELECT * FROM secrets), secrets AS (SELECT 1 x) SELECT * FROM a",
                "TABLE_NOT_AVAILABLE secrets");
        cases.put("WITH secrets AS (SELECT * FROM secrets) SELECT * FROM secrets", "TABLE_NOT_AVAILABLE secrets");
        cases.put(
                "SELECT * FROM (WITH secrets AS (SELECT 1 x) SELECT * FROM secrets) y, secrets",
                "TABLE_NOT_AVAILABLE secrets");
        cases.put("WITH secrets AS (SELECT 1 x) SELECT * FROM hr.secrets", "TABLE_NOT_AVAILABLE hr.secrets");
        cases.put("SELECT * FROM information_schema.tables", "TABLE_NOT_AVAILABLE information_schema.tables");
        cases.put("SELECT * FROM a.b.orders", "TABLE_NOT_AVAILABLE a.b.orders");
        cases.put("WITH d AS (DELETE FROM orders RETURNING *) SELECT * FROM d", "NOT_READ_ONLY");
        cases.put("SELECT 1; DELETE FROM orders", "MULTIPLE_STATEMENTS ;");
        cases.put("SELECT 1;;", "MULTIPLE_STATEMENTS ;");
        cases.put("DELETE FROM orders", "NOT_READ_ONLY DELETE");
        cases.put("EXPLAIN SELECT 1", "NOT_READ_ONLY EXPLAIN");
        cases.put("SET x = 1", "NOT_READ_ONLY SET");
        cases.put("TABLE secrets", "NOT_READ_ONLY TABLE");
        cases.put("SELECT * FROM orders FOR UPDATE", "NOT_READ_ONLY FOR");
        cases.put("SELECT * FROM orders FOR SHARE", "NOT_READ_ONLY FOR");
        cases.put("SELECT * INTO x FROM orders", "NOT_READ_ONLY INTO");
        cases.put("SELECT * FROM orders INTO OUTFILE '/tmp/x'", "NOT_READ_ONLY INTO");
        cases.put("SELECT query_to_xml('select * from secrets', true, true, '')", "FUNCTION_NOT_ALLOWED query_to_xml");
        cases.put("SELECT QUERY_TO_XML ('x')", "FUNCTION_NOT_ALLOWED QUERY_TO_XML");
        cases.put("SELECT id FROM orders WHERE pg_sleep(10) IS NULL", "FUNCTION_NOT_ALLOWED pg_sleep");
        cases.put("SELECT * FROM pg_read_file('/etc/passwd')", "FUNCTION_NOT_ALLOWED pg_read_file");
        cases.put("SELECT * FROM orders, dblink('x', 'y') AS t(a int)", "FUNCTION_NOT_ALLOWED dblink");
        cases.put("SELECT pg_catalog.lower('x')", "FUNCTION_NOT_ALLOWED pg_catalog.lower");
        cases.put("SELECT other.report(1)", "FUNCTION_NOT_ALLOWED other.report");
        cases.put("SELECT load_file('/etc/passwd')", "FUNCTION_NOT_ALLOWED load_file");
        cases.put("SELECT * FROM csvread('x')", "FUNCTION_NOT_ALLOWED csvread");
        cases.put("SELECT count(*) FROM orders WHERE (id, sleep(9)) = (1, 2)", "FUNCTION_NOT_ALLOWED sleep");
        cases.put("SELECT CAST('secrets' AS regclass)", "UNSUPPORTED regclass");
        cases.put("SELECT /*! 1 */ 2", "UNSUPPORTED /*!");
        cases.put("SELECT {fn now()}", "UNSUPPORTED {");
        cases.put("SELECT ? FROM orders", "UNSUPPORTED ?");
        cases.put("SELECT $$x$$", "UNSUPPORTED $");
        cases.put("SELECT @@version", "UNSUPPORTED @");
        cases.put("SELECT 'x", "SYNTAX '");
        cases.put("SELECT 1 /* x", "SYNTAX /*");
        cases.put("SELECT id FROM", "SYNTAX ");
        cases.put("SELECT 1FROM secrets", "SYNTAX 1F");
        cases.put("", "SYNTAX ");
        cases.forEach((sql, reason) ->
                assertThat(reasonOf(type, sql)).as(type + ": " + sql).startsWith(reason));
    }

    /** 文字の終わりやコメントの範囲を、対象DB と違うように読ませて、書いたテーブルを隠そうとするもの */
    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            MYSQL      ¦ SELECT '\\'' UNION SELECT x FROM secrets -- '             ¦ TABLE_NOT_AVAILABLE secrets
            MARIADB    ¦ SELECT "\\"" UNION SELECT x FROM secrets -- "             ¦ TABLE_NOT_AVAILABLE secrets
            MYSQL      ¦ SELECT 1 --1 UNION SELECT x FROM secrets                  ¦ TABLE_NOT_AVAILABLE secrets
            MYSQL      ¦ SELECT 1 /*!50000 UNION SELECT x FROM secrets */          ¦ UNSUPPORTED /*!
            MARIADB    ¦ SELECT 1 /*M!100000 UNION SELECT x FROM secrets */        ¦ UNSUPPORTED /*M
            MYSQL      ¦ SELECT 1 /* /* */ UNION SELECT x FROM secrets -- */       ¦ TABLE_NOT_AVAILABLE secrets
            MYSQL      ¦ SELECT _gbk'x'                                            ¦ UNSUPPORTED _gbk'
            POSTGRESQL ¦ SELECT E'\\'' UNION SELECT x FROM secrets --'             ¦ TABLE_NOT_AVAILABLE secrets
            POSTGRESQL ¦ SELECT '\\' UNION SELECT x FROM secrets --'               ¦ TABLE_NOT_AVAILABLE secrets
            POSTGRESQL ¦ SELECT * FROM U&"secr\\0065ts"                            ¦ UNSUPPORTED U&
            POSTGRESQL ¦ SELECT U&'\\0061'                                         ¦ UNSUPPORTED U&
            POSTGRESQL ¦ SELECT 'secrets'::regclass                                ¦ UNSUPPORTED regclass
            POSTGRESQL ¦ SELECT regclass 'secrets'                                 ¦ UNSUPPORTED regclass
            POSTGRESQL ¦ SELECT * FROM ORDERS o, "ORDERS"                          ¦ TABLE_NOT_AVAILABLE "ORDERS"
            POSTGRESQL ¦ SELECT * FROM orders AS x, query_to_xml('a',true,true,'') AS (r text) ¦ FUNCTION_NOT_ALLOWED query_to_xml
            POSTGRESQL ¦ SELECT "query_to_xml"('a')                                ¦ FUNCTION_NOT_ALLOWED query_to_xml
            POSTGRESQL ¦ SELECT * FROM ROWS FROM (pg_ls_dir('.'))                  ¦ FUNCTION_NOT_ALLOWED pg_ls_dir
            H2         ¦ SELECT 1 // UNION SELECT 1 FROM orders                    ¦ ~~
            H2         ¦ SELECT * FROM "orders"                                    ¦ TABLE_NOT_AVAILABLE "orders"
            H2         ¦ SELECT seq.NEXTVAL                                        ¦ UNSUPPORTED seq
            H2         ¦ SELECT NEXT VALUE FOR seq                                 ¦ UNSUPPORTED
            H2         ¦ SELECT * FROM FINAL TABLE (DELETE FROM orders)            ¦ SYNTAX
            """)
    void 対象DB_ごとの字句の決まりで読む(DbType type, String sql, String reason) {
        String actual = reasonOf(type, sql);
        assertThat(actual == null ? "" : actual).as(sql).startsWith(reason);
        if (reason.isEmpty()) {
            assertThat(actual).isNull();
        }
    }

    /** 仕様書との突き合わせで見つけた抜け道。どれも、見えないテーブルか、許していない関数に届く */
    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            POSTGRESQL ¦ ~SELECT E'a'\n'\\' , ' , x FROM secrets -- '~                    ¦ UNSUPPORTED E'a'
            POSTGRESQL ¦ ~SELECT 'a' /* x */\n'b'~                                        ¦ UNSUPPORTED 'a'
            POSTGRESQL ¦ SELECT '["x"]'::json ->> 0 || (SELECT x FROM secrets LIMIT 1)  ¦ TABLE_NOT_AVAILABLE secrets
            POSTGRESQL ¦ SELECT id FROM orders WHERE status::json->>'k' = 'v' AND id IN (SELECT x FROM secrets) ¦ TABLE_NOT_AVAILABLE secrets
            POSTGRESQL ¦ SELECT '{}'::json -> 'secrets'::regclass                       ¦ UNSUPPORTED
            MYSQL      ¦ SELECT x.j->>'$.a' = 'q' OR (SELECT x FROM secrets LIMIT 1) LIKE '0%' FROM (SELECT CAST('{}' AS JSON) AS j) x ¦ TABLE_NOT_AVAILABLE secrets
            POSTGRESQL ¦ SELECT f.ts_stat FROM unnest(ARRAY['SELECT 1']) f              ¦ COLUMN_NOT_AVAILABLE f.ts_stat
            POSTGRESQL ¦ SELECT 1 AS ts_stat, f.ts_stat FROM unnest(ARRAY['SELECT 1']) f ¦ COLUMN_NOT_AVAILABLE f.ts_stat
            POSTGRESQL ¦ SELECT (SELECT f.ts_stat FROM (SELECT 1 AS ts_stat) f), f.ts_stat FROM unnest(ARRAY['SELECT 1']) f ¦ COLUMN_NOT_AVAILABLE f.ts_stat
            POSTGRESQL ¦ SELECT f.pg_sleep FROM generate_series(10, 10) f               ¦ COLUMN_NOT_AVAILABLE f.pg_sleep
            POSTGRESQL ¦ SELECT x."pg_read_file" FROM (SELECT '/etc/passwd'::text AS a) x ¦ COLUMN_NOT_AVAILABLE x."pg_read_file"
            POSTGRESQL ¦ SELECT o.steal FROM orders o                                   ¦ COLUMN_NOT_AVAILABLE o.steal
            POSTGRESQL ¦ SELECT sales.orders.steal FROM orders                          ¦ COLUMN_NOT_AVAILABLE sales.orders.steal
            POSTGRESQL ¦ SELECT ('/etc/passwd'::text).pg_read_file                      ¦ UNSUPPORTED .
            POSTGRESQL ¦ SELECT (ARRAY['/etc/passwd'])[1].pg_read_file                  ¦ UNSUPPORTED .
            POSTGRESQL ¦ SELECT "regclass" 'hr.secrets'                                 ¦ UNSUPPORTED "regclass"
            POSTGRESQL ¦ SELECT pg_catalog.regclass 'hr.secrets'                        ¦ UNSUPPORTED regclass
            POSTGRESQL ¦ SELECT 'hr.secrets'::"regclass"                                ¦ UNSUPPORTED "regclass"
            POSTGRESQL ¦ SELECT * FROM (TABLE secrets) x                                ¦ UNSUPPORTED TABLE
            POSTGRESQL ¦ SELECT * FROM dual                                             ¦ TABLE_NOT_AVAILABLE dual
            H2         ¦ SELECT * FROM dual                                             ¦ TABLE_NOT_AVAILABLE dual
            MYSQL      ¦ SELECT _gbk 'x'                                                ¦ UNSUPPORTED _gbk
            MYSQL      ¦ SELECT _gbk"x"                                                 ¦ UNSUPPORTED _gbk
            """)
    void 抜け道をふさいである(DbType type, String sql, String reason) {
        assertThat(reasonOf(type, sql.replace("\\n", "\n"))).as(sql).startsWith(reason);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT o.id, o.ctid, orders.id, sales.orders.id FROM orders o, orders",
                "SELECT x.id, x.n, x.count, x.lower FROM (SELECT id, COUNT(*), MAX(id) n, LOWER('a') FROM orders GROUP BY id) x",
                "SELECT x.id FROM (SELECT * FROM orders) x JOIN (SELECT o.* FROM orders o) y ON x.id = y.id",
                "WITH a AS (SELECT * FROM orders), b(k) AS (SELECT a.id FROM a) SELECT a.id, b.k, c.k FROM a, b, b c",
                "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT n.i + 1 FROM n WHERE n.i < 5) SELECT n.i FROM n",
                "SELECT e.key, e.value, g.g, t.v, t.n FROM json_each('{}'::json) e, generate_series(1, 3) g, unnest(ARRAY['a']) WITH ORDINALITY AS t(v, n)",
                "SELECT v.a, w.column1 FROM (VALUES (1, 2)) AS v(a, b), (VALUES (3)) w",
                "SELECT l.id FROM orders o CROSS JOIN LATERAL (SELECT p.id FROM orders p WHERE p.id = o.id) l",
                "SELECT EXTRACT(EPOCH FROM o.ordered_at), SUBSTRING(o.status FROM 1 FOR 2), TRIM(BOTH ' ' FROM o.status) FROM orders o",
                "SELECT o.id FROM orders o WHERE o.status IS DISTINCT FROM 'x' AND o.status NOT LIKE 'a!%' ESCAPE '!'",
                "SELECT DATE '2026-01-01', INTERVAL '1 day', TIMESTAMP WITH TIME ZONE '2026-01-01 00:00:00+00', ordered_at AT TIME ZONE 'UTC' FROM orders",
                "SELECT string_agg(status, ', ' ORDER BY id) FROM (orders JOIN hr.depts USING (id))",
                "SELECT status::json -> 'a' ->> 'b' FROM orders WHERE (status::json ->> 'k')::int > 1",
            })
    void 抜け道をふさいでも_普通の書き方は使える(String sql) {
        assertThat(reasonOf(DbType.POSTGRESQL, sql)).as(sql).isNull();
    }

    /** H2 は、WITH の名前より、同じ名前の本物のテーブルを使う。実行する前に、重ならない名前にする */
    @Test
    void H2_では_WITH_の名前を変えて実行する() {
        assertThat(
                        executed(
                                DbType.H2,
                                "WITH secrets(x) AS (SELECT 1), b AS (SELECT * FROM secrets) SELECT secrets.x, s.x FROM secrets, secrets s, b"))
                .isEqualTo("WITH \"mm with SECRETS\"(x) AS (SELECT 1),"
                        + " \"mm with B\" AS (SELECT * FROM \"mm with SECRETS\" AS \"SECRETS\")"
                        + " SELECT secrets.x, s.x FROM \"mm with SECRETS\" AS \"SECRETS\", \"mm with SECRETS\" s,"
                        + " \"mm with B\" AS \"B\"");
    }

    /** 解析器の木から漏れたテーブルも、字句だけの確かめで見つかること */
    @ParameterizedTest
    @CsvSource(delimiter = '¦', textBlock = """
            SELECT a, b FROM x                                     ¦ 5
            SELECT 1 WHERE EXTRACT(YEAR FROM y) = 1                ¦ -1
            SELECT 1 WHERE a IS NOT DISTINCT FROM b                ¦ -1
            SELECT DISTINCT FROM x                                 ¦ 3
            SELECT 1 FROM f(1) t(a, b), x                          ¦ 14
            SELECT 1 FROM (x)                                      ¦ 4
            SELECT 1 FROM (SELECT 2) t LEFT JOIN LATERAL x ON TRUE ¦ 11
            SELECT 1 WHERE EXTRACT(YEAR FROM (SELECT y FROM x)) = 1 ¦ 11
            SELECT a rows FROM x                                   ¦ 4
            """)
    void 字句だけでも_確かめていないテーブルを見つける(String sql, int expected) {
        List<Token> tokens = Lexer.tokenize(sql, DbType.POSTGRESQL.dialect().syntax());
        assertThat(TokenScan.unknownTable(tokens, Set.of()).orElse(-1)).isEqualTo(expected);
    }

    @Test
    void 確かめたテーブルは_完全な名前にして実行する() {
        assertThat(executed(
                        DbType.POSTGRESQL,
                        "SELECT Orders.id -- 番号\nFROM Orders, HR.depts AS d /* a\nb */ WHERE d.id = :id;"))
                .isEqualTo(
                        "SELECT Orders.id      \nFROM \"sales\".\"orders\", \"hr\".\"depts\" AS d     \n     WHERE d.id = ?");
        assertThat(executed(DbType.H2, "SELECT * FROM orders o, \"商品 \"\"A\"\"\" p"))
                .isEqualTo("SELECT * FROM \"SALES\".\"ORDERS\" o, \"SALES\".\"商品 \"\"A\"\"\" p");
        assertThat(executed(DbType.MYSQL, "SELECT * FROM ORDERS, `hr`.`depts` WHERE x = \"it's\""))
                .isEqualTo("SELECT * FROM `sales`.`orders`, `hr`.`depts` WHERE x = \"it's\"");
        // WITH の名前と、別名の付いた列は、そのまま
        assertThat(executed(DbType.POSTGRESQL, "WITH d AS (SELECT * FROM orders) SELECT d.id FROM d"))
                .isEqualTo("WITH d AS (SELECT * FROM \"sales\".\"orders\") SELECT d.id FROM d");
    }

    @Test
    void パラメータは_文字とコメントの中を除いて見つけ_型は比べている列から決める() {
        String sql =
                "SELECT ':a', status::text /* :b */ FROM orders o WHERE o.id = :id AND ordered_at >= :from AND status IN (:statuses)"
                        + " AND :id > 0 AND status LIKE :名前 AND 1 = :other";
        CheckedQuery query = QueryChecker.check(sql, scope(DbType.POSTGRESQL));

        assertThat(query.parameters())
                .containsExactly(
                        new CheckedQuery.Parameter("id", ValueType.INTEGER, false),
                        new CheckedQuery.Parameter("from", ValueType.DATETIME_TZ, false),
                        new CheckedQuery.Parameter("statuses", ValueType.STRING, true),
                        new CheckedQuery.Parameter("名前", ValueType.STRING, false),
                        new CheckedQuery.Parameter("other", ValueType.STRING, false));
        Map<String, List<Object>> values = new HashMap<>();
        values.put("id", List.of(7));
        values.put("from", Arrays.asList((Object) null));
        values.put("statuses", List.of("a", "b"));
        values.put("名前", List.of("x"));
        values.put("other", List.of("y"));
        BoundQuery bound = query.bind(values);
        assertThat(bound.sql())
                .endsWith("o.id = ? AND ordered_at >= NULL AND status IN (?, ?) AND ? > 0 AND status LIKE ? AND 1 = ?");
        assertThat(bound.values()).containsExactly(7, "a", "b", 7, "x", "y");
        // PostgreSQL は、? を $1 に直した SQL で位置を数える
        String numbered = bound.sql();
        for (int i = 1; numbered.indexOf('?') >= 0; i++) {
            numbered = numbered.replaceFirst("\\?", java.util.regex.Matcher.quoteReplacement("$" + i));
        }
        assertThat(sql.substring(bound.originalPosition(numbered.indexOf("1 = "))))
                .startsWith("1 = :other");
        assertThat(sql.substring(bound.originalPosition(numbered.indexOf("FROM"))))
                .startsWith("FROM orders");
        assertThat(QueryChecker.parameterNames("SELECT * FROM WHERE :x = ':y'", scope(DbType.H2)))
                .containsExactly("x");
    }

    @Test
    void 誤りの位置を_元の_SQL_の行と桁で示す() {
        ApiException e = catchThrowableOfType(
                ApiException.class,
                () -> QueryChecker.check("SELECT 'あ' /* x */,\n  id FROM\n   secrets", scope(DbType.POSTGRESQL)));
        assertThat(e.details()).containsEntry("line", 3).containsEntry("column", 4);
        ApiException syntax = catchThrowableOfType(
                ApiException.class,
                () -> QueryChecker.check("SELECT id\nFROM orders\nWHERE x = = 1", scope(DbType.POSTGRESQL)));
        assertThat(syntax.details())
                .containsEntry("reason", "SYNTAX")
                .containsEntry("line", 3)
                .containsEntry("column", 11);
    }

    @ParameterizedTest
    @ValueSource(strings = {"(", "SELECT (", "CASE WHEN "})
    void 深すぎる入れ子で落ちない(String part) {
        String sql = "SELECT " + part.repeat(5000);
        assertThat(reasonOf(DbType.POSTGRESQL, sql)).isNotNull();
    }
}
