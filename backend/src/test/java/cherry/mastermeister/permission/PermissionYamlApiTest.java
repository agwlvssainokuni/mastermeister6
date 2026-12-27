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
package cherry.mastermeister.permission;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 権限の YAML（PRM-030・PRM-031）と、対象が無くなった権限（PRM-022）。 */
class PermissionYamlApiTest extends ApiTest {

    private static final String YAML = """
            version: 1
            users:
              - email: taro@example.com
                permissions:
                  - {schema: sales, primary: READ}
                  - {schema: sales, table: customers, column: phone, primary: NONE}
                  - {schema: sales, table: orders, primary: UPDATE, create: true, delete: false}
            groups:
              - name: "no"
                permissions:
                  - {schema: sales, table: 商品マスタ, primary: READ}
            """;

    @Autowired
    UserGroupRepository groups;

    private String admin;
    private String taro;
    private String path;

    @BeforeEach
    void setUp() {
        createUser("admin@example.com", true);
        createUser("taro@example.com", false);
        groups.save(new UserGroup("no"));
        admin = tokenOf("admin@example.com");
        taro = tokenOf("taro@example.com");
        Object connection = value(
                post(
                        "/api/admin/connections",
                        admin,
                        TargetDatabase.of(DbType.H2).settings("販売管理")),
                "$.id");
        post("/api/admin/connections/" + connection + "/import", admin, null);
        path = "/api/admin/connections/" + connection + "/permissions";
    }

    private MvcTestResult preview(String yaml) {
        return upload(path + "/import/preview", admin, yaml);
    }

    private MvcTestResult replace(String yaml, Object revision) {
        return upload(path + "/import?revision=" + revision, admin, yaml);
    }

    private void load(String yaml) {
        assertThat(replace(yaml, value(preview(yaml), "$.revision"))).hasStatusOk();
    }

    private Integer count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class);
    }

    @Test
    void 調べるだけでは変わらず_実行すると置き換わり_出力は同じ内容になる() {
        MvcTestResult preview = preview(YAML);
        assertThat(preview).hasStatusOk();
        assertThat(value(preview, "$.added")).isEqualTo(4);
        assertThat(value(preview, "$.warningCount")).isEqualTo(0);
        assertThat(count()).isZero();
        assertThat(body(get("/api/connections", taro))).isEqualTo("[]");

        assertThat(replace(YAML, value(preview, "$.revision"))).hasStatusOk();

        assertThat(count()).isEqualTo(4);
        assertThat(value(get("/api/connections", taro), "$[*].name")).isEqualTo(List.of("販売管理"));
        MvcTestResult exported = get(path + "/export", admin);
        assertThat(exported.getResponse().getContentType()).startsWith("application/yaml");
        assertThat(body(exported)).isEqualTo(YAML.replace("\"no\"", "'no'"));
        assertThat(audits()).contains("PERMISSIONS_IMPORTED:SUCCESS", "PERMISSIONS_EXPORTED:SUCCESS");

        MvcTestResult again = preview(body(exported));
        assertThat(List.of(value(again, "$.added"), value(again, "$.changed"), value(again, "$.removed")))
                .containsOnly(0);
        assertThat(value(again, "$.unchanged")).isEqualTo(4);
    }

    @Test
    void 増える_変わる_消えるが分かり_監査に前と後が残る() {
        load(YAML);
        String next = YAML.replace(
                        "table: customers, column: phone, primary: NONE", "table: customers, primary: UPDATE")
                .replace("primary: UPDATE, create: true, delete: false", "primary: UPDATE, create: true, delete: true");

        MvcTestResult preview = preview(next);

        assertThat(value(preview, "$.changes[*].kind")).isEqualTo(List.of("ADDED", "REMOVED", "CHANGED"));
        assertThat(value(preview, "$.changes[2].before.delete")).isEqualTo(false);
        assertThat(value(preview, "$.changes[2].after.delete")).isEqualTo(true);
        replace(next, value(preview, "$.revision"));
        assertThat(auditEvents().getLast().getDetail())
                .contains("\"added\":1", "\"changed\":1", "\"removed\":1", "\"scope\":\"sales.orders\"");
    }

    @Test
    void 誤りはすべての場所と理由を返し_何も変えない() {
        load(YAML);
        MvcTestResult result = preview("""
                version: 2
                users:
                  - email: nobody@example.com
                    permissions:
                      - {schema: sales, primary: WRITE}
                  - email: Taro@Example.com
                    permissions:
                      - {schema: sales, table: orders, column: id, primary: READ, create: true}
                      - {schema: sales, primary: READ}
                      - {schema: sales, primary: NONE}
                      - {schema: sales, table: orders}
                      - {table: orders, primary: READ}
                      - {schema: sales, column: id, primary: READ}
                groups:
                  - {name: 無い, permissions: []}
                extra: 1
                """);

        assertThat(result).hasStatus(400);
        assertThat(this.<List<Map<String, Object>>>read(result, "$.errors").stream()
                        .map(error -> error.get("location") + " " + error.get("line") + " " + error.get("reason")))
                .containsExactlyInAnyOrder(
                        "version 1 UNSUPPORTED_VERSION",
                        "users[0].email 3 NOT_FOUND",
                        "users[0].permissions[0].primary 5 INVALID_VALUE",
                        "users[1].permissions[0].create 8 NOT_ALLOWED",
                        "users[1].permissions[2] 10 DUPLICATE",
                        "users[1].permissions[3].primary 11 REQUIRED",
                        "users[1].permissions[4].schema 12 REQUIRED",
                        "users[1].permissions[5].table 13 REQUIRED",
                        "groups[0].name 15 NOT_FOUND",
                        "extra 16 UNKNOWN_FIELD");
        assertThat(replace("version: 1\nusers: 1", "x")).hasStatus(400);
        assertThat(count()).isEqualTo(4);
        assertThat(audits()).contains("PERMISSIONS_IMPORTED:FAILURE:VALIDATION_FAILED");
    }

    @Test
    void 調べた後に権限か内容が変わっていたら_止める() {
        load(YAML);
        Object revision = value(preview("version: 1"), "$.revision");

        // 調べたものと違うファイル
        assertThat(replace("version: 1\nusers: []", revision)).hasStatus(409);
        // ほかの管理者が変えた
        jdbc.update("UPDATE permissions SET primary_level = 'NONE' WHERE table_name = '' AND primary_level = 'READ'");
        MvcTestResult result = replace("version: 1", revision);

        assertThat(result).hasStatus(409);
        assertThat(value(result, "$.code")).isEqualTo("REVISION_CHANGED");
        assertThat(count()).isEqualTo(4);
        assertThat(audits()).contains("PERMISSIONS_IMPORTED:FAILURE:REVISION_CHANGED");

        load("version: 1");
        assertThat(count()).isZero();
        assertThat(body(get("/api/connections", taro))).isEqualTo("[]");
    }

    @Test
    void 途中で失敗したら_元の権限のまま() {
        load(YAML);
        String next = """
                version: 1
                users:
                  - email: taro@example.com
                    permissions:
                      - {schema: sales, primary: UPDATE}
                      - {schema: sales, table: orders, primary: NONE}
                """;
        Object revision = value(preview(next), "$.revision");
        // 内部DB が、2つ目の権限だけを断るようにする
        jdbc.execute(
                "ALTER TABLE permissions ADD CONSTRAINT ck_test CHECK (table_name <> 'orders' OR primary_level <> 'NONE')");
        try {
            assertThat(replace(next, revision)).hasStatus(500);
        } finally {
            jdbc.execute("ALTER TABLE permissions DROP CONSTRAINT ck_test");
        }

        assertThat(count()).isEqualTo(4);
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT primary_level FROM permissions WHERE table_name = ''", String.class))
                .containsExactly("READ");
        assertThat(audits().stream().filter("PERMISSIONS_IMPORTED:SUCCESS"::equals))
                .hasSize(1);
    }

    @Test
    void 無い名前は警告にし_対象なしとして見え_消せる() {
        String yaml = """
                version: 1
                users:
                  - email: taro@example.com
                    permissions:
                      - {schema: sales, primary: READ}
                      - {schema: sales, table: old_orders, primary: UPDATE, create: true}
                      - {schema: sales, table: customers, column: fax, primary: NONE}
                """;
        MvcTestResult preview = preview(yaml);
        assertThat(value(preview, "$.warnings[*].scope")).isEqualTo(List.of("sales.old_orders", "sales.customers.fax"));
        assertThat(value(preview, "$.warnings[0].line")).isEqualTo(6);
        load(yaml);

        MvcTestResult orphans = get(path + "/orphans", admin);
        assertThat(value(orphans, "$[*].scope")).isEqualTo(List.of("sales.customers.fax", "sales.old_orders"));
        assertThat(value(orphans, "$[1].subject")).isEqualTo("taro@example.com");

        List<Object> ids = jdbc.queryForList("SELECT id FROM permissions", Object.class);
        assertThat(post(path + "/orphans/delete", admin, Map.of("ids", ids))).hasStatus(204);
        // 対象のある設定は、番号を渡しても消えない
        assertThat(count()).isEqualTo(1);
        assertThat(body(get(path + "/orphans", admin))).isEqualTo("[]");
        assertThat(audits().stream().filter("PERMISSION_CHANGED:SUCCESS"::equals))
                .hasSize(3);
    }
}
