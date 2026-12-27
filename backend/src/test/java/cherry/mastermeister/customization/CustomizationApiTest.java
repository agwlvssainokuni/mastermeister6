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
package cherry.mastermeister.customization;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** カスタマイズ定義（REC-050〜052）。 */
class CustomizationApiTest extends ApiTest {

    private static final String YAML = """
            version: 1
            tables:
              - schema: sales
                table: c_orders
                label: {ja: 注文, en: Orders}
                defaultSort:
                  - {column: amount, direction: DESC}
                columns:
                  - column: status
                    label: {ja: 状態, en: Status}
                    order: 1
                    widget: SELECT
                    options:
                      - {value: NEW, label: {ja: 新規, en: New}}
                      - {value: DONE, label: 完了}
                  - column: customer
                    reference: {schema: sales, table: customers, column: code, labels: [name]}
                  - column: zip
                    validations:
                      - {type: REQUIRED}
                      - {type: PATTERN, pattern: '[0-9]{3}-[0-9]{4}', message: {ja: 000-0000 の形で入力してください, en: Use 000-0000}}
                  - column: amount
                    validations:
                      - {type: RANGE, min: 0, max: 1000000}
                  - column: updated_by
                    readOnly: true
                  - column: memo
                    hidden: true
            """;

    private final TargetDatabase target = TargetDatabase.of(DbType.H2);
    private String admin;
    private String user;
    private long userId;
    private Object connection;
    private String path;

    @BeforeEach
    void setUp() {
        target.execute(
                "CREATE TABLE \"sales\".\"c_orders\" (\"id\" INT PRIMARY KEY, \"amount\" DECIMAL(12, 2), \"status\" VARCHAR(10),"
                        + " \"customer\" VARCHAR(10), \"zip\" VARCHAR(10), \"updated_by\" VARCHAR(10), \"memo\" VARCHAR(10))",
                "INSERT INTO \"sales\".\"c_orders\" VALUES (1, 10, 'NEW', 'C001', '100-0001', 'x', 'secret')",
                "INSERT INTO \"sales\".\"c_orders\" VALUES (2, 20, 'DONE', 'C001', '100-0002', 'x', 'secret')");
        createUser("admin@example.com", true);
        userId = createUser("taro@example.com", false).getId();
        admin = tokenOf("admin@example.com");
        user = tokenOf("taro@example.com");
        connection = value(post("/api/admin/connections", admin, target.settings("販売管理")), "$.id");
        importSchema();
        path = "/api/admin/connections/" + connection + "/customization";
        grant("PRIMARY", "UPDATE", null);
        grant("CREATE", "ALLOW", null);
    }

    @AfterEach
    void tearDown() {
        target.execute("DROP TABLE \"sales\".\"c_orders\"");
    }

    private MvcTestResult importSchema() {
        return post("/api/admin/connections/" + connection + "/import", admin, null);
    }

    private void grant(String field, String value, String column) {
        Map<String, Object> scope = new HashMap<>(Map.of("schema", "sales"));
        if (column != null) {
            scope.put("table", "c_orders");
            scope.put("column", column);
        }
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

    private MvcTestResult preview(String yaml) {
        return upload(path + "/import/preview", admin, yaml);
    }

    private void load(String yaml) {
        MvcTestResult preview = preview(yaml);
        assertThat(preview).as(body(preview)).hasStatusOk();
        assertThat(upload(path + "/import?revision=" + value(preview, "$.revision"), admin, yaml))
                .hasStatusOk();
    }

    private MvcTestResult call(String api, Map<String, Object> more) {
        Map<String, Object> body = new HashMap<>(Map.of("schema", "sales", "table", "c_orders"));
        body.putAll(more);
        return post("/api/connections/" + connection + "/" + api, user, body);
    }

    private MvcTestResult definition() {
        return call("tables/definition", Map.of());
    }

    private MvcTestResult create(Map<String, String> values) {
        return call(
                "records/apply",
                Map.of(
                        "definitionVersion",
                        value(definition(), "$.version"),
                        "changes",
                        List.of(Map.of("operation", "CREATE", "values", values))));
    }

    @Test
    void 取り込むと_定義と一覧に効き_出力は同じ内容になる() {
        assertThat(value(preview(YAML), "$.added")).isEqualTo(1);
        load(YAML);

        MvcTestResult definition = definition();
        assertThat(value(definition, "$.label.en")).isEqualTo("Orders");
        // 順を決めた列が先で、ほかは DB の順。隠した列は出ない
        assertThat(value(definition, "$.columns[*].name"))
                .isEqualTo(List.of("status", "id", "amount", "customer", "zip", "updated_by"));
        assertThat(value(definition, "$.columns[0].widget")).isEqualTo("SELECT");
        assertThat(value(definition, "$.columns[0].options[*].label.ja")).isEqualTo(List.of("新規", "完了"));
        assertThat(value(definition, "$.columns[5].updateRestriction")).isEqualTo("READ_ONLY_BY_CUSTOMIZATION");
        MvcTestResult rows = call("records/search", Map.of());
        assertThat(value(rows, "$.items[*].values.id")).isEqualTo(List.of("2", "1"));
        assertThat(body(rows)).doesNotContain("secret");
        assertThat(value(rows, "$.definitionVersion")).isEqualTo(value(definition, "$.version"));
        // 隠した列も、手入力の条件と構造の画面では使える
        assertThat(value(call("records/search", Map.of("where", "memo = 'secret'")), "$.total"))
                .isEqualTo(2);
        assertThat(body(call("tables/structure", Map.of()))).contains("memo");
        assertThat(value(
                        post("/api/connections/" + connection + "/tables", user, null),
                        "$[?(@.name=='c_orders')].label.ja"))
                .isEqualTo(List.of("注文"));

        String exported = body(get(path + "/export", admin));
        assertThat(exported)
                .isEqualTo(YAML.replace(
                        "{value: NEW, label: {ja: 新規, en: New}}", "{value: NEW, label: {ja: 新規, en: New}}"));
        assertThat(value(preview(exported), "$.unchanged")).isEqualTo(1);
        assertThat(value(preview("version: 1"), "$.changes[0].kind")).isEqualTo("REMOVED");
        assertThat(audits()).contains("CUSTOMIZATION_IMPORTED:SUCCESS", "CUSTOMIZATION_EXPORTED:SUCCESS");
    }

    @Test
    void 検証は_サーバーで行う() {
        load(YAML);

        MvcTestResult result = create(Map.of(
                "id", "3", "status", "OTHER", "amount", "-1", "zip", "1000001", "updated_by", "me", "memo", "x"));

        assertThat(result).hasStatus(400);
        assertThat(this.<List<Map<String, Object>>>read(result, "$.rowErrors").stream()
                        .map(e -> e.get("column") + " " + e.get("reason")))
                .containsExactlyInAnyOrder(
                        "status NOT_A_CHOICE",
                        "amount OUT_OF_RANGE",
                        "zip PATTERN_MISMATCH",
                        "updated_by NOT_ALLOWED",
                        "null NOT_ALLOWED");
        assertThat(value(create(Map.of("id", "3")), "$.rowErrors[0].column")).isEqualTo("zip");
        assertThat(create(Map.of("id", "3", "zip", "100-0003", "status", "DONE")))
                .hasStatusOk();
        assertThat(target.queryString("SELECT \"status\" FROM \"sales\".\"c_orders\" WHERE \"id\" = 3"))
                .isEqualTo("DONE");
    }

    @Test
    void 定義では_権限を超えられない() {
        grant("PRIMARY", "NONE", "memo");
        grant("PRIMARY", "READ", "status");
        load(YAML.replace("hidden: true", "hidden: false").replace("readOnly: true", "readOnly: false"));

        MvcTestResult definition = definition();
        assertThat(value(definition, "$.columns[*].name")).asString().doesNotContain("memo");
        assertThat(value(definition, "$.columns[0].updateRestriction")).isEqualTo("NO_PERMISSION");
    }

    @Test
    void 必ず値が要る列を編集できないと_追加できず_件数が分かる() {
        load("""
                version: 1
                tables:
                  - schema: sales
                    table: c_orders
                    columns:
                      - {column: id, readOnly: true}
                """);
        assertThat(value(definition(), "$.createRestriction")).isEqualTo("REQUIRED_COLUMN_NOT_EDITABLE");
        assertThat(value(definition(), "$.requiredNotEditable")).isEqualTo(1);
    }

    @Test
    void 終わらない正規表現でも_すぐに断る() {
        load("""
                version: 1
                tables:
                  - schema: sales
                    table: c_orders
                    columns:
                      - column: memo
                        validations: [{type: PATTERN, pattern: '(a+)+b'}]
                """);
        long start = System.nanoTime();
        MvcTestResult result = create(Map.of("id", "3", "memo", "aaaaaaaaaa"));
        assertThat(value(result, "$.rowErrors[0].reason")).isEqualTo("PATTERN_MISMATCH");
        assertThat(System.nanoTime() - start).isLessThan(20_000_000_000L);
    }

    @Test
    void 誤りはすべての場所と理由を返す() {
        MvcTestResult result = preview("""
                version: 1
                tables:
                  - schema: sales
                    table: no_such
                  - schema: sales
                    table: c_orders
                    columns:
                      - {column: nothing}
                      - {column: amount, widget: DATE}
                      - {column: status, widget: SELECT}
                      - {column: id, options: [{value: 1}, {value: x}, {value: 01}]}
                      - {column: zip, validations: [{type: PATTERN, pattern: '['}, {type: RANGE, min: 1}]}
                      - {column: customer, reference: {table: customers, column: code, labels: [no]}}
                      - {column: memo, readonly: true}
                      - {column: memo}
                """);

        assertThat(result).hasStatus(400);
        assertThat(this.<List<Map<String, Object>>>read(result, "$.errors").stream()
                        .map(e -> e.get("location") + " " + e.get("reason")))
                .containsExactly(
                        "tables[0].table NOT_FOUND",
                        "tables[1].columns[0].column NOT_FOUND",
                        "tables[1].columns[1].widget NOT_ALLOWED",
                        "tables[1].columns[2].options REQUIRED",
                        "tables[1].columns[3].options[1].value INVALID_VALUE",
                        "tables[1].columns[3].options[2].value DUPLICATE",
                        "tables[1].columns[4].validations[0].pattern INVALID_VALUE",
                        "tables[1].columns[4].validations[1].type NOT_ALLOWED",
                        "tables[1].columns[5].reference.labels NOT_FOUND",
                        "tables[1].columns[6].readonly UNKNOWN_FIELD",
                        "tables[1].columns[7] DUPLICATE");
    }

    @Test
    void 取り込み直しで無くなった列の定義は消え_件数が出る() {
        load(YAML);
        target.execute("ALTER TABLE \"sales\".\"c_orders\" DROP COLUMN \"zip\"");

        MvcTestResult result = importSchema();

        assertThat(value(result, "$.removedCustomizations")).isEqualTo(1);
        assertThat(body(get(path + "/export", admin))).doesNotContain("zip").contains("status");
        assertThat(value(importSchema(), "$.removedCustomizations")).isEqualTo(0);
    }

    @Test
    void ひな形は_全部の列を並べ_そのまま取り込める() {
        MvcTestResult template = post(
                path + "/template",
                admin,
                Map.of(
                        "tables",
                        List.of(
                                Map.of("schema", "sales", "table", "c_orders"),
                                Map.of("schema", "sales", "table", "typed"))));

        assertThat(template).hasStatusOk();
        assertThat(body(template)).contains("column: memo", "widget: NUMBER", "order: 7");
        MvcTestResult preview = preview(body(template));
        assertThat(preview).as(body(preview)).hasStatusOk();
        assertThat(value(preview, "$.added")).isEqualTo(2);
    }
}
