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
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** グループの管理（PRM-001）と、所属を変えた効果（PRM-013）。 */
class GroupAdminTest extends ApiTest {

    private static final String GROUPS = "/api/admin/groups";

    private String admin;
    private String hanako;
    private long hanakoId;

    @BeforeEach
    void setUp() {
        createUser("admin@example.com", true);
        hanakoId = createUser("hanako@example.com", false).getId();
        admin = tokenOf("admin@example.com");
        hanako = tokenOf("hanako@example.com");
    }

    private Object createGroup(String name) {
        assertThat(post(GROUPS, admin, Map.of("name", name))).hasStatus(201);
        return this.<List<Object>>read(get(GROUPS, admin), "$[?(@.name == '" + name.strip() + "')].id")
                .getFirst();
    }

    @Test
    void 作る_名前を変える_重複は断る() {
        Object id = createGroup(" 営業 ");
        createGroup("経理");

        MvcTestResult duplicated = post(GROUPS, admin, Map.of("name", "営業"));
        assertThat(duplicated).hasStatus(400);
        assertThat(value(duplicated, "$.fieldErrors[0].reason")).isEqualTo("DUPLICATE");
        assertThat(put(GROUPS + "/" + id, admin, Map.of("name", "経理"))).hasStatus(400);
        assertThat(post(GROUPS, admin, Map.of("name", " "))).hasStatus(400);
        assertThat(post(GROUPS, admin, Map.of("name", "あ".repeat(101)))).hasStatus(400);

        assertThat(put(GROUPS + "/" + id, admin, Map.of("name", "営業部"))).hasStatus(204);
        assertThat(value(get(GROUPS, admin), "$[*].name")).isEqualTo(List.of("営業部", "経理"));
        assertThat(auditEvents().getLast().getDetail()).isEqualTo("{\"before\":\"営業\",\"after\":\"営業部\"}");
        assertThat(get(GROUPS, hanako)).hasStatus(403);
    }

    @Test
    void 入れると見え_外すとすぐに見えなくなり_消すと権限も消える() {
        Object connection = value(
                post(
                        "/api/admin/connections",
                        admin,
                        TargetDatabase.of(DbType.H2).settings("販売管理")),
                "$.id");
        post("/api/admin/connections/" + connection + "/import", admin, null);
        Object id = createGroup("営業");
        assertThat(put(
                        "/api/admin/connections/" + connection + "/permissions",
                        admin,
                        Map.of(
                                "subject",
                                Map.of("type", "GROUP", "id", id),
                                "scopes",
                                List.of(Map.of("schema", "sales")),
                                "field",
                                "PRIMARY",
                                "value",
                                "READ")))
                .hasStatus(204);
        String members = GROUPS + "/" + id + "/members";
        assertThat(body(get("/api/connections", hanako))).isEqualTo("[]");

        assertThat(post(members, admin, Map.of("userIds", List.of(hanakoId, hanakoId))))
                .hasStatus(204);
        assertThat(value(get("/api/connections", hanako), "$[*].name")).isEqualTo(List.of("販売管理"));
        assertThat(value(get(members, admin), "$[*].email")).isEqualTo(List.of("hanako@example.com"));
        assertThat(value(get(GROUPS, admin), "$[0].members")).isEqualTo(1);
        assertThat(value(get(GROUPS, admin), "$[0].permissions")).isEqualTo(1);

        assertThat(delete(members + "/" + hanakoId, admin)).hasStatus(204);
        assertThat(body(get("/api/connections", hanako))).isEqualTo("[]");
        assertThat(delete(members + "/" + hanakoId, admin)).hasStatus(404);

        post(members, admin, Map.of("userIds", List.of(hanakoId)));
        assertThat(delete(GROUPS + "/" + id, admin)).hasStatus(204);
        assertThat(body(get("/api/connections", hanako))).isEqualTo("[]");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM permissions", Integer.class))
                .isZero();
        assertThat(audits())
                .contains("GROUP_MEMBER_ADDED:SUCCESS", "GROUP_MEMBER_REMOVED:SUCCESS", "GROUP_DELETED:SUCCESS");
        assertThat(delete(GROUPS + "/" + id, admin)).hasStatus(404);
    }

    @Test
    void 知らない利用者は_入れられない() {
        String members = GROUPS + "/" + createGroup("営業") + "/members";
        assertThat(post(members, admin, Map.of("userIds", List.of(hanakoId, 999_999))))
                .hasStatus(400);
        assertThat(post(members, admin, Map.of("userIds", List.of()))).hasStatus(400);
        assertThat(body(get(members, admin))).isEqualTo("[]");
    }
}
