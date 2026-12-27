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

import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 接続の登録 → 取込 → 権限 → 一覧を、対象DB の実物で通す。サブクラスで4種類に同じテストを流す。 */
abstract class TargetDbTest extends ApiTest {

    private TargetDatabase target;
    private String admin;
    private String user;
    private long userId;
    private long connectionId;

    @Autowired
    private MeterRegistry meters;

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
            grant("PRIMARY", "READ", "hr", "temp");
            grant("PRIMARY", "READ", "hr", "temp", "old");
            assertThat(value(definition("hr", "temp"), "$.columns[*].name")).isEqualTo(List.of("id", "old", "kept"));
            target.execute("ALTER TABLE \"hr\".\"temp\" DROP COLUMN \"old\"");
            target.execute("ALTER TABLE \"hr\".\"temp\" ADD COLUMN \"new\" INT");

            MvcTestResult result = importSchema();

            assertThat(value(result, "$.removed")).isEqualTo(List.of("hr.temp.old"));
            assertThat(value(result, "$.added")).isEqualTo(List.of("hr.temp.new"));
            // 利用者の側にも、すぐに効く
            assertThat(value(definition("hr", "temp"), "$.columns[*].name")).isEqualTo(List.of("id", "kept", "new"));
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
        MvcTestResult hidden = post("/api/connections/" + connectionId + "/tables", user, null);
        MvcTestResult missing = post("/api/connections/999999/tables", user, null);
        assertThat(hidden).hasStatus(404);
        assertThat(missing).hasStatus(404);
        // 応答からは、権限が無いのか、存在しないのかが分からない
        String traceId = "\"traceId\":\"[0-9a-f]+\"";
        assertThat(body(hidden).replaceFirst(traceId, ""))
                .isEqualTo(body(missing).replaceFirst(traceId, ""));
        assertThat(get("/api/connections/" + connectionId + "/schemas", user)).hasStatus(404);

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

        // 編集もできる
        grant("PRIMARY", "UPDATE", "sales");
        grant("PRIMARY", "UPDATE", "sales", "商品マスタ", "商品名");
        grant("PRIMARY", "UPDATE", "sales", "MixedCase");
        for (var row : List.of(
                List.of("商品マスタ", Map.of("商品コード", "P1"), "商品名", "みかん", "りんご"),
                List.of("MixedCase", Map.of("CamelCol", "1"), "with space", "y", "x"),
                List.of("orders", Map.of("id", "1"), "order", "5", "3"))) {
            String table = (String) row.get(0);
            @SuppressWarnings("unchecked")
            Map<String, String> key = (Map<String, String>) row.get(1);
            String column = (String) row.get(2);
            for (Object text : row.subList(3, 5)) {
                assertThat(apply(table, List.of(change("UPDATE", table, key, Map.of(column, (String) text)))))
                        .as(table)
                        .hasStatusOk();
                assertThat(value(getRow(table, key), "$.values['" + column + "']"))
                        .isEqualTo(text);
            }
        }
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
        // 文字の連結。MySQL と MariaDB では、|| のままでは「または」になる
        assertThat(ids(Map.of("where", "note || 'x' = '午前中x'"))).isEqualTo(List.of("3"));
        assertThat(ids(Map.of("where", "CAST(id AS DECIMAL(10, 2)) = 3"))).isEqualTo(List.of("3"));
        for (String type : List.of("regclass", "regrole", "xml")) {
            assertThat(value(search("orders", Map.of("where", "CAST('x' AS " + type + ") IS NULL")), "$.reason"))
                    .as(type)
                    .isEqualTo("UNSUPPORTED");
        }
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
            // 自動採番の列を NULL にしても、番号が付く
            Map<String, String> withoutId = nullable("id", null);
            withoutId.put("parent", "P1");
            assertThat(apply("e_child", List.of(change("CREATE", "e_child", null, withoutId))))
                    .hasStatusOk();
            assertThat(child("parent", "4")).isEqualTo("P1");
            target.execute("DELETE FROM \"sales\".\"e_child\" WHERE \"id\" = 4");
            // 書いていない列には、DB の既定値が入る
            assertThat(child("qty", "3")).isEqualTo("7");
            String detail = auditEvents().stream()
                    .filter(event -> event.getType() == AuditType.RECORDS_APPLIED)
                    .findFirst()
                    .orElseThrow()
                    .getDetail();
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
    void 参照されている側か_参照する側かを_操作から見分ける() {
        target.execute(
                "CREATE TABLE \"sales\".\"r_parent\" (\"id\" INT NOT NULL PRIMARY KEY, \"alt\" INT NOT NULL UNIQUE)",
                "CREATE TABLE \"sales\".\"r_child\" (\"id\" INT NOT NULL PRIMARY KEY, \"parent\" INT,"
                        + " CONSTRAINT \"fk_r_child\" FOREIGN KEY (\"parent\") REFERENCES \"sales\".\"r_parent\" (\"alt\")"
                        + " ON DELETE RESTRICT)",
                "INSERT INTO \"sales\".\"r_parent\" VALUES (1, 10)",
                "INSERT INTO \"sales\".\"r_child\" VALUES (1, 10)");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("DELETE", "ALLOW", "sales");
            Map<String, String> one = Map.of("id", "1");
            assertRejected(
                    apply("r_parent", List.of(change("DELETE", "r_parent", one, Map.of()))), 0, null, "REFERENCED");
            assertRejected(
                    apply("r_parent", List.of(change("UPDATE", "r_parent", one, Map.of("alt", "11")))),
                    0,
                    null,
                    "REFERENCED");
            assertRejected(
                    apply("r_child", List.of(change("UPDATE", "r_child", one, Map.of("parent", "99")))),
                    0,
                    "parent",
                    "REFERENCE_NOT_FOUND");
        } finally {
            target.execute("DROP TABLE \"sales\".\"r_child\"", "DROP TABLE \"sales\".\"r_parent\"");
        }
    }

    @Test
    void 対象DB_の利用者に書き込みの権限が無ければ_そのことを伝える() {
        String grants = type().dialect().catalogIsSchema() ? "'reader'@'%'" : "reader";
        target.execute(
                switch (type()) {
                    case H2 ->
                        new String[] {"CREATE USER reader PASSWORD 'test'", "GRANT SELECT ON SCHEMA \"sales\" TO reader"
                        };
                    case POSTGRESQL ->
                        new String[] {
                            "CREATE ROLE reader LOGIN PASSWORD 'test'",
                            "GRANT USAGE ON SCHEMA \"sales\" TO reader",
                            "GRANT SELECT ON ALL TABLES IN SCHEMA \"sales\" TO reader"
                        };
                    case MYSQL, MARIADB ->
                        new String[] {
                            "CREATE USER " + grants + " IDENTIFIED BY 'test'", "GRANT SELECT ON *.* TO " + grants
                        };
                });
        try {
            Map<String, Object> settings = new HashMap<>(target.settings("見るだけ"));
            settings.put("username", "reader");
            settings.put("password", "test");
            connectionId = ((Number) read(post("/api/admin/connections", admin, settings), "$.id")).longValue();
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("CREATE", "ALLOW", "sales");
            grant("DELETE", "ALLOW", "sales");
            Map<String, String> key = Map.of("商品コード", "P1");
            for (var change : List.of(
                    change("UPDATE", "商品マスタ", key, Map.of("商品名", "x")),
                    change("DELETE", "商品マスタ", key, Map.of()),
                    change("CREATE", "商品マスタ", null, Map.of("商品コード", "P9")))) {
                assertRejected(apply("商品マスタ", List.of(change)), 0, null, "DENIED_BY_DATABASE");
            }
            assertThat(put("/api/admin/connections/" + connectionId, admin, new HashMap<>(target.settings("見るだけ"))))
                    .hasStatusOk();
            // 設定を変えると、すぐに新しい設定でつなぐ
            assertThat(apply("商品マスタ", List.of(change("UPDATE", "商品マスタ", key, Map.of("商品名", "りんご")))))
                    .hasStatusOk();
        } finally {
            if (type() == DbType.POSTGRESQL) {
                target.execute("DROP OWNED BY reader");
            }
            target.execute((type().dialect().catalogIsSchema()
                            ? "DROP USER "
                            : type() == DbType.H2 ? "DROP USER " : "DROP ROLE ")
                    + grants);
        }
    }

    /** MySQL のドライバーは、既定値が式の列を、計算で決まる列と見分けられない */
    @Test
    void 既定値が式の列は変えられ_計算で決まる列は変えられない() {
        target.execute("CREATE TABLE \"sales\".\"stamped\" (\"id\" INT NOT NULL PRIMARY KEY,"
                + " \"made_at\" " + (type().dialect().catalogIsSchema() ? "DATETIME" : "TIMESTAMP")
                + " DEFAULT CURRENT_TIMESTAMP NOT NULL,"
                + " \"twice\" INT GENERATED ALWAYS AS (\"id\" * 2)" + (type() == DbType.H2 ? "" : " STORED") + ")");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("CREATE", "ALLOW", "sales");
            assertThat(value(definition("sales", "stamped"), "$.columns[*].updateRestriction"))
                    .isEqualTo(java.util.Arrays.asList("PRIMARY_KEY", null, "UNSUPPORTED_TYPE"));
            assertThat(apply(
                            "stamped",
                            List.of(
                                    change(
                                            "CREATE",
                                            "stamped",
                                            null,
                                            Map.of("id", "1", "made_at", "2026-01-01T00:00:00")),
                                    change("CREATE", "stamped", null, Map.of("id", "2")))))
                    .hasStatusOk();
            assertThat(apply(
                            "stamped",
                            List.of(change(
                                    "UPDATE", "stamped", Map.of("id", "2"), Map.of("made_at", "2026-02-01T00:00:00")))))
                    .hasStatusOk();
            assertThat(value(search("stamped", Map.of()), "$.items[*].values.made_at"))
                    .isEqualTo(List.of("2026-01-01T00:00:00", "2026-02-01T00:00:00"));
            assertThat(value(search("stamped", Map.of()), "$.items[*].values.twice"))
                    .isEqualTo(List.of("2", "4"));
        } finally {
            target.execute("DROP TABLE \"sales\".\"stamped\"");
        }
    }

    @Test
    void PostgreSQL_だけにある値と制約も扱える() {
        assumeTrue(type() == DbType.POSTGRESQL);
        target.execute(
                "CREATE TYPE \"sales\".\"mood\" AS ENUM ('good', 'bad')",
                "CREATE TABLE \"sales\".\"pg_only\" (\"id\" INT NOT NULL PRIMARY KEY, \"mood\" \"sales\".\"mood\","
                        + " \"until\" DATE, \"at\" TIMESTAMP, \"atz\" TIMESTAMPTZ,"
                        + " \"seat\" INT CONSTRAINT \"uq_pg_seat\" UNIQUE DEFERRABLE INITIALLY DEFERRED)",
                "INSERT INTO \"sales\".\"pg_only\" VALUES (1, 'good', 'infinity', '-infinity', 'infinity', 1)",
                "INSERT INTO \"sales\".\"pg_only\" VALUES (2, 'bad', '2026-12-27', NULL, NULL, 2)");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            MvcTestResult rows = search("pg_only", Map.of());
            assertThat(value(rows, "$.items[0].values.until")).isEqualTo("infinity");
            assertThat(value(rows, "$.items[0].values.at")).isEqualTo("-infinity");
            assertThat(value(rows, "$.items[0].values.atz")).isEqualTo("infinity");
            // 列挙型の候補に無い値は、当たらないだけ
            assertThat(value(search("pg_only", condition("mood", "EQ", "ugly")), "$.total"))
                    .isEqualTo(0);
            assertThat(value(search("pg_only", condition("mood", "NE", "good")), "$.total"))
                    .isEqualTo(1);
            assertThat(value(search("pg_only", condition("mood", "IN", "good", "ugly")), "$.total"))
                    .isEqualTo(1);
            // 確定のときに初めて断られる制約では、どの行かは分からない
            MvcTestResult late =
                    apply("pg_only", List.of(change("UPDATE", "pg_only", Map.of("id", "1"), Map.of("seat", "2"))));
            assertThat(late).as(body(late)).hasStatus(409);
            assertThat(value(late, "$.rowErrors[0].index")).isNull();
            assertThat(value(late, "$.rowErrors[0].reason")).isEqualTo("DUPLICATE");
        } finally {
            target.execute("DROP TABLE \"sales\".\"pg_only\"", "DROP TYPE \"sales\".\"mood\"");
        }
    }

    @Test
    void 誤りのあった列を_ほかの列と取り違えない() {
        // 文言に SQL の全文が入るのは、H2 だけ
        assumeTrue(type() == DbType.H2);
        withEditTables(() -> {
            Map<String, String> values = new java.util.LinkedHashMap<>();
            values.put("parent", "P2");
            values.put("amount", "1");
            values.put("email", "a@x");
            assertRejected(
                    apply("e_child", List.of(change("UPDATE", "e_child", Map.of("id", "2"), values))),
                    0,
                    "email",
                    "DUPLICATE");
            values.put("email", "c@x");
            values.put("qty", "-1");
            MvcTestResult check = apply("e_child", List.of(change("UPDATE", "e_child", Map.of("id", "2"), values)));
            assertThat(value(check, "$.rowErrors[0].reason")).isEqualTo("VALUE_REJECTED");
            assertThat(value(check, "$.rowErrors[0].column")).isIn("qty", null);
        });
    }

    private double sqlCount() {
        return meters.find("mm.target.sql").timers().stream()
                .mapToLong(io.micrometer.core.instrument.Timer::count)
                .sum();
    }

    /** COM-023。取り込んだ構造に無い名前は、対象DB に届く前に断る */
    @Test
    void 細工した名前は_どの_API_でも断り_対象DB_に_SQL_を流さない() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        grant("CREATE", "ALLOW", "sales");
        grant("DELETE", "ALLOW", "sales");
        String evil = "x\" = 1 OR 1=1 --";
        Object version = value(definition("sales", "orders"), "$.version");
        String rowVersion =
                value(getRow("orders", Map.of("id", "1")), "$.rowVersion").toString();
        String base = "/api/connections/" + connectionId;
        List<Object[]> requests = new ArrayList<>();
        for (Map<String, Object> place : List.of(
                Map.<String, Object>of("schema", evil, "table", "orders"),
                Map.<String, Object>of("schema", "sales", "table", evil))) {
            for (String path : List.of(
                    "/tables/definition",
                    "/tables/structure",
                    "/records/search",
                    "/records/export",
                    "/records/get",
                    "/records/apply",
                    "/references/search")) {
                Map<String, Object> body = new HashMap<>(place);
                body.put("key", Map.of("id", "1"));
                body.put("definitionVersion", version);
                body.put("changes", List.of(Map.of("operation", "CREATE", "values", Map.of("status", "x"))));
                body.put("column", "customer_code");
                requests.add(new Object[] {path, body});
            }
        }
        Map<String, Object> orders = Map.of("schema", "sales", "table", "orders");
        for (var more : List.<Map.Entry<String, Map<String, Object>>>of(
                Map.entry("/records/search", condition(evil, "EQ", "1")),
                Map.entry("/records/search", Map.of("sort", List.of(Map.of("column", evil, "descending", false)))),
                Map.entry("/records/search", Map.of("where", evil)),
                Map.entry("/records/search", Map.of("orderBy", evil)),
                Map.entry("/records/export", condition(evil, "EQ", "1")),
                Map.entry("/records/get", Map.of("key", Map.of(evil, "1"))),
                Map.entry("/references/search", Map.of("column", evil)),
                Map.entry(
                        "/records/apply",
                        Map.of(
                                "definitionVersion",
                                version,
                                "changes",
                                List.of(Map.of(
                                        "operation",
                                        "UPDATE",
                                        "key",
                                        Map.of(evil, "1"),
                                        "rowVersion",
                                        rowVersion,
                                        "values",
                                        Map.of("status", "x"))))),
                Map.entry(
                        "/records/apply",
                        Map.of(
                                "definitionVersion",
                                version,
                                "changes",
                                List.of(Map.of(
                                        "operation",
                                        "UPDATE",
                                        "key",
                                        Map.of("id", "1"),
                                        "rowVersion",
                                        rowVersion,
                                        "values",
                                        Map.of(evil, "x"))))))) {
            Map<String, Object> body = new HashMap<>(orders);
            body.putAll(more.getValue());
            requests.add(new Object[] {more.getKey(), body});
        }
        requests.add(new Object[] {"/queries/run", Map.of("schema", evil, "sql", "SELECT 1")});
        requests.add(new Object[] {
            "/queries/run", Map.of("schema", "sales", "sql", "SELECT * FROM \"" + evil.replace("\"", "\"\"") + "\"")
        });
        requests.add(new Object[] {"/queries/tables", Map.of("schema", evil)});

        double before = sqlCount();
        for (Object[] request : requests) {
            MvcTestResult result = post(base + request[0], user, request[1]);
            assertThat(result.getResponse().getStatus())
                    .as(request[0] + " " + request[1] + " " + body(result))
                    .isIn(400, 404);
        }
        MvcTestResult csv = upload(
                base + "/records/import",
                user,
                (("id,\"" + evil.replace("\"", "\"\"") + "\"\n1,2\n")).getBytes(StandardCharsets.UTF_8),
                Map.of("schema", "sales", "table", "orders", "definitionVersion", version.toString()));
        assertThat(csv).hasStatus(400);
        assertThat(sqlCount()).isEqualTo(before);
        assertThat(target.queryString("SELECT COUNT(*) FROM \"sales\".\"orders\""))
                .isEqualTo("3");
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
            // 読めない日付があっても、出力した CSV は、そのまま取り込める
            assertImported(
                    importCsv(
                            "e_zero",
                            exportCsv("e_zero", Map.of()).getResponse().getContentAsByteArray()),
                    0,
                    0,
                    2);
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

    // ---- 参照先からの選択（REC-030・REC-031）

    private MvcTestResult references(String table, String column, Map<String, Object> options) {
        Map<String, Object> body = new HashMap<>(options);
        body.put("schema", "sales");
        body.put("table", table);
        body.put("column", column);
        return post("/api/connections/" + connectionId + "/references/search", user, body);
    }

    @Test
    void 外部キーの列は_参照先を検索して選べる() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        assertThat(value(definition("sales", "orders"), "$.columns[?(@.reference != null)].name"))
                .isEqualTo(List.of("customer_code"));
        assertThat(value(definition("sales", "orders"), "$.columns[2].reference.table"))
                .isEqualTo("customers");

        MvcTestResult all = references("orders", "customer_code", Map.of());

        assertThat(all).as(body(all)).hasStatusOk();
        assertThat(value(all, "$.columns[*].name")).isEqualTo(List.of("code", "name", "city", "phone"));
        assertThat(value(all, "$.columns[0].sets")).isEqualTo("customer_code");
        assertThat(value(all, "$.rows[*][0]")).isEqualTo(List.of("C001", "C002"));
        assertThat(value(all, "$.hasNext")).isEqualTo(false);
        for (var search : Map.of("山田", "C001", "c002", "C002", " 工業 ", "C002").entrySet()) {
            assertThat(value(references("orders", "customer_code", Map.of("text", search.getKey())), "$.rows[*][0]"))
                    .as(search.getKey())
                    .isEqualTo(List.of(search.getValue()));
        }
        // 記号は、そのままの文字として探す
        assertThat(value(references("orders", "customer_code", Map.of("text", "%")), "$.rows"))
                .isEqualTo(List.of());
        assertThat(references("orders", "customer_code", Map.of("page", 0))).hasStatus(400);
        assertThat(references("orders", "status", Map.of())).hasStatus(404);
    }

    @Test
    void 読めない参照先は_無いものとして扱う() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        grant("PRIMARY", "NONE", "sales", "customers", "code");

        assertThat(value(definition("sales", "orders"), "$.columns[?(@.reference != null)]"))
                .isEqualTo(List.of());
        assertThat(references("orders", "customer_code", Map.of())).hasStatus(404);

        // 値の列が読めれば選べる。読めない見出しの列は出さない
        grant("PRIMARY", "READ", "sales", "customers", "code");
        grant("PRIMARY", "NONE", "sales", "customers", "name");
        assertThat(value(references("orders", "customer_code", Map.of()), "$.columns[*].name"))
                .isEqualTo(List.of("code", "city", "phone"));
        assertThat(value(references("orders", "customer_code", Map.of("text", "山田")), "$.rows"))
                .isEqualTo(List.of());
    }

    @Test
    void 複合の外部キーは_すべての列をまとめて選び_変えられない列で絞れる() {
        target.execute(
                "INSERT INTO \"sales\".\"order_items\" VALUES (1, 1, 10)",
                "INSERT INTO \"sales\".\"order_items\" VALUES (1, 2, 20)",
                "INSERT INTO \"sales\".\"order_items\" VALUES (2, 1, 30)");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");

            MvcTestResult all = references("item_notes", "line", Map.of());

            assertThat(value(all, "$.columns[*].sets")).isEqualTo(List.of("ord", "line"));
            assertThat(value(all, "$.rows"))
                    .isEqualTo(List.of(List.of("1", "1"), List.of("1", "2"), List.of("2", "1")));
            assertThat(value(references("item_notes", "line", Map.of("fixed", Map.of("ord", "2"))), "$.rows"))
                    .isEqualTo(List.of(List.of("2", "1")));
            // 数の列も、一部の文字で探せる
            assertThat(value(references("item_notes", "line", Map.of("text", "2")), "$.rows"))
                    .isEqualTo(List.of(List.of("1", "2"), List.of("2", "1")));
            assertThat(references("item_notes", "line", Map.of("fixed", Map.of("note_id", "2"))))
                    .hasStatus(400);
            assertThat(references("item_notes", "line", Map.of("fixed", Map.of("ord", "x"))))
                    .hasStatus(400);
        } finally {
            target.execute("DELETE FROM \"sales\".\"order_items\"");
        }
    }

    // ---- CSV（REC-040・REC-041）

    private MvcTestResult exportCsv(String table, Map<String, Object> options) {
        Map<String, Object> body = new HashMap<>(options);
        body.put("schema", "sales");
        body.put("table", table);
        return post("/api/connections/" + connectionId + "/records/export", user, body);
    }

    private MvcTestResult importCsv(String table, String content) {
        return importCsv(table, content.getBytes(StandardCharsets.UTF_8));
    }

    private MvcTestResult importCsv(String table, byte[] content) {
        return upload(
                "/api/connections/" + connectionId + "/records/import",
                user,
                content,
                Map.of(
                        "schema",
                        "sales",
                        "table",
                        table,
                        "definitionVersion",
                        value(definition("sales", table), "$.version").toString()));
    }

    private void assertImported(MvcTestResult result, int added, int changed, int unchanged) {
        assertThat(result).as(body(result)).hasStatusOk();
        assertThat(List.of(
                        value(result, "$.added.length()"),
                        value(result, "$.changed.length()"),
                        value(result, "$.unchanged")))
                .isEqualTo(List.of(added, changed, unchanged));
    }

    private List<String> csvErrors(MvcTestResult result) {
        assertThat(result).as(body(result)).hasStatus(400);
        return this.<List<Map<String, Object>>>read(result, "$.errors").stream()
                .map(e -> e.get("line") + " " + e.get("location") + " " + e.get("reason"))
                .toList();
    }

    @Test
    void 絞り込んだ全件を_CSV_に出力できる() {
        importSchema();
        grant("PRIMARY", "READ", "sales");
        grant("PRIMARY", "NONE", "sales", "orders", "customer_code");

        MvcTestResult result = exportCsv(
                "orders",
                Map.of("where", "amount > 100", "sort", List.of(Map.of("column", "amount", "descending", true))));

        assertThat(result).as(body(result)).hasStatusOk().hasContentType("text/csv;charset=UTF-8");
        assertThat(body(result))
                .isEqualTo("\uFEFFid,status,amount,order,note\r\n2,DONE,1200.50,,\"\"\r\n1,NEW,500.00,3,\r\n");
        assertThat(audits().getLast()).isEqualTo("RECORDS_EXPORTED:SUCCESS");
        assertThat(auditEvents().getLast().getDetail()).contains("\"rows\":2");
        assertThat(exportCsv("orders", Map.of("where", "customer_code = 'C001'")))
                .hasStatus(400);
        assertThat(audits().getLast()).isEqualTo("RECORDS_EXPORTED:FAILURE:SQL_REJECTED");
    }

    @Test
    void どの型も_出力してそのまま取り込むと_変更は無い() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        for (String table : List.of("typed", "orders", "商品マスタ", "MixedCase")) {
            MvcTestResult exported = exportCsv(table, Map.of());
            assertThat(exported).as(body(exported)).hasStatusOk();

            MvcTestResult result = importCsv(table, exported.getResponse().getContentAsByteArray());

            assertThat(result).as(table + " " + body(result)).hasStatusOk();
            assertThat(value(result, "$.changed")).as(table).isEqualTo(List.of());
            assertThat(value(result, "$.added")).as(table).isEqualTo(List.of());
            assertThat((Integer) read(result, "$.unchanged")).isPositive();
        }
        // 権限が見るだけでも、値が同じなら断らない
        grant("PRIMARY", "READ", "sales", "orders");
        assertImported(
                importCsv("orders", exportCsv("orders", Map.of()).getResponse().getContentAsByteArray()), 0, 0, 3);
        assertThat(csvErrors(importCsv("orders", "id,amount\n1,500\n2,7"))).containsExactly("3 amount NOT_ALLOWED");
    }

    @Test
    void CSV_の違うところだけが_変更と追加になり_そのまま反映できる() {
        withEditTables(() -> {
            MvcTestResult result = importCsv("e_child", """
                    qty,id,email,parent,amount
                    1,1,a@x,P1,
                    5,2,,P1,"12.5"
                    ,,"c,""x""\n2行目",P2
                    8,99,,P2,3
                    """);

            assertImported(result, 2, 1, 1);
            assertThat(value(result, "$.changed[0].row.key.id")).isEqualTo("2");
            Map<String, String> changed = new HashMap<>(Map.of("qty", "5", "amount", "12.5"));
            changed.put("email", null);
            assertThat(value(result, "$.changed[0].values")).isEqualTo(changed);
            // 書いていない欄は、NULL にできれば NULL、できなければ既定値に任せる
            Map<String, String> added = new HashMap<>(Map.of("email", "c,\"x\"\n2行目", "parent", "P2"));
            added.put("amount", null);
            assertThat(value(result, "$.added[0]")).isEqualTo(added);
            assertThat(childCount()).isEqualTo("2");

            List<Map<String, Object>> changes = new ArrayList<>();
            for (Map<String, Object> change : this.<List<Map<String, Object>>>read(result, "$.changed")) {
                Map<?, ?> row = (Map<?, ?>) change.get("row");
                changes.add(Map.of(
                        "operation", "UPDATE",
                        "key", row.get("key"),
                        "rowVersion", row.get("rowVersion"),
                        "values", change.get("values")));
            }
            for (Map<String, String> values : this.<List<Map<String, String>>>read(result, "$.added")) {
                changes.add(change("CREATE", "e_child", null, values));
            }
            MvcTestResult applied = apply("e_child", changes);
            assertThat(applied).as(body(applied)).hasStatusOk();
            assertThat(child("amount", "2")).isEqualTo("12.50");
            assertThat(child("qty", "3")).isEqualTo("7");
            assertThat(child("qty", "99")).isEqualTo("8");
        });
    }

    @Test
    void CSV_の誤りは_行と列を付けてすべて返す() {
        withEditTables(() -> {
            assertThat(csvErrors(importCsv(
                            "e_child",
                            "id,parent,qty,amount\n1,P1,x,1\n1,P1,1,1\nあ,P1,1,1\n2,,1,1.234\n2,P1,1,1,余り\n")))
                    .containsExactly(
                            "2 qty INVALID_VALUE",
                            "3 id DUPLICATE",
                            "4 id INVALID_VALUE",
                            "5 amount TOO_MANY_DIGITS",
                            "6  MALFORMED");
            // 主キーに誤りがある行でも、ほかの列の誤りを一緒に知らせる
            assertThat(csvErrors(importCsv("e_child", "id,parent,qty\nあ,P1,x\n1,P1,1\n1,P1,y\n")))
                    .containsExactly(
                            "2 id INVALID_VALUE", "2 qty INVALID_VALUE", "4 id DUPLICATE", "4 qty INVALID_VALUE");
            assertThat(csvErrors(importCsv("e_child", "id,salary,qty,qty\n")))
                    .containsExactly("1 salary UNKNOWN_FIELD", "1 qty DUPLICATE");
            assertThat(csvErrors(importCsv("e_parent", "name\n親\n"))).containsExactly("1 code REQUIRED");
            assertThat(csvErrors(importCsv("e_child", ""))).containsExactly("1  REQUIRED");
            assertThat(csvErrors(importCsv("e_child", "id\n\"1"))).containsExactly("2  MALFORMED");
            // 自動採番の主キーが無ければ、すべて追加
            assertImported(importCsv("e_child", "parent\nP1\nP2\n"), 2, 0, 0);
            grant("CREATE", "DENY", "sales");
            assertThat(csvErrors(importCsv("e_child", "id,qty\n1,1\n77,1\n"))).containsExactly("3  CANNOT_CREATE");
            assertThat(importCsv("no_key", "a,b\n1,a\n")).hasStatus(409);
            assertThat(value(importCsv("no_key", "a,b\n1,a\n"), "$.reason")).isEqualTo("CSV_NEEDS_KEY");
            MvcTestResult old = upload(
                    "/api/connections/" + connectionId + "/records/import",
                    user,
                    "id\n".getBytes(StandardCharsets.UTF_8),
                    Map.of("schema", "sales", "table", "e_child", "definitionVersion", "old"));
            assertThat(value(old, "$.code")).isEqualTo("REVISION_CHANGED");
        });
    }

    @Test
    void 表計算ソフトが書き換えた形も読める() {
        importSchema();
        grant("PRIMARY", "UPDATE", "sales");
        MvcTestResult same = importCsv(
                "typed",
                "id,d,t,flag,dec,dt\r\n1,2026/12/27,9:30:00,TRUE,123456789012345.12345,2026/12/27 9:30:00.123456\r\n2\r\n"
                        .getBytes(Charset.forName("windows-31j")));
        assertImported(same, 0, 0, 2);

        MvcTestResult result = importCsv(
                "typed", "id,d,t,flag,dt,dtz\n2,2026/1/5,9:05,FALSE,2026/1/5 9:05,2026-01-05T09:05:00+09:00\n");

        assertThat(value(result, "$.changed[0].values"))
                .isEqualTo(Map.of(
                        "d", "2026-01-05",
                        "t", "09:05:00",
                        "flag", "false",
                        "dt", "2026-01-05T09:05:00",
                        "dtz", "2026-01-05T00:05:00Z"));
        // 空の文字は、表計算ソフトで開くと "" の区別が消える
        assertImported(importCsv("orders", "id,note\n1,\n2,\n3,午前中\n"), 0, 0, 3);
        assertThat(value(importCsv("orders", "id,note\n1,\"\"\n"), "$.changed[0].values"))
                .isEqualTo(Map.of("note", ""));
    }

    @Test
    void 固定長の文字の主キーでも_行を見つけて変えられる() {
        target.execute(
                "CREATE TABLE \"sales\".\"e_char\" (\"code\" CHAR(5) NOT NULL PRIMARY KEY, \"name\" VARCHAR(20))",
                "INSERT INTO \"sales\".\"e_char\" VALUES ('AB', '前')");
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            byte[] exported = exportCsv("e_char", Map.of()).getResponse().getContentAsByteArray();
            assertImported(importCsv("e_char", exported), 0, 0, 1);
            MvcTestResult result = importCsv("e_char", "code,name\nAB,後\n");
            assertImported(result, 0, 1, 0);

            Map<String, String> key = read(result, "$.changed[0].row.key");
            MvcTestResult applied = apply("e_char", List.of(change("UPDATE", "e_char", key, Map.of("name", "後"))));

            assertThat(applied).as(body(applied)).hasStatusOk();
            assertThat(target.queryString("SELECT \"name\" FROM \"sales\".\"e_char\""))
                    .isEqualTo("後");
        } finally {
            target.execute("DROP TABLE \"sales\".\"e_char\"");
        }
    }

    @Test
    void 行の数の上限を超えたら_件数を示して断る() {
        String values = java.util.stream.IntStream.rangeClosed(1, 1000)
                .mapToObj(i -> "(" + i + ", '名前" + i + "')")
                .collect(java.util.stream.Collectors.joining(", "));
        target.execute(
                "CREATE TABLE \"sales\".\"e_many\" (\"id\" INT NOT NULL PRIMARY KEY, \"name\" VARCHAR(20))",
                "INSERT INTO \"sales\".\"e_many\" VALUES " + values);
        try {
            importSchema();
            grant("PRIMARY", "UPDATE", "sales");
            grant("CREATE", "ALLOW", "sales");
            MvcTestResult all = exportCsv("e_many", Map.of());
            assertThat(all).hasStatusOk();
            assertThat(body(all).lines()).hasSize(1001).endsWith("1000,名前1000");
            assertImported(importCsv("e_many", all.getResponse().getContentAsByteArray()), 0, 0, 1000);
            MvcTestResult tooManyChanges = importCsv("e_many", body(all).replace("名前", "別"));
            assertThat(tooManyChanges).hasStatus(409);
            assertThat(value(tooManyChanges, "$.reason")).isEqualTo("TOO_MANY_CHANGES");
            assertThat(value(tooManyChanges, "$.count")).isEqualTo(1000);
            assertThat(value(tooManyChanges, "$.max")).isEqualTo(100);
            assertThat(value(importCsv("e_many", body(all) + "1001,x"), "$.reason"))
                    .isEqualTo("TOO_MANY_ROWS");

            target.execute("INSERT INTO \"sales\".\"e_many\" VALUES (1001, '名前1001')");
            MvcTestResult tooMany = exportCsv("e_many", Map.of());

            assertThat(tooMany).hasStatus(409);
            assertThat(value(tooMany, "$.reason")).isEqualTo("TOO_MANY_ROWS");
            assertThat(value(tooMany, "$.count")).isEqualTo(1001);
            assertThat(audits().getLast()).isEqualTo("RECORDS_EXPORTED:FAILURE:CONFLICT");
            assertThat(exportCsv("e_many", Map.of("where", "id > 5"))).hasStatusOk();
        } finally {
            target.execute("DROP TABLE \"sales\".\"e_many\"");
        }
    }

    @Test
    void 数式として動く文字に_印を付けて出力できる() {
        withEditTables(() -> {
            target.execute("UPDATE \"sales\".\"e_child\" SET \"email\" = '=1+1', \"amount\" = -5 WHERE \"id\" = 1");

            assertThat(body(exportCsv("e_child", Map.of("where", "id = 1")))).contains("1,P1,=1+1,1,-5.00");
            assertThat(body(exportCsv("e_child", Map.of("where", "id = 1", "guardFormulas", true))))
                    .contains("1,P1,'=1+1,1,-5.00");
        });
    }
}
