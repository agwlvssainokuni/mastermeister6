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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** クエリの実行・保存・履歴（QRY）を、対象DB の実物で通す。サブクラスで4種類に同じテストを流す。 */
@TestPropertySource(
        properties = {
            "mm.target.statement-timeout=4s",
            "mm.query.max-rows=120",
            "mm.query.extra-functions=sales.q_write",
        })
abstract class QueryDbTest extends ApiTest {

    private TargetDatabase target;
    private String admin;
    private String user;
    private String other;
    private long connectionId;

    abstract DbType type();

    @BeforeEach
    void setUp() {
        target = TargetDatabase.of(type());
        createUser("admin@example.com", true);
        long userId = createUser("taro@example.com", false).getId();
        long otherId = createUser("hanako@example.com", false).getId();
        admin = tokenOf("admin@example.com");
        user = tokenOf("taro@example.com");
        other = tokenOf("hanako@example.com");
        connectionId = connect("販売管理");
        for (long id : List.of(userId, otherId)) {
            grant(connectionId, id, "PRIMARY", "READ", "sales", null, null);
            grant(connectionId, id, "PRIMARY", "NONE", "sales", "customers", "phone");
        }
    }

    private long connect(String name) {
        MvcTestResult created = post("/api/admin/connections", admin, target.settings(name));
        assertThat(created).hasStatus(201);
        long id = ((Number) read(created, "$.id")).longValue();
        assertThat(post("/api/admin/connections/" + id + "/import", admin, null))
                .hasStatusOk();
        return id;
    }

    private void grant(
            long connection, long userId, String field, String value, String schema, String table, String column) {
        Map<String, Object> scope = new HashMap<>();
        scope.put("schema", schema);
        scope.put("table", table);
        scope.put("column", column);
        assertThat(put(
                        "/api/admin/connections/" + connection + "/permissions",
                        admin,
                        Map.of(
                                "subject",
                                Map.of("type", "USER", "id", userId),
                                "scopes",
                                List.of(scope),
                                "field",
                                field,
                                "value",
                                value)))
                .hasStatus(204);
    }

    /** 名前を、対象DB の引用符で囲む。見本の表は小文字で作ってあり、H2 では引用符が要る */
    private String q(String sql) {
        String quote = type().dialect().catalogIsSchema() ? "`" : "\"";
        return sql.replace("[", quote).replace("]", quote);
    }

    private String path(String rest) {
        return "/api/connections/" + connectionId + rest;
    }

    private static Map<String, Object> parameter(String name, String type, String value) {
        Map<String, Object> result = new HashMap<>();
        result.put("name", name);
        result.put("type", type);
        result.put("value", value);
        return result;
    }

    private static Map<String, Object> parameters(String name, String type, String... values) {
        Map<String, Object> result = parameter(name, type, null);
        result.put("multiple", true);
        result.put("values", Arrays.asList(values));
        return result;
    }

    private MvcTestResult run(String sql, Object... parameters) {
        return post(
                path("/queries/run"),
                user,
                Map.of("sql", q(sql), "schema", "sales", "parameters", List.of(parameters)));
    }

    private Object rows(String sql, Object... parameters) {
        MvcTestResult result = run(sql, parameters);
        assertThat(result.getResponse().getStatus())
                .as(sql + " " + body(result))
                .isEqualTo(200);
        return value(result, "$.rows");
    }

    private void assertRejected(String sql, String reason) {
        MvcTestResult result = run(sql);
        assertThat(result).as(sql + " " + body(result)).hasStatus(400);
        assertThat(value(result, "$.code")).isEqualTo("SQL_REJECTED");
        assertThat(value(result, "$.reason")).as(sql).isEqualTo(reason);
    }

    @Test
    void 使えるテーブルだけの_SELECT_を実行できる() {
        assertThat(rows("SELECT [id], [status], [amount] FROM [orders] ORDER BY [id]"))
                .isEqualTo(List.of(
                        List.of("1", "NEW", "500.00"), List.of("2", "DONE", "1200.50"), List.of("3", "NEW", "99.00")));
        assertThat(rows("SELECT 'a;b--c' /* メモ */ FROM [orders] WHERE [id] = 1; -- 終わり"))
                .isEqualTo(List.of(List.of("a;b--c")));
        assertThat(rows("SELECT a.[id], b.[id] FROM [orders] a JOIN [orders] b ON a.[id] = b.[id] WHERE a.[id] = 2"))
                .isEqualTo(List.of(List.of("2", "2")));
        assertThat(rows("WITH s AS (SELECT [status], COUNT(*) AS n FROM [orders] GROUP BY [status])"
                        + " SELECT [status], n FROM s ORDER BY [status]"))
                .isEqualTo(List.of(List.of("DONE", "1"), List.of("NEW", "2")));
        assertThat(rows("SELECT [商品名] FROM [商品マスタ]")).isEqualTo(List.of(List.of("りんご")));
        assertThat(rows("SELECT [status] FROM [order_view] WHERE [id] = 2")).isEqualTo(List.of(List.of("DONE")));

        // 同じ名前の、読めない列のあるテーブルではなく、WITH で作ったものが使われる
        assertThat(rows("WITH [customers] AS (SELECT 1 AS x) SELECT * FROM [customers]"))
                .isEqualTo(List.of(List.of("1")));
        assertThat(rows("WITH [no_key] AS (SELECT 1 AS x), t AS (SELECT [no_key].x FROM [no_key]) SELECT t.x FROM t"))
                .isEqualTo(List.of(List.of("1")));
        assertRejected("SELECT [name] FROM [customers]", "TABLE_PARTIALLY_READABLE");
        assertRejected(
                "SELECT o.[id] FROM [orders] o WHERE EXISTS (SELECT 1 FROM [hr].[customers])", "TABLE_NOT_AVAILABLE");
        assertRejected("SELECT * FROM information_schema.tables", "TABLE_NOT_AVAILABLE");
        assertRejected("WITH d AS (DELETE FROM [orders] RETURNING *) SELECT * FROM d", "NOT_READ_ONLY");
        assertRejected("SELECT 1; DELETE FROM [orders]", "MULTIPLE_STATEMENTS");
        assertRejected("SELECT query_to_xml('select 1', true, true, '')", "FUNCTION_NOT_ALLOWED");
        assertThat(target.queryString("SELECT COUNT(*) FROM \"sales\".\"orders\""))
                .isEqualTo("3");
        assertThat(audits()).contains("QUERY_EXECUTED:SUCCESS", "QUERY_EXECUTED:FAILURE:NOT_READ_ONLY");

        assertThat(post(path("/queries/run"), user, Map.of("sql", "SELECT 1", "schema", "hr")))
                .hasStatus(404);
        assertThat(post(path("/queries/run"), admin, Map.of("sql", "SELECT 1", "schema", "sales")))
                .hasStatus(404);
    }

    @Test
    void どの型も_行の一覧と同じ形で読める() {
        MvcTestResult result = run("SELECT * FROM [typed] ORDER BY [id]");

        assertThat(result).as(body(result)).hasStatusOk();
        MvcTestResult records = post(
                path("/records/search"),
                user,
                Map.of(
                        "schema",
                        "sales",
                        "table",
                        "typed",
                        "sort",
                        List.of(Map.of("column", "id", "descending", false))));
        List<String> names = read(result, "$.columns[*].name");
        for (int row = 0; row < 2; row++) {
            Map<String, String> expected = read(records, "$.items[" + row + "].values");
            List<String> actual = read(result, "$.rows[" + row + "]");
            assertThat(names).containsExactlyElementsOf(expected.keySet());
            assertThat(actual).containsExactlyElementsOf(expected.values());
        }
        assertThat(this.<List<String>>read(result, "$.columns[*].valueType"))
                .contains("INTEGER", "DECIMAL", "BOOLEAN", "DATE", "TIME", "DATETIME", "DATETIME_TZ", "BINARY");
    }

    @Test
    void パラメータの値を_型に合わせて渡せる() {
        String sql =
                "SELECT [id] FROM [orders] WHERE [amount] >= :min AND [status] IN (:statuses) AND [id] <> :not ORDER BY [id]";
        MvcTestResult inspected = post(path("/queries/inspect"), user, Map.of("schema", "sales", "sql", q(sql)));
        assertThat(value(inspected, "$.parameters[*].name")).isEqualTo(List.of("min", "statuses", "not"));
        assertThat(value(inspected, "$.parameters[*].type")).isEqualTo(List.of("DECIMAL", "STRING", "INTEGER"));
        assertThat(value(inspected, "$.parameters[*].multiple")).isEqualTo(List.of(false, true, false));

        assertThat(rows(
                        sql,
                        parameter("min", "DECIMAL", "99.5"),
                        parameters("statuses", "STRING", "NEW", "DONE"),
                        parameter("not", "INTEGER", "2")))
                .isEqualTo(List.of(List.of("1")));
        assertThat(rows(
                        "SELECT [id] FROM [typed] WHERE [d] = :d AND [t] = :t AND [dt] = :dt AND [dtz] = :dtz AND [flag] = :flag",
                        parameter("d", "DATE", "2026-12-27"),
                        parameter("t", "TIME", "09:30:00"),
                        parameter("dt", "DATETIME", "2026-12-27T09:30:00.123456"),
                        parameter("dtz", "DATETIME_TZ", "2026-12-27T09:30:00.123456+09:00"),
                        parameter("flag", "BOOLEAN", "true")))
                .isEqualTo(List.of(List.of("1")));
        assertThat(rows(
                        "SELECT [id] FROM [orders] WHERE [note] = :x OR :x IS NULL ORDER BY [id] LIMIT 1",
                        parameter("x", "STRING", null)))
                .isEqualTo(List.of(List.of("1")));
        assertThat(rows("SELECT :日本 AS x", parameter("日本", "STRING", "'; DROP TABLE orders --")))
                .isEqualTo(List.of(List.of("'; DROP TABLE orders --")));

        MvcTestResult wrong = run(sql, parameter("min", "DECIMAL", "多い"), parameters("statuses", "STRING"));
        assertThat(wrong).hasStatus(400);
        assertThat(value(wrong, "$.fieldErrors[*].field"))
                .isEqualTo(List.of("parameters.min", "parameters.statuses", "parameters.not"));
        assertThat(value(wrong, "$.fieldErrors[*].reason")).isEqualTo(List.of("INVALID_VALUE", "REQUIRED", "REQUIRED"));
    }

    @Test
    void ページを送れ_全件を_CSV_にでき_履歴は増えない() {
        String values = IntStream.rangeClosed(1, 130)
                .mapToObj(i -> "(" + i + ", '=" + i + "')")
                .collect(Collectors.joining(", "));
        target.execute("DELETE FROM \"sales\".\"no_key\"", "INSERT INTO \"sales\".\"no_key\" VALUES " + values);
        try {
            MvcTestResult first = post(
                    path("/queries/run"),
                    user,
                    Map.of(
                            "sql",
                            q("SELECT [a], [b] FROM [no_key] WHERE [a] > :from ORDER BY [a]"),
                            "schema",
                            "sales",
                            "size",
                            50,
                            "parameters",
                            List.of(parameter("from", "INTEGER", "2"))));
            assertThat(first).as(body(first)).hasStatusOk();
            assertThat(this.<List<?>>read(first, "$.rows")).hasSize(50);
            assertThat(value(first, "$.rows[0][0]")).isEqualTo("3");
            assertThat(value(first, "$.hasNext")).isEqualTo(true);
            String execution = path("/queries/executions/" + value(first, "$.executionId"));

            MvcTestResult third = post(execution + "/rows", user, Map.of("page", 3, "size", 50));
            assertThat(this.<List<?>>read(third, "$.rows")).hasSize(20);
            assertThat(value(third, "$.rows[19][0]")).isEqualTo("122");
            // 見られるのは MM_QUERY_MAX_ROWS（ここでは 120）行まで
            assertThat(value(third, "$.hasNext")).isEqualTo(false);
            assertThat(value(third, "$.limited")).isEqualTo(true);
            assertThat(post(execution + "/rows", user, Map.of("page", 4, "size", 50)))
                    .hasStatus(400);

            MvcTestResult csv = post(execution + "/export", user, Map.of("guardFormulas", true));
            assertThat(body(csv).lines())
                    .hasSize(129)
                    .startsWith("\uFEFFa,b", "3,'=3")
                    .endsWith("130,'=130");

            assertThat(post(execution + "/rows", other, Map.of())).hasStatus(404);
            assertThat(post(execution + "/export", other, Map.of())).hasStatus(404);
            MvcTestResult history = post("/api/query-history/search", user, Map.of());
            assertThat(value(history, "$.total")).isEqualTo(1);
            assertThat(value(history, "$.items[0].rowCount")).isEqualTo(50);
            assertThat(value(history, "$.items[0].moreRows")).isEqualTo(true);
        } finally {
            target.execute("DELETE FROM \"sales\".\"no_key\"", "INSERT INTO \"sales\".\"no_key\" VALUES (1, 'a')");
        }
    }

    @Test
    void 対象DB_の誤りは_文言を返し_履歴に残す() {
        MvcTestResult result =
                run("SELECT [id],\n  no_such\nFROM [orders] WHERE [id] = :id", parameter("id", "INTEGER", "1"));

        assertThat(result).hasStatus(400);
        assertThat(value(result, "$.code")).isEqualTo("SQL_FAILED");
        assertThat(this.<String>read(result, "$.databaseMessage"))
                .containsIgnoringCase("no_such")
                .doesNotContain("conn=", "SQL statement");
        if (type() == DbType.POSTGRESQL) {
            assertThat(value(result, "$.line")).isEqualTo(2);
            assertThat(value(result, "$.column")).isEqualTo(3);
        }
        assertThat(value(post("/api/query-history/search", user, Map.of()), "$.items[0].result"))
                .isEqualTo("SQL_FAILED");
        assertThat(audits().getLast()).isEqualTo("QUERY_EXECUTED:FAILURE:SQL_FAILED");
    }

    @Test
    void 時間切れになったら_対象DB_の側でも止まる() {
        String tables = IntStream.rangeClosed(1, 22)
                .mapToObj(i -> "[orders] slow_marker" + i)
                .collect(Collectors.joining(", "));

        // すべての組み合わせを調べなければ、答えが決まらない条件
        String sum = IntStream.rangeClosed(1, 22)
                .mapToObj(i -> "slow_marker" + i + ".[id]")
                .collect(Collectors.joining(" + "));

        MvcTestResult result = run("SELECT COUNT(*) FROM " + tables + " WHERE " + sum + " < 0");

        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(504);
        String active = switch (type()) {
            case POSTGRESQL ->
                "SELECT COUNT(*) FROM pg_stat_activity WHERE state = 'active' AND query LIKE '%slow_marker1%' AND pid <> pg_backend_pid()";
            case MYSQL, MARIADB ->
                "SELECT COUNT(*) FROM information_schema.processlist WHERE info LIKE '%slow_marker1%' AND id <> CONNECTION_ID()";
            case H2 ->
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE EXECUTING_STATEMENT LIKE '%slow_marker1%' AND SESSION_ID <> SESSION_ID()";
        };
        assertThat(target.queryString(active)).isEqualTo("0");
        // 接続は壊れず、続けて使える
        assertThat(rows("SELECT 1 AS x")).isEqualTo(List.of(List.of("1")));
    }

    /** はじめの行がすぐに返る SQL では、ドライバーの時計は、そこで止まってしまう */
    @Test
    void 途中から遅くなる_SQL_も_時間切れで止まる() {
        // H2 は、結果をすべて作ってから返し始める
        assumeTrue(type() != DbType.H2);
        String slow = IntStream.rangeClosed(1, 22)
                .mapToObj(i -> "[orders] late_marker" + i)
                .collect(Collectors.joining(", "));
        String sum = IntStream.rangeClosed(1, 22)
                .mapToObj(i -> "late_marker" + i + ".[id]")
                .collect(Collectors.joining(" + "));
        MvcTestResult first =
                run("SELECT a.[id] FROM [orders] a, [orders] b, [orders] c, [orders] d, [orders] e, [orders] f"
                        + " UNION ALL SELECT COUNT(*) FROM " + slow + " WHERE " + sum + " < 0");
        if (type() == DbType.MARIADB) {
            // MariaDB は、行の数の上限に届いても、UNION の残りの SELECT を実行し続ける
            assertThat(first.getResponse().getStatus()).as(body(first)).isEqualTo(504);
            return;
        }
        assertThat(first.getResponse().getStatus()).as(body(first)).isEqualTo(200);

        long started = System.nanoTime();
        MvcTestResult all =
                post(path("/queries/executions/" + value(first, "$.executionId") + "/export"), user, Map.of());

        assertThat(all.getResponse().getStatus()).as(body(all)).isEqualTo(504);
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - started))
                .isLessThan(java.time.Duration.ofSeconds(15));
        assertThat(rows("SELECT 1 AS x")).isEqualTo(List.of(List.of("1")));
    }

    @Test
    void 長すぎるパラメータは_実行する前に断る() {
        MvcTestResult result = run("SELECT 1 AS x WHERE :a = 'x'", parameter("a", "STRING", "x".repeat(100_001)));

        assertThat(result).hasStatus(400);
        assertThat(value(result, "$.fieldErrors[0].reason")).isEqualTo("TOO_LONG");
    }

    @Test
    void 関数の中の書き込みも_対象DB_が断る() {
        // H2 の関数は Java で書くため、ここでは試さない
        assumeTrue(type() != DbType.H2);
        target.execute(
                type() == DbType.POSTGRESQL
                        ? "CREATE FUNCTION \"sales\".\"q_write\"() RETURNS int LANGUAGE sql AS"
                                + " 'INSERT INTO \"sales\".\"no_key\" VALUES (9, ''w'') RETURNING 1'"
                        : "CREATE FUNCTION \"sales\".\"q_write\"() RETURNS INT DETERMINISTIC MODIFIES SQL DATA"
                                + " BEGIN INSERT INTO \"sales\".\"no_key\" VALUES (9, 'w'); RETURN 1; END");
        try {
            MvcTestResult result = run("SELECT [sales].[q_write]()");

            assertThat(result).as(body(result)).hasStatus(400);
            assertThat(this.<String>read(result, "$.databaseMessage"))
                    .containsIgnoringCase("read")
                    .containsIgnoringCase("only");
            assertThat(target.queryString("SELECT COUNT(*) FROM \"sales\".\"no_key\""))
                    .isEqualTo("1");
        } finally {
            target.execute("DROP FUNCTION \"sales\".\"q_write\"" + (type() == DbType.POSTGRESQL ? "()" : ""));
        }
    }

    @Test
    void 引用符の設定が違うサーバーでも_確かめたときと同じ読み方で実行する() {
        assumeTrue(type().dialect().catalogIsSchema());
        String mode = target.queryString("SELECT @@GLOBAL.sql_mode");
        target.execute("SET GLOBAL sql_mode = 'ANSI,NO_BACKSLASH_ESCAPES'");
        try {
            // 設定は、新しくつないだ接続から効く
            connectionId = connect("別の設定");
            Long userId = users.findByEmail("taro@example.com").orElseThrow().getId();
            grant(connectionId, userId, "PRIMARY", "READ", "sales", null, null);

            assertThat(rows("SELECT \"it's\", 'a\\'b', \"x\\\"y\", [id] FROM [orders] WHERE [id] = 1"))
                    .isEqualTo(List.of(List.of("it's", "a'b", "x\"y", "1")));
        } finally {
            target.execute("SET GLOBAL sql_mode = '" + mode + "'");
        }
    }

    @Test
    void 書きかけの_SQL_の誤りと位置が分かる() {
        MvcTestResult result = post(
                path("/queries/inspect"), user, Map.of("schema", "sales", "sql", "SELECT :a\nFROM hr.customers x"));

        assertThat(result).hasStatusOk();
        assertThat(value(result, "$.parameters[*].name")).isEqualTo(List.of("a"));
        assertThat(value(result, "$.problem.reason")).isEqualTo("TABLE_NOT_AVAILABLE");
        assertThat(value(result, "$.problem.line")).isEqualTo(2);
        assertThat(value(result, "$.problem.column")).isEqualTo(6);
        assertThat(this.<String>read(result, "$.problem.detail")).contains("使えないテーブル");
        assertThat(target.queryString("SELECT 1")).isEqualTo("1");
        assertThat(value(post("/api/query-history/search", user, Map.of()), "$.total"))
                .isEqualTo(0);
    }

    // ---- ビルダー（QRY-020〜022）

    private static Map<String, Object> term(String function, String alias, String column) {
        Map<String, Object> result = new HashMap<>();
        result.put("function", function);
        result.put("column", column == null ? null : Map.of("alias", alias, "column", column));
        return result;
    }

    private static Map<String, Object> condition(Map<String, Object> term, String operator, Object... values) {
        return Map.of(
                "term",
                term,
                "operator",
                operator,
                "values",
                Arrays.stream(values)
                        .map(value -> value instanceof String text
                                ? Map.of("text", text)
                                : Map.of("text", ((List<?>) value).getFirst(), "parameter", true))
                        .toList());
    }

    private MvcTestResult build(Map<String, Object> model) {
        return post(path("/queries/build"), user, Map.of("schema", "sales", "model", model));
    }

    @Test
    void ビルダーで作った_SQL_は_どの型のどの比べ方でも実行できる() {
        Map<String, List<String>> values = Map.of(
                "id", List.of("0", "1"),
                "dec", List.of("0.5", "123456789012345.12345"),
                "d", List.of("2026-01-01", "2026-12-27"),
                "t", List.of("00:00:00", "09:30:00"),
                "dt", List.of("2026-01-01T00:00:00", "2026-12-27T09:30:00.123456"),
                "dtz", List.of("2026-01-01T00:00:00Z", "2026-12-27T00:30:00.123456Z"));
        List<Map<String, Object>> where = new java.util.ArrayList<>();
        values.forEach((column, range) -> {
            Map<String, Object> term = term(null, "x", column);
            where.add(condition(term, "BETWEEN", range.get(0), range.get(1)));
            where.add(condition(term, "EQ", range.get(1)));
            where.add(condition(term, "IN", range.get(0), range.get(1)));
            where.add(condition(term, "NE", range.get(0)));
            where.add(condition(term, "GT", range.get(0)));
            where.add(condition(term, "IS_NOT_NULL"));
        });
        where.add(condition(term(null, "x", "flag"), "EQ", "true"));
        MvcTestResult built = build(Map.of(
                "tables",
                List.of(Map.of("table", "typed", "alias", "x")),
                "columns",
                List.of(Map.of("term", term(null, "x", "id"))),
                "where",
                where));
        assertThat(built).as(body(built)).hasStatusOk();
        assertThat(rows(this.<String>read(built, "$.sql"))).isEqualTo(List.of(List.of("1")));

        // 文字の一部・パラメータ・結合・集計・件数
        MvcTestResult joined = build(Map.of(
                "tables",
                List.of(
                        Map.of("table", "orders", "alias", "o"),
                        Map.of(
                                "table",
                                "orders",
                                "alias",
                                "p",
                                "join",
                                "LEFT",
                                "on",
                                List.of(Map.of(
                                        "left", Map.of("alias", "o", "column", "id"),
                                        "right", Map.of("alias", "p", "column", "id"))))),
                "columns",
                List.of(
                        Map.of("term", term(null, "o", "status"), "label", "状態"),
                        Map.of("term", term("COUNT", null, null), "label", "件数"),
                        Map.of("term", term("SUM", "p", "amount"))),
                "where",
                List.of(
                        condition(term(null, "o", "status"), "CONTAINS", List.of("part")),
                        condition(term(null, "o", "status"), "NOT_CONTAINS", "%"),
                        condition(term(null, "o", "status"), "NOT_CONTAINS", "\\"),
                        condition(term(null, "o", "status"), "STARTS_WITH", List.of("head")),
                        condition(term(null, "o", "status"), "ENDS_WITH", "W")),
                "groupBy",
                List.of(Map.of("alias", "o", "column", "status")),
                "having",
                List.of(condition(term("COUNT", null, null), "GE", List.of("min"))),
                "orderBy",
                List.of(Map.of("term", term("SUM", "p", "amount"), "descending", true)),
                "offset",
                0));
        assertThat(joined).as(body(joined)).hasStatusOk();
        String sql = read(joined, "$.sql");
        MvcTestResult result = run(
                sql,
                parameter("part", "STRING", "E"),
                parameter("head", "STRING", "N"),
                parameter("min", "INTEGER", "2"));
        assertThat(result).as(sql + body(result)).hasStatusOk();
        assertThat(value(result, "$.columns[*].name")).asString().contains("状態", "件数");
        assertThat(value(result, "$.rows")).isEqualTo(List.of(List.of("NEW", "2", "599.00")));

        MvcTestResult parsed = post(path("/queries/parse"), user, Map.of("schema", "sales", "sql", sql));
        assertThat(value(parsed, "$.where[0].values[0].parameter")).isEqualTo(true);
        assertThat(value(parsed, "$.columns[1].label")).isEqualTo("件数");
        MvcTestResult refused =
                post(path("/queries/parse"), user, Map.of("schema", "sales", "sql", q("SELECT 1 UNION SELECT 2")));
        assertThat(value(refused, "$.reason")).isEqualTo("NOT_BUILDABLE");
        assertThat(value(refused, "$.token")).isEqualTo("UNION");
    }

    @Test
    void ビルダーで選べるテーブルは_全列を読めるものだけ() {
        MvcTestResult result = post(path("/queries/tables"), user, Map.of("schema", "sales"));

        assertThat(value(result, "$[?(@.name == 'customers')].available")).isEqualTo(List.of(false));
        assertThat(value(result, "$[?(@.name == 'customers')].columns")).isEqualTo(List.of(List.of()));
        assertThat(value(result, "$[?(@.name == 'order_items')].foreignKeys[0].refTable"))
                .isEqualTo(List.of("orders"));
        // 読めない列があるだけなら外部キーは見えるが、選べないことは画面で分かる
        assertThat(value(result, "$[?(@.name == 'orders')].columns[2].name")).isEqualTo(List.of("customer_code"));
        assertThat(post(path("/queries/tables"), user, Map.of("schema", "hr"))).hasStatus(404);
    }

    // ---- 保存クエリ（QRY-030〜032）

    private MvcTestResult save(String token, String name, String visibility, String sql) {
        return post(
                path("/saved-queries"),
                token,
                Map.of("name", name, "sql", q(sql), "visibility", visibility, "schema", "sales"));
    }

    private Object names(MvcTestResult result) {
        assertThat(result).as(body(result)).hasStatusOk();
        return value(result, "$.items[*].name");
    }

    @Test
    void 保存したクエリを_公開の範囲と接続で出し分け_実行できる() {
        MvcTestResult created = save(user, "状態ごとの件数", "PUBLIC", "SELECT COUNT(*) FROM [orders] WHERE [status] = :s");
        assertThat(created).as(body(created)).hasStatus(201);
        Object id = value(created, "$.id");
        MvcTestResult mine = save(user, "自分用", "PRIVATE", "SELECT 1");
        assertThat(mine).hasStatus(201);
        // ほかの人には、番号を指定しても、見ることも実行することもできない
        assertThat(get(path("/saved-queries/" + value(mine, "$.id")), other)).hasStatus(404);
        assertThat(post(
                        path("/queries/run"),
                        other,
                        Map.of("savedQueryId", value(mine, "$.id"), "schema", "sales", "parameters", List.of())))
                .hasStatus(404);
        MvcTestResult warned = save(user, "顧客", "PRIVATE", "SELECT * FROM [customers] WHERE [name] = :n");
        assertThat(warned).hasStatus(201);
        assertThat(value(warned, "$.warning.reason")).isEqualTo("TABLE_PARTIALLY_READABLE");
        assertThat(value(save(user, "悪い", "PUBLIC", "DELETE FROM [orders]"), "$.reason"))
                .isEqualTo("NOT_READ_ONLY");
        assertThat(value(save(user, " ", "PUBLIC", "SELECT 1"), "$.fieldErrors[0].field"))
                .isEqualTo("name");

        assertThat(names(post(path("/saved-queries/search"), user, Map.of())))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .containsExactlyInAnyOrder("状態ごとの件数", "自分用", "顧客");
        assertThat(names(post(path("/saved-queries/search"), other, Map.of()))).isEqualTo(List.of("状態ごとの件数"));
        assertThat(names(post(path("/saved-queries/search"), user, Map.of("text", "[STATUS]".substring(1, 7)))))
                .isEqualTo(List.of("状態ごとの件数"));

        MvcTestResult run = post(
                path("/queries/run"),
                other,
                Map.of("savedQueryId", id, "schema", "sales", "parameters", List.of(parameter("s", "STRING", "NEW"))));
        assertThat(value(run, "$.rows[0][0]")).as(body(run)).isEqualTo("2");
        MvcTestResult view = get(path("/saved-queries/" + id), user);
        assertThat(value(view, "$.executionCount")).isEqualTo(1);
        assertThat(value(view, "$.lastExecutedAt")).isNotNull();
        assertThat(value(view, "$.parameters[0].type")).isEqualTo("STRING");
        assertThat(value(view, "$.mine")).isEqualTo(true);

        // 変える・廃止するのは、作った人だけ
        Map<String, Object> change = Map.of("name", "x", "sql", "SELECT 2", "visibility", "PUBLIC", "schema", "sales");
        assertThat(put(path("/saved-queries/" + id), other, change)).hasStatus(403);
        assertThat(post(path("/saved-queries/" + id + "/retire"), admin, null)).hasStatus(404);
        assertThat(post(path("/saved-queries/" + id + "/retire"), user, null)).hasStatus(204);
        assertThat(get(path("/saved-queries/" + id), other)).hasStatus(404);
        assertThat(names(post(path("/saved-queries/search"), other, Map.of()))).isEqualTo(List.of());
        assertThat(names(post(path("/saved-queries/search"), user, Map.of("retired", true))))
                .isEqualTo(List.of("状態ごとの件数"));
        assertThat(post(path("/saved-queries/" + id + "/restore"), user, null)).hasStatus(204);
        assertThat(put(path("/saved-queries/" + id), user, change)).hasStatusOk();
        assertThat(value(get(path("/saved-queries/" + id), other), "$.sql")).isEqualTo("SELECT 2");
        assertThat(audits()).contains("QUERY_SAVED:SUCCESS", "QUERY_RETIRED:SUCCESS", "QUERY_RESTORED:SUCCESS");
    }

    @Test
    void ほかの接続で作ったクエリも_使える接続なら選んで実行できる() {
        long development = connect("開発");
        Object otherId = users.findByEmail("hanako@example.com").orElseThrow().getId();
        grant(development, (Long) otherId, "PRIMARY", "READ", "sales", null, null);
        MvcTestResult created = post(
                "/api/connections/" + development + "/saved-queries",
                other,
                Map.of(
                        "name",
                        "開発の",
                        "sql",
                        q("SELECT COUNT(*) FROM [orders]"),
                        "visibility",
                        "PUBLIC",
                        "schema",
                        "sales"));
        assertThat(created).as(body(created)).hasStatus(201);

        assertThat(names(post(path("/saved-queries/search"), other, Map.of()))).isEqualTo(List.of());
        MvcTestResult all = post(path("/saved-queries/search"), other, Map.of("others", true));
        assertThat(names(all)).isEqualTo(List.of("開発の"));
        assertThat(value(all, "$.items[0].connectionName")).isEqualTo("開発");
        MvcTestResult run =
                post(path("/queries/run"), other, Map.of("savedQueryId", value(created, "$.id"), "schema", "sales"));
        assertThat(value(run, "$.rows")).as(body(run)).isEqualTo(List.of(List.of("3")));

        // 使えない接続で作られたものは、公開されていても無いものとする
        assertThat(names(post(path("/saved-queries/search"), user, Map.of("others", true))))
                .isEqualTo(List.of());
        assertThat(get(path("/saved-queries/" + value(created, "$.id")), user)).hasStatus(404);
    }

    // ---- 履歴（QRY-040〜042）

    @Test
    void 履歴は自分の分だけ見え_管理者は全員の分を見られる() {
        run("SELECT 1 AS mine");
        run("SELECT no_such FROM [orders]");
        post(path("/queries/run"), other, Map.of("sql", "SELECT 2 AS others", "schema", "sales"));
        Long otherId = users.findByEmail("hanako@example.com").orElseThrow().getId();

        MvcTestResult mine = post("/api/query-history/search", user, Map.of("userId", otherId));
        assertThat(value(mine, "$.total")).isEqualTo(2);
        assertThat(value(mine, "$.items[*].userName")).isEqualTo(List.of("taro", "taro"));
        MvcTestResult hanako = post("/api/query-history/search", admin, Map.of("userId", otherId));
        assertThat(value(hanako, "$.items[*].sql")).isEqualTo(List.of("SELECT 2 AS others"));
        assertThat(value(post("/api/query-history/search", admin, Map.of()), "$.total"))
                .isEqualTo(3);
        String path = "/api/query-history/" + value(hanako, "$.items[0].id");
        assertThat(get(path, user)).hasStatus(404);
        assertThat(get(path, admin)).hasStatusOk();

        assertThat(value(post("/api/query-history/search", user, Map.of("success", false)), "$.items[*].result"))
                .isEqualTo(List.of("SQL_FAILED"));
        assertThat(value(post("/api/query-history/search", user, Map.of("text", "MINE")), "$.total"))
                .isEqualTo(1);
        assertThat(value(post("/api/query-history/search", user, Map.of("kind", "SAVED")), "$.total"))
                .isEqualTo(0);
        String now = clock.instant().toString();
        assertThat(value(post("/api/query-history/search", user, Map.of("to", now)), "$.total"))
                .isEqualTo(0);
        assertThat(value(post("/api/query-history/search", user, Map.of("from", now)), "$.total"))
                .isEqualTo(2);
        assertThat(value(get("/api/query-history/options", user), "$.users")).isEqualTo(List.of());
        assertThat(value(get("/api/query-history/options", user), "$.schemas")).isEqualTo(List.of("sales"));
        assertThat(value(get("/api/query-history/options", admin), "$.users[*].name"))
                .isEqualTo(List.of("hanako", "taro"));

        // 接続が使えなくなっても、自分の履歴は見られる
        post("/api/admin/connections/" + connectionId + "/deactivate", admin, null);
        assertThat(value(post("/api/query-history/search", user, Map.of()), "$.total"))
                .isEqualTo(2);
    }
}
