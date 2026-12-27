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
package cherry.mastermeister.auth;

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.user.Emails;
import cherry.mastermeister.user.PasswordPolicy;
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** ログインとロックの判定（AUT-001・AUT-002）。 */
@Service
class LoginService {

    private enum Outcome {
        SUCCESS,
        PASSWORD_MISMATCH,
        LOCKED_NOW,
        ACCOUNT_LOCKED,
        SUSPENDED
    }

    private final UserRepository users;
    private final LoginAttemptRepository attempts;
    private final PasswordPolicy passwords;
    private final TokenService tokens;
    private final AuditService audit;
    private final TransactionTemplate transaction;
    private final AppProperties.Auth properties;
    private final Clock clock;

    LoginService(
            UserRepository users,
            LoginAttemptRepository attempts,
            PasswordPolicy passwords,
            TokenService tokens,
            AuditService audit,
            PlatformTransactionManager transactionManager,
            AppProperties properties,
            Clock clock) {
        this.users = users;
        this.attempts = attempts;
        this.passwords = passwords;
        this.tokens = tokens;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties.auth();
        this.clock = clock;
    }

    /** @return ログインできなければ空。理由は監査にだけ残す */
    Optional<TokenService.Issued> login(String email, String password) {
        String normalized = Emails.normalize(email);
        Optional<User> found = users.findByEmail(normalized);
        // 照合は時間がかかるため、内部DB のトランザクションの外で行う
        boolean matched =
                passwords.matches(password, found.map(User::getPasswordHash).orElse(null));
        if (found.isEmpty()) {
            audit.failure(AuditEntry.of(AuditType.LOGIN, null).with("email", Emails.mask(normalized)), "UNKNOWN_USER");
            return Optional.empty();
        }
        Long userId = found.get().getId();

        // 判定の結果は例外でなく値で返し、失敗の回数とロックを必ず確定させる
        Outcome outcome = transaction.execute(status -> judge(userId, matched));
        AuditEntry entry = AuditEntry.of(AuditType.LOGIN, userId);
        if (outcome != Outcome.SUCCESS) {
            audit.failure(entry, outcome == Outcome.LOCKED_NOW ? Outcome.PASSWORD_MISMATCH.name() : outcome.name());
            if (outcome == Outcome.LOCKED_NOW) {
                audit.success(AuditEntry.of(AuditType.ACCOUNT_LOCKED, userId));
            }
            return Optional.empty();
        }
        TokenService.Issued issued = transaction.execute(status -> {
            User user = users.findById(userId).orElseThrow();
            user.setLastLoginAt(clock.instant());
            return tokens.issue(user);
        });
        audit.success(entry);
        return Optional.of(issued);
    }

    private Outcome judge(Long userId, boolean matched) {
        Instant now = clock.instant();
        LoginAttempt attempt = attempts.lockByUserId(userId).orElseGet(() -> attempts.save(new LoginAttempt(userId)));
        if (users.findById(userId).orElseThrow().isSuspended()) {
            return Outcome.SUSPENDED;
        }
        if (attempt.isLocked(now)) {
            return Outcome.ACCOUNT_LOCKED;
        }
        attempt.unlockIfExpired(now);
        if (matched) {
            attempt.reset();
            return Outcome.SUCCESS;
        }
        return attempt.fail(now, properties.lockThreshold(), properties.lockDuration())
                ? Outcome.LOCKED_NOW
                : Outcome.PASSWORD_MISMATCH;
    }
}
