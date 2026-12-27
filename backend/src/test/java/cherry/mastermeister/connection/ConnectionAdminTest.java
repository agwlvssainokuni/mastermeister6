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
package cherry.mastermeister.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 接続の管理（CON-001〜003）。 */
class ConnectionAdminTest extends ApiTest {

    private String admin;

    @BeforeEach
    void setUp() {
        createUser("admin@example.com", true);
        admin = tokenOf("admin@example.com");
    }

    private static Map<String, Object> settings(Map<String, Object> changes) {
        Map<String, Object> result = new HashMap<>(Map.of(
                "name", "本番",
                "type", "POSTGRESQL",
                "host", "db.example.com",
                "port", 5432,
                "database", "app",
                "schemas", List.of(),
                "parameters", List.of("sslmode=require"),
                "username", "app",
                "password", "s3cret"));
        result.putAll(changes);
        return result;
    }

    @Test
    void つながらない対象DB_でも保存でき_パスワードは出ない() {
        MvcTestResult created = post("/api/admin/connections", admin, settings(Map.of()));

        assertThat(created).hasStatus(201);
        assertThat(body(created)).doesNotContain("s3cret", "password");
        assertThat(jdbc.queryForObject("SELECT password_cipher FROM connections", String.class))
                .startsWith("v1:1:")
                .doesNotContain("s3cret");

        Object id = read(created, "$.id");
        MvcTestResult updated =
                put("/api/admin/connections/" + id, admin, settings(Map.of("port", 15432, "password", "")));
        assertThat(updated).hasStatusOk();
        assertThat(auditEvents().getLast().getDetail()).isEqualTo("{\"changed\":[\"port\"]}");
        assertThat(put("/api/admin/connections/" + id, admin, settings(Map.of("type", "MYSQL"))))
                .hasStatus(400);
    }

    @Test
    void 入力の誤りは_すべて返す() {
        MvcTestResult result = post(
                "/api/admin/connections",
                admin,
                settings(Map.of("name", " ", "host", "db/evil", "port", 0, "database", "app?x=1", "password", "")));

        assertThat(result).hasStatus(400);
        assertThat(value(result, "$.fieldErrors[*].field"))
                .isEqualTo(List.of("name", "host", "port", "database", "password"));

        post("/api/admin/connections", admin, settings(Map.of()));
        assertThat(body(post("/api/admin/connections", admin, settings(Map.of()))))
                .contains("DUPLICATE");
    }

    @Test
    void 危険なパラメータは断る() {
        for (var item : List.of(
                Map.entry("POSTGRESQL", "socketFactory=org.example.Evil"),
                Map.entry("POSTGRESQL", "sslhostnameverifier=org.example.Evil"),
                Map.entry("MYSQL", "allowLoadLocalInfile=true"),
                Map.entry("MYSQL", "characterEncoding=GBK"),
                Map.entry("MARIADB", "allowLocalInfile=true"),
                Map.entry("H2", "INIT=RUNSCRIPT"),
                Map.entry("H2", "MODE=MSSQLServer"),
                Map.entry("H2", "NO_SUCH=1"))) {
            MvcTestResult result = post(
                    "/api/admin/connections",
                    admin,
                    settings(Map.of("type", item.getKey(), "parameters", List.of(item.getValue()))));
            assertThat(result).as(item.getKey()).hasStatus(400);
            assertThat(body(result)).contains("\"field\":\"parameters\",\"reason\":\"NOT_ALLOWED\"");
        }
    }

    @Test
    void 止まっている対象DB_の取込は_つながらないと伝える() {
        Map<String, Object> settings =
                new HashMap<>(TargetDatabase.of(DbType.H2).settings("止まっている"));
        settings.put("port", 1);
        Object id = read(post("/api/admin/connections", admin, settings), "$.id");

        MvcTestResult result = post("/api/admin/connections/" + id + "/import", admin, null);

        assertThat(result).hasStatus(503);
        assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo("5");
        assertThat(audits()).last().isEqualTo("SCHEMA_IMPORTED:FAILURE:TARGET_DB_UNAVAILABLE");
    }

    @Test
    void 暗号鍵を替えても_前の鍵があれば読める() {
        String one = "1:" + Base64.getEncoder().encodeToString("0".repeat(32).getBytes());
        String two = "2:" + Base64.getEncoder().encodeToString("1".repeat(32).getBytes());
        String stored = cipher(one).encrypt("s3cret");

        assertThat(cipher(one + "," + two).decrypt(stored)).isEqualTo("s3cret");
        assertThat(cipher(one + "," + two).encrypt("x")).startsWith("v1:2:");
        assertThatThrownBy(() -> cipher(two).decrypt(stored))
                .isInstanceOf(ApiException.class)
                .hasMessage("CREDENTIAL_UNREADABLE");
    }

    @Test
    void 取り込んでいる途中の接続と_無効な接続は_取り込めない() throws Exception {
        // つないでも何も答えない、対象DB の代わり
        try (ServerSocket silent = new ServerSocket(0);
                ExecutorService executor = Executors.newSingleThreadExecutor()) {
            String path = "/api/admin/connections/"
                    + value(
                            post(
                                    "/api/admin/connections",
                                    admin,
                                    settings(Map.of("host", "localhost", "port", silent.getLocalPort()))),
                            "$.id");
            Future<Integer> first = executor.submit(
                    () -> post(path + "/import", admin, null).getResponse().getStatus());
            Socket accepted = silent.accept();

            MvcTestResult second = post(path + "/import", admin, null);
            assertThat(second).hasStatus(409);
            assertThat(value(second, "$.reason")).isEqualTo("IMPORT_RUNNING");

            accepted.close();
            assertThat(first.get()).isEqualTo(503);
            assertThat(post(path + "/deactivate", admin, null)).hasStatus2xxSuccessful();
            assertThat(value(post(path + "/import", admin, null), "$.reason")).isEqualTo("INACTIVE");
        }
    }

    /** 名前の書き間違いや、ドライバーの版を上げたときの改名に気づくため */
    @Test
    void 許すパラメータは_どれもドライバーにある() throws Exception {
        for (DbType type : List.of(DbType.POSTGRESQL, DbType.MYSQL, DbType.MARIADB)) {
            String url = type.dialect().jdbcUrl("localhost", 1, "x");
            Set<String> known = Arrays.stream(DriverManager.getDriver(url).getPropertyInfo(url, new Properties()))
                    .map(property -> property.name.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            assertThat(known).as(type.name()).containsAll(type.dialect().allowedParameters());
        }
    }

    @Test
    void 断った操作も_監査に残る() {
        String id = value(post("/api/admin/connections", admin, settings(Map.of())), "$.id")
                .toString();
        assertThat(post("/api/admin/connections", admin, settings(Map.of()))).hasStatus(400);
        assertThat(post("/api/admin/connections/" + id + "/activate", admin, null))
                .hasStatus(409);

        assertThat(audits())
                .contains("CONNECTION_CREATED:FAILURE:VALIDATION_FAILED", "CONNECTION_ACTIVATED:FAILURE:NO_CHANGE");
    }

    static CredentialCipher cipher(String keys) {
        return new CredentialCipher(new AppProperties(
                "http://localhost",
                null,
                null,
                null,
                new AppProperties.Credential(keys, null),
                new AppProperties.Target(Duration.ofSeconds(1), 1),
                new AppProperties.Records(1),
                new AppProperties.Csv(1, org.springframework.util.unit.DataSize.ofMegabytes(1)),
                new AppProperties.Query(50, Set.of()),
                new AppProperties.Audit(1)));
    }
}
