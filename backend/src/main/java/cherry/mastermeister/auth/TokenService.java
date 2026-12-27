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
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** アクセストークンとリフレッシュトークンの発行・更新・失効（AUT-010〜015）。 */
@Service
public class TokenService {

    /** 使用済みのトークンが届いても、盗まれたとみなさない時間。複数のタブの同時の更新を許す（AUT-012）。 */
    private static final Duration REUSE_GRACE = Duration.ofSeconds(10);

    /** 発行した組。refreshToken は Cookie だけで渡す。 */
    public record Issued(User user, String accessToken, Instant accessTokenExpiresAt, String refreshToken) {}

    /** 更新の結果。失効を取り消されないように、例外でなく値で返す。 */
    sealed interface Refreshed {
        record Success(Issued issued) implements Refreshed {}

        record Conflict() implements Refreshed {}

        record Failed() implements Refreshed {}
    }

    private final RefreshTokenRepository repository;
    private final UserRepository users;
    private final AuditService audit;
    private final JwtEncoder jwtEncoder;
    private final AppProperties.Auth properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    TokenService(
            RefreshTokenRepository repository,
            UserRepository users,
            AuditService audit,
            AppProperties properties,
            Clock clock) {
        this.repository = repository;
        this.users = users;
        this.audit = audit;
        this.properties = properties.auth();
        this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(this.properties.jwtKey()));
        this.clock = clock;
    }

    /** ログインで新しい系列を始める。 */
    @Transactional
    public Issued issue(User user) {
        return issue(user, UUID.randomUUID().toString());
    }

    private Issued issue(User user, String familyId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repository.save(new RefreshToken(
                user.getId(), familyId, hash(refreshToken), now, now.plus(properties.refreshTokenTtl())));

        Instant accessExpiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(Long.toString(user.getId()))
                .issuedAt(now)
                .expiresAt(accessExpiresAt)
                .build();
        String accessToken = jwtEncoder
                .encode(JwtEncoderParameters.from(
                        JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new Issued(user, accessToken, accessExpiresAt, refreshToken);
    }

    @Transactional
    Refreshed refresh(String refreshToken) {
        Instant now = clock.instant();
        Optional<RefreshToken> found = find(refreshToken);
        if (found.isEmpty()) {
            return new Refreshed.Failed();
        }
        RefreshToken token = found.get();
        if (token.getRevokedAt() != null || !now.isBefore(token.getExpiresAt())) {
            return new Refreshed.Failed();
        }
        if (token.getUsedAt() != null) {
            if (!now.isAfter(token.getUsedAt().plus(REUSE_GRACE))) {
                return new Refreshed.Conflict();
            }
            Long userId = token.getUserId();
            repository.revokeFamily(token.getFamilyId(), now);
            audit.success(AuditEntry.of(AuditType.TOKEN_REUSED, userId));
            return new Refreshed.Failed();
        }
        Optional<User> user = users.findById(token.getUserId()).filter(u -> !u.isSuspended());
        if (user.isEmpty()) {
            return new Refreshed.Failed();
        }
        token.use(now);
        return new Refreshed.Success(issue(user.get(), token.getFamilyId()));
    }

    /** ログアウト。その系列を失効させ、利用者の ID を返す。 */
    @Transactional
    Optional<Long> revoke(String refreshToken) {
        return find(refreshToken).map(token -> {
            Long userId = token.getUserId();
            repository.revokeFamily(token.getFamilyId(), clock.instant());
            return userId;
        });
    }

    /** その利用者のすべての端末のログインを切る（AUT-015）。 */
    @Transactional
    public void revokeAll(Long userId) {
        repository.revokeAll(userId, clock.instant());
    }

    private Optional<RefreshToken> find(String refreshToken) {
        return refreshToken == null || refreshToken.isBlank()
                ? Optional.empty()
                : repository.lockByTokenHash(hash(refreshToken));
    }

    static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
