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
package cherry.mastermeister.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cherry.mastermeister.support.ApiTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 監査を残す時点（COM-030）。 */
class AuditServiceTest extends ApiTest {

    @Autowired
    AuditService audit;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void 成功は_確定した後に残す() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            audit.success(
                    AuditEntry.of(AuditType.GROUP_CREATED, 1L).target("営業").with("name", "営業"));
            assertThat(audits()).isEmpty();
        });

        assertThat(audits()).containsExactly("GROUP_CREATED:SUCCESS");
        assertThat(auditEvents.findAll().getFirst().getDetail()).isEqualTo("{\"name\":\"営業\"}");
    }

    @Test
    void 取り消された処理の_成功は残らず_失敗は残る() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
                    audit.success(AuditEntry.of(AuditType.GROUP_CREATED, 1L));
                    audit.failure(AuditEntry.of(AuditType.PERMISSIONS_IMPORTED, 1L), "VALIDATION_FAILED");
                    throw new IllegalStateException("取り消す");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(audits()).containsExactly("PERMISSIONS_IMPORTED:FAILURE:VALIDATION_FAILED");
    }

    @Test
    void 監査を書けなくても_業務は続く() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            audit.success(AuditEntry.of(AuditType.GROUP_CREATED, 1L).target("x".repeat(1001)));
            createUser("taro@example.com", false);
        });

        assertThat(audits()).isEmpty();
        assertThat(users.findByEmail("taro@example.com")).isPresent();
    }
}
