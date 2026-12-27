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
package cherry.mastermeister.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 接続の登録 → 取込 → 権限 → 一覧を、対象DB の実物で通す。サブクラスで4種類に同じテストを流す。 */
abstract class TargetDbTest extends ApiTest {

    private TargetDatabase target;
    private String admin;
    private String user;
    private long userId;
    private long connectionId;

    abstract DbType type();

    @BeforeEach
    void setUp() {
        target = TargetDatabase.of(type());
        createUser("admin@example.com", true);
        userId = createUser("taro@example.com", false).getId();
        admin = tokenOf("admin@example.com");
        user = tokenOf("taro@example.com");
        MvcTestResult created = post("/api/admin/connections", admin, target.settings("販売管理"));
        assertThat(created).hasStatus(201);
        connectionId = ((Number) read(created, "$.id")).longValue();
    }

    private MvcTestResult importSchema() {
        MvcTestResult result = post("/api/admin/connections/" + connectionId + "/import", admin, null);
        assertThat(result).hasStatusOk();
        return result;
    }

    private void grant(String field, String value, String... scope) {
        Map<String, Object> scopes = new HashMap<>();
        scopes.put("schema", scope[0]);
        scopes.put("table", scope.length > 1 ? scope[1] : null);
        scopes.put("column", scope.length > 2 ? scope[2] : null);
        Map<String, Object> body = new HashMap<>();
        body.put("subject", Map.of("type", "USER", "id", userId));
        body.put("scopes", List.of(scopes));
        body.put("field", field);
        body.put("value", value);
        assertThat(put("/api/admin/connections/" + connectionId + "/permissions", admin, body))
                .hasStatus(204);
    }

    private MvcTestResult search(String table, Map<String, Object> options) {
        Map<String, Object> body = new HashMap<>(options);
        body.put("schema", "sales");
        body.put("table", table);
        return post("/api/connections/" + connectionId + "/records/search", user, body);
    }

    private MvcTestResult definition(String schema, String table) {
        return post(
                "/api/connections/" + connectionId + "/tables/definition",
                user,
                Map.of("schema", schema, "table", table));
    }

    private MvcTestResult structure(String schema, String table) {
        return post(
                "/api/connections/" + connectionId + "/tables/structure",
                user,
                Map.of("schema", schema, "table", table));
    }

    @Test
    void 接続を試すと_つながらない理由が分かる() {
        MvcTestResult ok = post("/api/admin/connections/test", admin, Map.of("settings", target.settings("試す")));
        assertThat(ok).hasStatusOk();
        assertThat(body(ok)).contains("\"failure\":null");

        Map<String, Object> wrong = new HashMap<>(target.settings("試す"));
        wrong.put("password", "wrong");
        assertThat(read(post("/api/admin/connections/test", admin, Map.of("settings", wrong)), "$.failure")
                        .toString())
                .isEqualTo("AUTHENTICATION_FAILED");

        wrong.put("password", "");
        assertThat(body(post("/api/admin/connections/test", admin, Map.of("id", connectionId, "settings", wrong))))
                .contains("\"failure\":null");

        Map<String, Object> unreachable = new HashMap<>(target.settings("試す"));
        unreachable.put("port", 1);
        assertThat(read(post("/api/admin/connections/test", admin, Map.of("settings", unreachable)), "$.failure")
                        .toString())
                .isEqualTo("HOST_UNREACHABLE");
    }

    @Test
    void 構造を取り込める() {
        MvcTestResult result = importSchema();

        assertThat((List<?>) read(result, "$.schemas[?(@.error == null)].schema"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .containsExactlyInAnyOrder("hr", "sales");
        assertThat(value(result, "$.tables")).isEqualTo(10);
        assertThat(value(importSchema(), "$.changed")).isEqualTo(List.of());

        grant("PRIMARY", "READ", "sales");
        MvcTestResult orders = definition("sales", "orders");
        assertThat(value(orders, "$.columns[*].name"))
                .isEqualTo(List.of("id", "status", "customer_code", "amount", "order", "note"));
        assertThat(value(orders, "$.columns[0].autoNumber")).isEqualTo(true);
        assertThat(value(orders, "$.columns[0].primaryKey")).isEqualTo(true);
        assertThat(value(orders, "$.columns[1].maxLength")).isEqualTo(20);
        assertThat(value(orders, "$.columns[3].precision")).isEqualTo(12);
        assertThat(value(orders, "$.columns[3].scale")).isEqualTo(2);
        assertThat(value(orders, "$.columns[*].nullable")).isEqualTo(List.of(false, false, false, false, true, true));

        List<String> types = new ArrayList<>(List.of(
                "INTEGER",
                "INTEGER",
                "DECIMAL",
                "DECIMAL",
                "BOOLEAN",
                "DATE",
                "TIME",
                "DATETIME",
                "DATETIME_TZ",
                "UUID",
                "BINARY",
                "OTHER"));
        if (target.type().dialect().catalogIsSchema()) {
            types.set(9, "STRING");
        }
        if (target.type() == DbType.MARIADB) {
            // MariaDB の JSON は、長い文字の別名
            types.set(11, "STRING");
        }
        assertThat(value(definition("sales", "typed"), "$.columns[*].valueType"))
                .isEqualTo(types);

        List<Map<String, Object>> keys = jdbc.queryForList("""
                SELECT c.column_names, c.ref_table_name, c.ref_column_names FROM meta_constraints c
                JOIN meta_tables t ON t.id = c.table_id
                WHERE t.table_name = 'item_notes' AND c.kind = 'FOREIGN_KEY'
                """);
        assertThat(keys).hasSize(1);
        assertThat(keys.getFirst().get("column_names")).isEqualTo("[\"ord\",\"line\"]");
        assertThat(keys.getFirst().get("ref_table_name")).isEqualTo("order_items");
        assertThat(keys.getFirst().get("ref_column_names")).isEqualTo("[\"order_id\",\"line_no\"]");
        assertThat(jdbc.queryForList("SELECT column_names FROM meta_constraints WHERE kind = 'UNIQUE'", String.class))
                .containsExactly("[\"name\",\"city\"]");
    }

    @Test
    void 列が無くなると_結果に出て_権限は残る() {
        target.execute("CREATE TABLE \"hr\".\"temp\" (\"id\" INT NOT NULL PRIMARY KEY, \"old\" INT, \"kept\" INT)");
        try {
            importSchema();
            grant("PRIMARY", "READ", "hr", "temp", "old");
            target.execute("ALTER TABLE \"hr\".\"temp\" DROP COLUMN \"old\"");
            target.execute("ALTER TABLE \"hr\".\"temp\" ADD COLUMN \"new\" INT");

            MvcTestResult result = importSchema();

            assertThat(value(result, "$.removed")).isEqualTo(List.of("hr.temp.old"));
            assertThat(value(result, "$.added")).isEqualTo(List.of("hr.temp.new"));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions WHERE column_name = 'old'", Integer.class))
                    .isEqualTo(1);
        } finally {
            target.execute("DROP TABLE \"hr\".\"temp\"");
        }
        assertThat(value(importSchema(), "$.removed")).isEqualTo(List.of("hr.temp"));
    }

    @Test
    void 権限のある接続と_テーブルと_列だけが見える() {
        importSchema();
        assertThat(body(get("/api/connections", user))).isEqualTo("[]");
        assertThat(post("/api/connections/" + connectionId + "/tables", user, null))
                .hasStatus(404);
        assertThat(post("/api/connections/999999/tables", user, null)).hasStatus(404);

        grant("PRIMARY", "READ", "sales", "customers");
        grant("PRIMARY", "NONE", "sales", "customers", "phone");

        assertThat(value(get("/api/connections", user), "$[*].name")).isEqualTo(List.of("販売管理"));
        assertThat(body(get("/api/connections", user))).doesNotContain("host", "username");
        assertThat(value(get("/api/connections/" + connectionId + "/schemas", user), "$"))
                .isEqualTo(List.of("sales"));
        assertThat(value(post("/api/connections/" + connectionId + "/tables", user, null), "$[*].name"))
                .isEqualTo(List.of("customers"));
        MvcTestResult customers = search("customers", Map.of());
        assertThat(body(customers)).contains("山田商店").doesNotContain("phone", "03-0000-0001");
        assertThat(search("orders", Map.of())).hasStatus(404);
        assertThat(body(search("orders", Map.of()))).contains("NOT_FOUND");
        assertThat(search("customers", Map.of("sort", List.of(Map.of("column", "phone")))))
                .hasStatus(400);

        grant("PRIMARY", null, "sales", "customers", "phone");
        assertThat(body(search("customers", Map.of()))).contains("03-0000-0001");

        grant("PRIMARY", "NONE", "sales", "customers");
        assertThat(search("customers", Map.of())).hasStatus(404);
    }

    @Test
    void 並べ替えとページ送りができる() {
        importSchema();
        grant("PRIMARY", "READ", "sales");

        MvcTestResult byKey = search("orders", Map.of("size", 20));
        assertThat(value(byKey, "$.total")).isEqualTo(3);
        assertThat(value(byKey, "$.items[*].values.amount")).isEqualTo(List.of("500.00", "1200.50", "99.00"));
        assertThat(value(byKey, "$.items[1].values.note")).isEqualTo("");
        assertThat(value(byKey, "$.items[0].values.note")).isNull();
        assertThat(value(byKey, "$.items[0].key.id")).isEqualTo(read(byKey, "$.items[0].values.id"));

        List<String> ascending = new ArrayList<>(List.of("1", "3"));
        ascending.add(null);
        assertThat(value(
                        search("orders", Map.of("sort", List.of(Map.of("column", "order", "descending", false)))),
                        "$.items[*].values.order"))
                .isEqualTo(ascending);
        assertThat(value(
                        search("orders", Map.of("sort", List.of(Map.of("column", "order", "descending", true)))),
                        "$.items[*].values.order"))
                .isEqualTo(ascending.reversed());

        assertThat(value(search("orders", Map.of("page", 2)), "$.items")).isEqualTo(List.of());
        assertThat(search("orders", Map.of("page", 0))).hasStatus(400);
        assertThat(search("orders", Map.of("size", 30))).hasStatus(400);
    }

    @Test
    void どの型も_決まった形で読める() {
        importSchema();
        grant("PRIMARY", "READ", "sales");

        MvcTestResult result = search("typed", Map.of());

        Map<String, String> values = read(result, "$.items[0].values");
        assertThat(values)
                .containsEntry("big", "9223372036854775807")
                .containsEntry("dec", "123456789012345.12345")
                .containsEntry("dbl", "1.5")
                .containsEntry("flag", "true")
                .containsEntry("d", "2026-12-27")
                .containsEntry("t", "09:30:00")
                .containsEntry("dt", "2026-12-27T09:30:00.123456")
                .containsEntry("dtz", "2026-12-27T00:30:00.123456Z")
                .containsEntry("uid", "0b0c0d0e-0000-4000-8000-0000000000ff")
                .containsEntry("bin", "");
        assertThat(values.get("js").replace(" ", "")).isEqualTo("{\"a\":1}");
        Map<String, String> nulls = read(result, "$.items[1].values");
        nulls.remove("id");
        assertThat(nulls.values()).containsOnlyNulls();
    }

    @Test
    void どんな名前のテーブルと列でも使える() {
        importSchema();
        grant("PRIMARY", "READ", "sales", "商品マスタ", "商品名");
        grant("PRIMARY", "READ", "sales", "MixedCase");
        grant("PRIMARY", "READ", "sales", "no_key");
        grant("PRIMARY", "READ", "sales", "order_view");

        MvcTestResult products = search("商品マスタ", Map.of());
        assertThat(value(products, "$.items[0].values")).isEqualTo(Map.of("商品名", "りんご"));
        assertThat(value(products, "$.items[0].key")).isNull();
        assertThat(value(search("MixedCase", Map.of()), "$.items[0].values['with space']"))
                .isEqualTo("x");
        assertThat(value(search("no_key", Map.of()), "$.items[0].key")).isNull();
        assertThat(value(definition("sales", "no_key"), "$.columns[0].updateRestriction"))
                .isEqualTo("NO_PRIMARY_KEY");
        assertThat(value(definition("sales", "order_view"), "$.createRestriction"))
                .isEqualTo("VIEW");
        assertThat(value(search("order_view", Map.of()), "$.total")).isEqualTo(3);
        assertThat(search("x\" = 1 OR 1=1 --", Map.of())).hasStatus(404);
    }

    @Test
    void 構造は_見える範囲だけを見せる() {
        importSchema();
        grant("PRIMARY", "READ", "sales");

        MvcTestResult notes = structure("sales", "item_notes");
        assertThat(value(notes, "$.primaryKey")).isEqualTo(List.of("note_id"));
        assertThat(value(notes, "$.foreignKeys[0].columns")).isEqualTo(List.of("ord", "line"));
        assertThat(value(notes, "$.foreignKeys[0].refTable")).isEqualTo("order_items");
        assertThat(value(notes, "$.foreignKeys[0].refColumns")).isEqualTo(List.of("order_id", "line_no"));
        assertThat(value(structure("sales", "customers"), "$.uniques[*].columns"))
                .isEqualTo(List.of(List.of("name", "city")));

        // 参照先の列が見えなければ、外部キーごと見せない
        grant("PRIMARY", "NONE", "sales", "order_items", "line_no");
        assertThat(value(structure("sales", "item_notes"), "$.foreignKeys")).isEqualTo(List.of());
        MvcTestResult items = structure("sales", "order_items");
        assertThat(value(items, "$.primaryKey")).isEqualTo(List.of());
        assertThat(value(items, "$.columns[*].primaryKey")).isEqualTo(List.of(false, false));
        assertThat(value(items, "$.foreignKeys[*].refTable")).isEqualTo(List.of("orders"));
        grant("PRIMARY", "NONE", "sales", "customers", "city");
        assertThat(value(structure("sales", "customers"), "$.uniques")).isEqualTo(List.of());
    }

    @Test
    void できることは_権限と構造で決まる() {
        importSchema();
        grant("PRIMARY", "READ", "sales");
        grant("PRIMARY", "UPDATE", "sales", "orders");
        grant("PRIMARY", "READ", "sales", "orders", "id");
        grant("PRIMARY", "READ", "sales", "orders", "note");
        grant("CREATE", "ALLOW", "sales");
        grant("DELETE", "ALLOW", "sales");
        grant("DELETE", "DENY", "sales", "orders");

        MvcTestResult orders = definition("sales", "orders");
        // 自動採番の主キーは READ でも追加できる
        assertThat(value(orders, "$.createRestriction")).isNull();
        assertThat(value(orders, "$.deleteRestriction")).isEqualTo("NO_PERMISSION");
        assertThat(value(orders, "$.columns[0].updateRestriction")).isEqualTo("PRIMARY_KEY");
        assertThat(value(orders, "$.columns[1].updateRestriction")).isNull();
        assertThat(value(orders, "$.columns[5].updateRestriction")).isEqualTo("NO_PERMISSION");

        // 主キーが READ だけなので、追加できない
        assertThat(value(definition("sales", "customers"), "$.createRestriction"))
                .isEqualTo("NO_PERMISSION");
        assertThat(value(definition("sales", "customers"), "$.deleteRestriction"))
                .isNull();

        // 必ず入れる列に UPDATE が無いので、追加できない
        grant("PRIMARY", "UPDATE", "sales", "customers", "code");
        assertThat(value(definition("sales", "customers"), "$.createRestriction"))
                .isEqualTo("REQUIRED_COLUMN_NOT_EDITABLE");
    }

    @Test
    void 無効にした接続は_API_でも使えない() {
        importSchema();
        grant("PRIMARY", "READ", "sales");
        assertThat(search("orders", Map.of())).hasStatusOk();

        assertThat(post("/api/admin/connections/" + connectionId + "/deactivate", admin, null))
                .hasStatus(204);
        assertThat(search("orders", Map.of())).hasStatus(404);
        assertThat(body(get("/api/connections", user))).isEqualTo("[]");

        assertThat(post("/api/admin/connections/" + connectionId + "/activate", admin, null))
                .hasStatus(204);
        assertThat(search("orders", Map.of())).hasStatusOk();
    }

    @Test
    void 取り込んだ後にテーブルが消えると_取り込み直しが要ると伝える() {
        target.execute("CREATE TABLE \"hr\".\"gone\" (\"id\" INT NOT NULL PRIMARY KEY)");
        importSchema();
        grant("PRIMARY", "READ", "hr", "gone");
        target.execute("DROP TABLE \"hr\".\"gone\"");

        MvcTestResult result = post(
                "/api/connections/" + connectionId + "/records/search", user, Map.of("schema", "hr", "table", "gone"));

        assertThat(result).hasStatus(409);
        assertThat(value(result, "$.code")).isEqualTo("TARGET_DB_MISMATCH");
        assertThat(body(result)).doesNotContain("gone");
    }

    // ---- 絞り込み（REC-010〜013）

    private List<String> ids(Map<String, Object> options) {
        MvcTestResult result = search("orders", options);
        assertThat(result).as(body(result)).hasStatusOk();
        return read(result, "$.items[*].values.id");
    }

    private Map<String, Object> condition(String column, String operator, String... values) {
        return Map.of("conditions", List.of(Map.of("column", column, "operator", operator, "values", List.of(values))));
    }

    @Test
    void 条件の部品で絞り込める() {
        importSchema();
        grant("PRIMARY", "READ", "sales");

        assertThat(ids(condition("status", "EQ", "NEW"))).isEqualTo(List.of("1", "3"));
        assertThat(ids(condition("status", "NE", "NEW"))).isEqualTo(List.of("2"));
        assertThat(ids(condition("amount", "GE", "500"))).isEqualTo(List.of("1", "2"));
        assertThat(ids(condition("amount", "LT", "500.00"))).isEqualTo(List.of("3"));
        assertThat(ids(condition("id", "BETWEEN", "2", "3"))).isEqualTo(List.of("2", "3"));
        assertThat(ids(condition("id", "IN", "1", "3", "9"))).isEqualTo(List.of("1", "3"));
        assertThat(ids(condition("order", "IS_NULL"))).isEqualTo(List.of("2"));
        assertThat(ids(condition("order", "NE", "3"))).as("空の行も出る").isEqualTo(List.of("2", "3"));
        assertThat(ids(condition("note", "CONTAINS", "前"))).isEqualTo(List.of("3"));
        assertThat(ids(condition("note", "NOT_CONTAINS", "前"))).isEqualTo(List.of("1", "2"));
        assertThat(ids(condition("note", "EQ", ""))).isEqualTo(List.of("2"));
        assertThat(ids(condition("customer_code", "STARTS_WITH", "C00"))).hasSize(3);
        // % と _ は、そのままの文字として探す
        assertThat(ids(condition("customer_code", "CONTAINS", "C%"))).isEmpty();
        assertThat(ids(condition("customer_code", "ENDS_WITH", "_01"))).isEmpty();

        MvcTestResult typed = search("typed", condition("dtz", "EQ", "2026-12-27T00:30:00.123456Z"));
        assertThat(value(typed, "$.total")).isEqualTo(1);
        for (var item : Map.of(
                        "flag", "true",
                        "d", "2026-12-27",
                        "t", "09:30:00",
                        "dt", "2026-12-27T09:30:00.123456",
                        "big", "9223372036854775807",
                        "dec", "123456789012345.12345",
                        "uid", "0b0c0d0e-0000-4000-8000-0000000000ff")
                .entrySet()) {
            assertThat(value(search("typed", condition(item.getKey(), "EQ", item.getValue())), "$.total"))
                    .as(item.getKey())
                    .isEqualTo(1);
        }
        assertThat(value(search("typed", condition("bin", "IS_NOT_NULL")), "$.total"))
                .isEqualTo(1);
    }

    @Test
    void 正しくない条件は_どの条件かを示して断る() {
        importSchema();
        grant("PRIMARY", "READ", "sales");
        grant("PRIMARY", "NONE", "sales", "orders", "note");

        MvcTestResult result = search(
                "orders",
                Map.of(
                        "conditions",
                        List.of(
                                Map.of("column", "status", "operator", "EQ", "values", List.of("NEW")),
                                Map.of("column", "amount", "operator", "EQ", "values", List.of("abc")),
                                Map.of("column", "note", "operator", "IS_NULL", "values", List.of()),
                                Map.of("column", "amount", "operator", "CONTAINS", "values", List.of("1")),
                                Map.of("column", "id", "operator", "BETWEEN", "values", List.of("1")))));

        assertThat(result).hasStatus(400);
        assertThat(value(result, "$.fieldErrors[*].field"))
                .isEqualTo(List.of(
                        "conditions[1].values",
                        "conditions[2].column",
                        "conditions[3].operator",
                        "conditions[4].values"));
    }

    @Test
    void 手入力の条件と並びが使える() {
        importSchema();
        grant("PRIMARY", "READ", "sales");
        grant("PRIMARY", "NONE", "sales", "orders", "amount");

        assertThat(ids(Map.of("where", "status = 'NEW' AND (\"order\" IN (1, 2) OR note LIKE '%前%')")))
                .isEqualTo(List.of("3"));
        assertThat(ids(Map.of("where", "note = 'x'' OR ''1''=''1'"))).isEmpty();
        assertThat(ids(Map.of("where", "note = '\\'''"))).isEmpty();
        assertThat(ids(Map.of("orderBy", "status, id DESC"))).isEqualTo(List.of("2", "3", "1"));
        Map<String, Object> both = new HashMap<>(condition("status", "EQ", "NEW"));
        both.put("where", "id > 1 OR id < 0");
        assertThat(ids(both)).isEqualTo(List.of("3"));

        MvcTestResult hidden = search("orders", Map.of("where", "amount > 100"));
        MvcTestResult missing = search("orders", Map.of("where", "no_such > 100"));
        assertThat(hidden).hasStatus(400);
        assertThat(value(hidden, "$.code")).isEqualTo("SQL_REJECTED");
        assertThat(value(hidden, "$.reason")).isEqualTo("UNKNOWN_COLUMN");
        assertThat(value(hidden, "$.detail")).isEqualTo(value(missing, "$.detail"));
        assertThat(value(search("orders", Map.of("where", "id IN (SELECT 1)")), "$.reason"))
                .isEqualTo("SUBQUERY");
        assertThat(search("orders", Map.of("orderBy", "id; DROP TABLE x"))).hasStatus(400);
    }

    // ---- 1行の取得と、反映（REC-005・REC-020〜024）

    private MvcTestResult apply(String table, List<Map<String, Object>> changes) {
        return apply(table, changes, value(definition("sales", table), "$.version"));
    }

    private MvcTestResult apply(String table, List<Map<String, Object>> changes, Object version) {
        return post(
                "/api/connections/" + connectionId + "/records/apply",
                user,
                Map.of("schema", "sales", "table", table, "definitionVersion", version, "changes", changes));
    }

    private MvcTestResult getRow(String table, Map<String, String> key) {
        return post(
                "/api/connections/" + connectionId + "/records/get",
                user,
                Map.of("schema", "sales", "table", table, "key", key));
    }

    /** 今の行を読んで、その版を付けた変更を作る */
    private Map<String, Object> change(String operation, String table, Map<String, String> key, Map<String, ?> values) {
        Map<String, Object> result = new HashMap<>();
        result.put("operation", operation);
        if (!operation.equals("CREATE")) {
            result.put("key", key);
            result.put("rowVersion", value(getRow(table, key), "$.rowVersion"));
        }
        result.put("values", values);
        return result;
    }

    private static Map<String, String> nullable(String name, String value) {
        Map<String, String> result = new HashMap<>();
        result.put(name, value);
        return result;
    }

    /** 編集のテストは、共有している見本を壊さないよう、自分用の表で行う */
    private void withEditTables(Runnable test) {
        boolean backtick = target.type().dialect().catalogIsSchema();
        String id = backtick ? "BIGINT AUTO_INCREMENT" : "BIGINT GENERATED BY DEFAULT AS IDENTITY";
        target.execute(
                "CREATE TABLE \"sales\".\"e_parent\" (\"code\" VARCHAR(10) NOT NULL PRIMARY KEY, \"name\" VARCHAR(20))",
                "CREATE TABLE \"sales\".\"e_child\" (\"id\" " + id + " PRIMARY KEY, \"parent\" VARCHAR(10) NOT NULL,"
                        + " \"email\" VARCHAR(50), \"qty\" INT DEFAULT 7 NOT NULL, \"amount\" DECIMAL(8, 2),"
                        + " CONSTRAINT \"uq_child_email\" UNIQUE (\"email\"),"
                        + " CONSTRAINT \"ck_child_qty\" CHECK (\"qty\" >= 0),"
                        + " CONSTRAINT \"fk_child_parent\" FOREIGN KEY (\"parent\") REFERENCES \"sales\".\"e_parent\" (\"code\"))",
                "INSERT INTO \"sales\".\"e_parent\" VALUES ('P1', '親1')",
                "INSERT INTO \"sales\".\"e_parent\" VALUES ('P2', '親2')",
                "INSERT INTO \"sales\".\"e_child\" (\"parent\", \"email\", \"qty\") VALUES ('P1', 'a@x', 1)",
                "INSERT INTO \"sales\".\"e_child\" (\"parent\", \"email\", \"qty\") VALUES ('P1', 'b@x', 2)");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("CREATE", "ALLOW", "sales");
            grant("DELETE", "ALLOW", "sales");
            test.run();
        } finally {
            target.execute("DROP TABLE \"sales\".\"e_child\"", "DROP TABLE \"sales\".\"e_parent\"");
        }
    }

    private String child(String column, String id) {
        return target.queryString("SELECT \"" + column + "\" FROM \"sales\".\"e_child\" WHERE \"id\" = " + id);
    }

    private String childCount() {
        return target.queryString("SELECT COUNT(*) FROM \"sales\".\"e_child\"");
    }

    @Test
    void 追加と変更と削除を_まとめて反映できる() {
        withEditTables(() -> {
            MvcTestResult result = apply(
                    "e_child",
                    List.of(
                            // 削除 → 変更 → 追加の順に行うため、消した行の値をすぐに使える
                            change("CREATE", "e_child", null, Map.of("parent", "P2", "email", "b@x")),
                            change("UPDATE", "e_child", Map.of("id", "1"), Map.of("amount", "12.5", "qty", "9")),
                            change("DELETE", "e_child", Map.of("id", "2"), Map.of())));

            assertThat(result).as(body(result)).hasStatusOk();
            assertThat(body(result)).isEqualTo("{\"created\":1,\"updated\":1,\"deleted\":1}");
            assertThat(child("amount", "1")).isEqualTo("12.50");
            assertThat(child("qty", "1")).isEqualTo("9");
            assertThat(childCount()).isEqualTo("2");
            // 書いていない列には、DB の既定値が入る
            assertThat(child("qty", "3")).isEqualTo("7");
            String detail = auditEvents().getLast().getDetail();
            assertThat(detail)
                    .contains("\"created\":1", "{\"operation\":\"UPDATE\",\"key\":{\"id\":\"1\"},\"columns\":")
                    .contains("{\"operation\":\"CREATE\",\"key\":{\"id\":\"3\"}")
                    .doesNotContain("b@x", "12.5");
        });
    }

    private void assertRejected(MvcTestResult result, int index, String column, String reason) {
        assertThat(result).as(body(result)).hasStatus(409);
        assertThat(value(result, "$.code")).isEqualTo("CHANGES_REJECTED");
        assertThat(value(result, "$.rowErrors[*].index")).isEqualTo(List.of(index));
        assertThat(value(result, "$.rowErrors[0].column")).isEqualTo(column);
        assertThat(value(result, "$.rowErrors[0].reason")).isEqualTo(reason);
    }

    @Test
    void 対象DB_が断ったら_どの行のどの列かを示し_何も変えない() {
        withEditTables(() -> {
            Map<String, Object> good = change("UPDATE", "e_child", Map.of("id", "1"), Map.of("qty", "5"));
            assertRejected(
                    apply(
                            "e_child",
                            List.of(good, change("UPDATE", "e_child", Map.of("id", "2"), Map.of("email", "a@x")))),
                    1,
                    "email",
                    "DUPLICATE");
            assertThat(child("qty", "1")).isEqualTo("1");
            assertRejected(
                    apply("e_child", List.of(change("CREATE", "e_child", null, Map.of("parent", "無い")))),
                    0,
                    "parent",
                    "REFERENCE_NOT_FOUND");
            assertRejected(
                    apply("e_parent", List.of(change("DELETE", "e_parent", Map.of("code", "P1"), Map.of()))),
                    0,
                    null,
                    "REFERENCED");
            assertRejected(
                    apply(
                            "e_child",
                            List.of(good, change("UPDATE", "e_child", Map.of("id", "2"), Map.of("qty", "-1")))),
                    1,
                    "qty"
                                    .equals(value(
                                            apply(
                                                    "e_child",
                                                    List.of(
                                                            good,
                                                            change(
                                                                    "UPDATE",
                                                                    "e_child",
                                                                    Map.of("id", "2"),
                                                                    Map.of("qty", "-1")))),
                                            "$.rowErrors[0].column"))
                            ? "qty"
                            : null,
                    "VALUE_REJECTED");
            assertRejected(
                    apply("e_parent", List.of(change("CREATE", "e_parent", null, Map.of("code", "P1")))),
                    0,
                    "code"
                                    .equals(value(
                                            apply(
                                                    "e_parent",
                                                    List.of(change("CREATE", "e_parent", null, Map.of("code", "P1")))),
                                            "$.rowErrors[0].column"))
                            ? "code"
                            : null,
                    "DUPLICATE");
            assertThat(childCount()).isEqualTo("2");
            assertThat(child("qty", "1")).isEqualTo("1");
            assertThat(audits()).contains("RECORDS_APPLIED:FAILURE:CHANGES_REJECTED");
            assertThat(audits()).doesNotContain("RECORDS_APPLIED:SUCCESS");
        });
    }

    @Test
    void 入力の誤りは_すべての行の分を返し_対象DB_には書かない() {
        withEditTables(() -> {
            Map<String, Object> nulled = change("UPDATE", "e_child", Map.of("id", "1"), nullable("parent", null));
            Map<String, Object> other = change("UPDATE", "e_child", Map.of("id", "2"), Map.of("amount", "1234567.891"));
            MvcTestResult result = apply(
                    "e_child",
                    List.of(nulled, other, change("CREATE", "e_child", null, Map.of("qty", "x", "no_such", "1"))));

            assertThat(result).hasStatus(400);
            assertThat(this.<List<Map<String, Object>>>read(result, "$.rowErrors").stream()
                            .map(e -> e.get("index") + " " + e.get("column") + " " + e.get("reason")))
                    .containsExactlyInAnyOrder(
                            "0 parent NOT_NULL",
                            "1 amount TOO_MANY_DIGITS",
                            "2 qty INVALID_VALUE",
                            "2 null NOT_ALLOWED",
                            "2 parent REQUIRED");

            Map<String, Object> primaryKey = change("UPDATE", "e_child", Map.of("id", "1"), Map.of("id", "9"));
            assertThat(value(apply("e_child", List.of(primaryKey)), "$.rowErrors[0].reason"))
                    .isEqualTo("NOT_ALLOWED");
            Map<String, Object> badKey = new HashMap<>(other);
            badKey.put("key", Map.of("id\" = 1 OR 1=1 --", "1"));
            assertThat(apply("e_child", List.of(badKey))).hasStatus(400);
            assertThat(apply("e_child", List.of(other, other))).hasStatus(400);
            assertThat(apply("e_child", List.of())).hasStatus(400);
            assertThat(childCount()).isEqualTo("2");
        });
    }

    @Test
    void ほかの人が先に変えた行は_今の値を返して止める() {
        withEditTables(() -> {
            Map<String, Object> mine = change("UPDATE", "e_child", Map.of("id", "1"), Map.of("qty", "5"));
            Map<String, Object> deleted = change("DELETE", "e_child", Map.of("id", "2"), Map.of());
            target.execute("UPDATE \"sales\".\"e_child\" SET \"amount\" = 3 WHERE \"id\" = 1");
            target.execute("DELETE FROM \"sales\".\"e_child\" WHERE \"id\" = 2");

            MvcTestResult result = apply("e_child", List.of(mine, deleted));

            assertThat(result).hasStatus(409);
            assertThat(value(result, "$.rowErrors[*].reason")).isEqualTo(List.of("ROW_CHANGED", "ROW_NOT_FOUND"));
            assertThat(value(result, "$.rowErrors[0].current.values.amount")).isEqualTo("3.00");
            assertThat(child("qty", "1")).isEqualTo("1");

            // 今の版に付け替えれば、反映できる
            Map<String, Object> again = new HashMap<>(mine);
            again.put("rowVersion", value(result, "$.rowErrors[0].current.rowVersion"));
            assertThat(apply("e_child", List.of(again))).hasStatusOk();
            assertThat(child("qty", "1")).isEqualTo("5");
            assertThat(child("amount", "1")).isEqualTo("3.00");
        });
    }

    @Test
    void 定義が変わっていたら_止める() {
        withEditTables(() -> {
            Object version = value(definition("sales", "e_child"), "$.version");
            Map<String, Object> mine = change("UPDATE", "e_child", Map.of("id", "1"), Map.of("qty", "5"));
            grant("PRIMARY", "READ", "sales", "e_child", "amount");

            MvcTestResult result = apply("e_child", List.of(mine), version);

            assertThat(result).hasStatus(409);
            assertThat(value(result, "$.code")).isEqualTo("REVISION_CHANGED");
            assertThat(child("qty", "1")).isEqualTo("1");
            Map<String, Object> notAllowed = change("UPDATE", "e_child", Map.of("id", "1"), Map.of("amount", "5"));
            assertThat(value(apply("e_child", List.of(notAllowed)), "$.rowErrors[0].reason"))
                    .isEqualTo("NOT_ALLOWED");
        });
    }

    @Test
    void どの型も_読んだ値をそのまま書き戻せ_変えることもできる() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        Map<String, String> key = Map.of("id", "1");
        MvcTestResult before = getRow("typed", key);
        Map<String, String> values = new HashMap<>(this.<Map<String, String>>read(before, "$.values"));
        values.keySet().removeAll(List.of("id", "bin"));
        List<String> locked = read(definition("sales", "typed"), "$.columns[?(@.updateRestriction != null)].name");
        values.keySet().removeAll(locked);
        assertThat(values).hasSizeGreaterThanOrEqualTo(9);

        MvcTestResult same = apply("typed", List.of(change("UPDATE", "typed", key, values)));

        assertThat(same).as(body(same)).hasStatusOk();
        assertThat(value(getRow("typed", key), "$.rowVersion")).isEqualTo(value(before, "$.rowVersion"));

        Map<String, String> next = new HashMap<>(Map.of(
                "big", "-9223372036854775808",
                "dec", "-0.00001",
                "dbl", "0.1",
                "flag", "false",
                "d", "1999-01-02",
                "t", "23:59:58",
                "dt", "2000-02-29T00:00:00.000001",
                "dtz", "2001-12-31T15:00:00.5Z",
                "uid", "ffffffff-0000-4000-8000-0000000000ff"));
        assertThat(apply("typed", List.of(change("UPDATE", "typed", key, next))))
                .hasStatusOk();
        assertThat(this.<Map<String, String>>read(getRow("typed", key), "$.values"))
                .containsAllEntriesOf(next);
        Map<String, String> nulls = new HashMap<>();
        next.keySet().forEach(name -> nulls.put(name, null));
        assertThat(apply("typed", List.of(change("UPDATE", "typed", key, nulls))))
                .hasStatusOk();
        assertThat(this.<Map<String, String>>read(getRow("typed", key), "$.values")
                        .get("dtz"))
                .isNull();

        // 共有の見本を元に戻す
        assertThat(apply("typed", List.of(change("UPDATE", "typed", key, values))))
                .hasStatusOk();
        assertThat(value(getRow("typed", key), "$.rowVersion")).isEqualTo(value(before, "$.rowVersion"));
    }

    @Test
    void 読めない日付があっても_一覧は失敗させず_正しい値に直せる() {
        // 0000-00-00 を入れられるのは、MySQL と MariaDB だけ
        assumeTrue(target.type().dialect().catalogIsSchema());
        target.execute(
                "SET SESSION sql_mode = ''",
                "CREATE TABLE \"sales\".\"e_zero\" (\"id\" INT NOT NULL PRIMARY KEY, \"d\" DATE, \"dt\" DATETIME, \"ts\" TIMESTAMP NULL)",
                "INSERT INTO \"sales\".\"e_zero\" VALUES (1, '0000-00-00', '0000-00-00 00:00:00', '0000-00-00 00:00:00')",
                "INSERT INTO \"sales\".\"e_zero\" VALUES (2, '2026-12-27', '2026-12-27 09:30:00', '2026-12-27 00:30:00')");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");

            MvcTestResult rows = search("e_zero", Map.of());

            assertThat(rows).as(body(rows)).hasStatusOk();
            assertThat(value(rows, "$.items[0].values.d")).isEqualTo("0000-00-00");
            assertThat(value(rows, "$.items[0].values.dt")).asString().startsWith("0000-00-00");
            assertThat(value(rows, "$.items[0].values.ts")).asString().startsWith("0000-00-00");
            assertThat(value(rows, "$.items[1].values.dt")).isEqualTo("2026-12-27T09:30:00");
            MvcTestResult fixed = apply(
                    "e_zero",
                    List.of(change(
                            "UPDATE",
                            "e_zero",
                            Map.of("id", "1"),
                            Map.of("d", "2000-01-01", "dt", "2000-01-01T00:00:00"))));
            assertThat(fixed).as(body(fixed)).hasStatusOk();
            assertThat(value(getRow("e_zero", Map.of("id", "1")), "$.values.d")).isEqualTo("2000-01-01");
        } finally {
            target.execute("DROP TABLE \"sales\".\"e_zero\"");
        }
    }

    @Test
    void 複合の主キーは狙った行だけを変え_主キーの無い表は断る() {
        target.execute(
                "INSERT INTO \"sales\".\"order_items\" VALUES (1, 1, 10)",
                "INSERT INTO \"sales\".\"order_items\" VALUES (1, 2, 20)");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("DELETE", "ALLOW", "sales");
            Map<String, String> key = Map.of("order_id", "1", "line_no", "2");
            assertThat(apply("order_items", List.of(change("UPDATE", "order_items", key, Map.of("quantity", "21")))))
                    .hasStatusOk();
            assertThat(target.queryString("SELECT SUM(\"quantity\") FROM \"sales\".\"order_items\""))
                    .isEqualTo("31");
            Map<String, Object> partial = new HashMap<>(change("DELETE", "order_items", key, Map.of()));
            partial.put("key", Map.of("order_id", "1"));
            assertThat(apply("order_items", List.of(partial))).hasStatus(400);
            assertThat(target.queryString("SELECT COUNT(*) FROM \"sales\".\"order_items\""))
                    .isEqualTo("2");

            MvcTestResult noKey = apply(
                    "no_key",
                    List.of(Map.of(
                            "operation", "DELETE", "key", Map.of("a", "1"), "rowVersion", "x", "values", Map.of())));
            assertThat(noKey).hasStatus(400);
            assertThat(value(noKey, "$.rowErrors[0].reason")).isEqualTo("NO_PRIMARY_KEY");
        } finally {
            target.execute("DELETE FROM \"sales\".\"order_items\"");
        }
    }
}
