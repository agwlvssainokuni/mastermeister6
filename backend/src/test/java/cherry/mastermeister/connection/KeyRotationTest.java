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

import cherry.mastermeister.support.ApiTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 暗号鍵の入れ替え（CON-003）。鍵 1 から鍵 2 へ移している途中で、鍵 9 はもう無い */
@TestPropertySource(properties = "mm.credential.keys=1:" + KeyRotationTest.ONE + ",2:" + KeyRotationTest.TWO)
class KeyRotationTest extends ApiTest {

    static final String ONE = "MTExMTExMTExMTExMTExMTExMTExMTExMTExMTExMTE=";
    static final String TWO = "MjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjI=";

    @Autowired
    private CredentialCipher cipher;

    private String create(String admin, String name) {
        MvcTestResult created = post(
                "/api/admin/connections",
                admin,
                Map.of(
                        "name", name,
                        "type", "POSTGRESQL",
                        "host", "localhost",
                        "port", 1,
                        "database", "app",
                        "schemas", List.of(),
                        "parameters", List.of(),
                        "username", "app",
                        "password", "s3cret"));
        assertThat(created).hasStatus(201);
        return value(created, "$.id").toString();
    }

    private String stored(String id) {
        return jdbc.queryForObject(
                "SELECT password_cipher FROM connections WHERE id = ?", String.class, Long.valueOf(id));
    }

    @Test
    void 読めるものは新しい鍵に移し_読めないものは名前を知らせて残す() {
        createUser("admin@example.com", true);
        String admin = tokenOf("admin@example.com");
        String old = create(admin, "前の鍵");
        String lost = create(admin, "鍵が無い");
        assertThat(stored(old)).startsWith("v1:2:");
        jdbc.update(
                "UPDATE connections SET password_cipher = ? WHERE id = ?",
                ConnectionAdminTest.cipher("1:" + ONE).encrypt("s3cret"),
                Long.valueOf(old));
        String unreadable = ConnectionAdminTest.cipher("9:" + ONE).encrypt("s3cret");
        jdbc.update("UPDATE connections SET password_cipher = ? WHERE id = ?", unreadable, Long.valueOf(lost));

        MvcTestResult result = post("/api/admin/connections/reencrypt", admin, null);

        assertThat(result).hasStatusOk();
        assertThat(value(result, "$.count")).isEqualTo(1);
        assertThat(value(result, "$.unreadable")).isEqualTo(List.of("鍵が無い"));
        assertThat(stored(old)).startsWith("v1:2:");
        assertThat(cipher.decrypt(stored(old))).isEqualTo("s3cret");
        assertThat(stored(lost)).isEqualTo(unreadable);
        assertThat(audits())
                .contains("CREDENTIALS_REENCRYPTED:SUCCESS", "CREDENTIALS_REENCRYPTED:FAILURE:CREDENTIAL_UNREADABLE");

        // 使えないのは、読めない接続だけ。もう1つは、パスワードを読めて、つなぎに行くところまで進む
        MvcTestResult unusable = post("/api/admin/connections/" + lost + "/import", admin, null);
        assertThat(unusable).hasStatus(409);
        assertThat(body(unusable)).contains("CREDENTIAL_UNREADABLE");
        assertThat(post("/api/admin/connections/" + old + "/import", admin, null))
                .hasStatus(503);
        assertThat(get("/api/admin/connections", admin)).hasStatusOk();
    }
}
