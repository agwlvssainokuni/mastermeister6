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
package cherry.mastermeister.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cherry.mastermeister.MasterMeisterApplication;
import cherry.mastermeister.common.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** 設定の検証（PLT-010・PLT-020）。誤りの文言に、値が出ないこと。 */
class AppPropertiesTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void 暗号鍵は_番号つきで複数を渡せる() {
        assertThat(new AppProperties.Credential("1:" + KEY + ", 2:" + KEY, null).activeKey())
                .isEqualTo(2);
        assertThat(new AppProperties.Credential("1:" + KEY + ",2:" + KEY, 1).activeKey())
                .isEqualTo(1);
    }

    @Test
    void 正しくない暗号鍵は_名前だけを出して断る() {
        String dummy = Base64.getEncoder().encodeToString("dummy".getBytes(StandardCharsets.UTF_8));
        for (String keys : new String[] {null, " ", dummy, "1:" + dummy, "1:!" + dummy, "1:" + KEY + ",1:" + KEY}) {
            assertThatThrownBy(() -> new AppProperties.Credential(keys, null))
                    .hasMessageContaining("MM_CREDENTIAL_KEYS")
                    .hasNoCause()
                    .extracting(Throwable::getMessage)
                    .asString()
                    .doesNotContain(dummy);
        }
        assertThatThrownBy(() -> new AppProperties.Credential("1:" + KEY, 3))
                .hasMessageContaining("MM_CREDENTIAL_ACTIVE_KEY");
    }

    @Test
    void 対応しない内部DB_なら起動しない() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(MasterMeisterApplication.class)
                        .run("--spring.datasource.url=jdbc:mysql://db.example.com/app"))
                .hasMessageContaining("MM_DB_URL")
                .hasMessageContaining("PostgreSQL")
                .extracting(Throwable::getMessage)
                .asString()
                .doesNotContain("db.example.com");
    }

    @Test
    void 必須の設定が無ければ起動しない() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(MasterMeisterApplication.class)
                        .run("--spring.datasource.url=jdbc:h2:mem:missing"))
                .hasRootCauseMessage("MM_JWT_SECRET を設定してください（32 バイト以上を Base64 にした値。例: openssl rand -base64 48）");
    }
}
