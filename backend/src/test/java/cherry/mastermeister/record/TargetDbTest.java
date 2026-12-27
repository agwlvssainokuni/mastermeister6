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
                        search("orders", Map.of("sort", List.of(Map.of("column", "order", "direction", "ASC")))),
                        "$.items[*].values.order"))
                .isEqualTo(ascending);
        assertThat(value(
                        search("orders", Map.of("sort", List.of(Map.of("column", "order", "direction", "DESC")))),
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

        MvcTestResult notes = definition("sales", "item_notes");
        assertThat(value(notes, "$.primaryKey")).isEqualTo(List.of("note_id"));
        assertThat(value(notes, "$.foreignKeys[0].columns")).isEqualTo(List.of("ord", "line"));
        assertThat(value(notes, "$.foreignKeys[0].refTable")).isEqualTo("order_items");
        assertThat(value(notes, "$.foreignKeys[0].refColumns")).isEqualTo(List.of("order_id", "line_no"));
        assertThat(value(definition("sales", "customers"), "$.uniques[*].columns"))
                .isEqualTo(List.of(List.of("name", "city")));

        // 参照先の列が見えなければ、外部キーごと見せない
        grant("PRIMARY", "NONE", "sales", "order_items", "line_no");
        assertThat(value(definition("sales", "item_notes"), "$.foreignKeys")).isEqualTo(List.of());
        MvcTestResult items = definition("sales", "order_items");
        assertThat(value(items, "$.primaryKey")).isEqualTo(List.of());
        assertThat(value(items, "$.columns[*].primaryKey")).isEqualTo(List.of(false, false));
        assertThat(value(items, "$.foreignKeys[*].refTable")).isEqualTo(List.of("orders"));
        grant("PRIMARY", "NONE", "sales", "customers", "city");
        assertThat(value(definition("sales", "customers"), "$.uniques")).isEqualTo(List.of());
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
}
