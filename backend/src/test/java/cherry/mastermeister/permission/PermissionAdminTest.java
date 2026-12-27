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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 権限の画面の API（PRM-020・PRM-021）。 */
class PermissionAdminTest extends ApiTest {

    @Autowired
    UserGroupRepository groups;

    @Autowired
    UserGroupMemberRepository members;

    private String admin;
    private long userId;
    private long groupId;
    private String path;

    @BeforeEach
    void setUp() {
        createUser("admin@example.com", true);
        userId = createUser("hanako@example.com", false).getId();
        groupId = groups.save(new UserGroup("営業")).getId();
        members.save(new UserGroupMember(groupId, userId));
        admin = tokenOf("admin@example.com");
        long connectionId = ((Number) read(
                        post(
                                "/api/admin/connections",
                                admin,
                                TargetDatabase.of(DbType.H2).settings("販売管理")),
                        "$.id"))
                .longValue();
        post("/api/admin/connections/" + connectionId + "/import", admin, null);
        path = "/api/admin/connections/" + connectionId + "/permissions";
    }

    private MvcTestResult change(String type, long id, String field, String value, Object... scopes) {
        Map<String, Object> body = new HashMap<>();
        body.put("subject", Map.of("type", type, "id", id));
        body.put("scopes", List.of(scopes));
        body.put("field", field);
        body.put("value", value);
        return put(path, admin, body);
    }

    private MvcTestResult tree(String type, long id) {
        return get(path + "?subjectType=" + type + "&subjectId=" + id, admin);
    }

    @Test
    void 設定した値と_実効の値と_元が分かる() {
        change("GROUP", groupId, "PRIMARY", "READ", Map.of("schema", "sales"));
        change("USER", userId, "PRIMARY", "NONE", Map.of("schema", "sales", "table", "customers", "column", "phone"));
        change("GROUP", groupId, "CREATE", "ALLOW", Map.of("schema", "sales"));

        MvcTestResult result = tree("USER", userId);

        String customers = "$[?(@.name == 'sales')].tables[?(@.name == 'customers')]";
        assertThat(value(result, customers + ".primary")).isEqualTo(java.util.Collections.singletonList(null));
        assertThat(value(result, customers + ".effective"))
                .isEqualTo(List.of(Map.of("value", "READ", "scope", "sales", "level", "SCHEMA", "group", "営業")));
        assertThat(value(result, customers + ".effectiveCreate"))
                .isEqualTo(List.of(Map.of("value", "ALLOW", "scope", "sales", "level", "SCHEMA", "group", "営業")));
        assertThat(value(result, customers + ".effectiveDelete.value")).isEqualTo(List.of("DENY"));
        assertThat(value(result, customers + ".columns[?(@.name == 'phone')].primary"))
                .isEqualTo(List.of("NONE"));
        assertThat(value(result, customers + ".columns[?(@.name == 'phone')].effective.level"))
                .isEqualTo(List.of("COLUMN"));
        // 同じ名前のテーブルでも、スキーマが違えば別
        assertThat(value(result, "$[?(@.name == 'hr')].tables[0].effective.value"))
                .isEqualTo(List.of("NONE"));
    }

    @Test
    void 変えた内容が_監査に残る() {
        change("GROUP", groupId, "PRIMARY", "READ", Map.of("schema", "sales", "table", "orders"));
        change("GROUP", groupId, "PRIMARY", "UPDATE", Map.of("schema", "sales", "table", "orders"));

        assertThat(auditEvents())
                .filteredOn(
                        event -> event.getTarget() != null && event.getTarget().equals("sales.orders"))
                .last()
                .extracting(event -> event.getDetail())
                .asString()
                .contains("\"subject\":\"営業\"", "\"before\":\"READ\"", "\"after\":\"UPDATE\"");
    }

    @Test
    void 未設定に戻すと_行ごと消える() {
        change("USER", userId, "CREATE", "ALLOW", Map.of("schema", "sales"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class))
                .isEqualTo(1);
        change("USER", userId, "CREATE", null, Map.of("schema", "sales"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class))
                .isZero();
    }

    @Test
    void まとめた変更は_一つでも誤りがあれば_全部を取り消す() {
        MvcTestResult result = change(
                "USER",
                userId,
                "PRIMARY",
                "READ",
                Map.of("schema", "sales", "table", "orders"),
                Map.of("schema", "sales", "table", "no_such"));

        assertThat(result).hasStatus(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class))
                .isZero();
        assertThat(audits()).noneMatch(audit -> audit.startsWith("PERMISSION_CHANGED"));
    }

    @Test
    void 正しくない指定は断る() {
        Map<String, String> column = Map.of("schema", "sales", "table", "orders", "column", "id");
        assertThat(change("USER", userId, "CREATE", "ALLOW", column)).hasStatus(400);
        assertThat(change("USER", userId, "PRIMARY", "WRITE", column)).hasStatus(400);
        assertThat(change("USER", userId, "PRIMARY", "READ")).hasStatus(400);
        assertThat(change("USER", 999_999, "PRIMARY", "READ", column)).hasStatus(404);
        assertThat(put(path, tokenOf("hanako@example.com"), Map.of())).hasStatus(403);
    }
}
