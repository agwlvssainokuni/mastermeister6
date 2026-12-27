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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.CacheRevision;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.dialect.ConnectFailure;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 接続の管理（CON-001〜003）。 */
@Service
public class ConnectionService {

    /** @param failure つながらない理由。つながれば null */
    public record TestResult(ConnectFailure failure, String product) {}

    private final TargetConnectionRepository repository;
    private final TargetDatabases databases;
    private final CredentialCipher cipher;
    private final CacheRevision cacheRevision;
    private final AuditService audit;
    private final Clock clock;

    ConnectionService(
            TargetConnectionRepository repository,
            TargetDatabases databases,
            CredentialCipher cipher,
            CacheRevision cacheRevision,
            AuditService audit,
            Clock clock) {
        this.repository = repository;
        this.databases = databases;
        this.cipher = cipher;
        this.cacheRevision = cacheRevision;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<TargetConnection> list() {
        return repository.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public TargetConnection require(Long id) {
        return repository.findById(id).orElseThrow(ApiException::notFound);
    }

    /** 接続に付いた設定（権限など）を変える間、同じ接続の設定をほかの人に変えさせない。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TargetConnection lock(Long id) {
        return repository.lockById(id).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public TargetConnection create(ConnectionSettings settings, Long actorUserId) {
        AuditEntry entry =
                AuditEntry.of(AuditType.CONNECTION_CREATED, actorUserId).target(settings.name());
        audit.recordFailure(entry, () -> {
            settings.validate(true);
            checkName(settings.name(), null);
        });
        TargetConnection connection = new TargetConnection(settings.type(), clock.instant());
        connection.update(settings, cipher.encrypt(settings.password()), clock.instant());
        repository.save(connection);
        audit.success(entry.connection(connection.getId()));
        return connection;
    }

    @Transactional
    public TargetConnection update(Long id, ConnectionSettings settings, Long actorUserId) {
        TargetConnection connection = require(id);
        AuditEntry entry = AuditEntry.of(AuditType.CONNECTION_UPDATED, actorUserId)
                .connection(id)
                .target(connection.getName());
        audit.recordFailure(entry, () -> {
            settings.validate(false);
            if (settings.type() != connection.getDbType()) {
                throw ApiException.validation("type", FieldError.NOT_ALLOWED);
            }
            checkName(settings.name(), id);
        });
        boolean passwordChanged =
                settings.password() != null && !settings.password().isEmpty();
        List<String> changed = changedFields(connection.settings(), settings, passwordChanged);
        connection.update(
                settings,
                passwordChanged ? cipher.encrypt(settings.password()) : connection.getPasswordCipher(),
                clock.instant());
        databases.closeAfterCommit(id);
        audit.success(entry.target(settings.name()).with("changed", changed));
        return connection;
    }

    private void checkName(String name, Long id) {
        repository.findByName(name).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw ApiException.validation("name", FieldError.DUPLICATE);
        });
    }

    private static List<String> changedFields(ConnectionSettings a, ConnectionSettings b, boolean password) {
        List<String> result = new ArrayList<>();
        Object[][] pairs = {
            {"name", a.name(), b.name()},
            {"host", a.host(), b.host()},
            {"port", a.port(), b.port()},
            {"database", a.database(), b.database()},
            {"schemas", a.schemas(), b.schemas()},
            {"parameters", a.parameters(), b.parameters()},
            {"username", a.username(), b.username()},
        };
        for (Object[] pair : pairs) {
            if (!Objects.equals(pair[1], pair[2])) {
                result.add((String) pair[0]);
            }
        }
        if (password) {
            result.add("password");
        }
        return result;
    }

    @Transactional
    public void setActive(Long id, boolean active, Long actorUserId) {
        TargetConnection connection = require(id);
        AuditEntry entry = AuditEntry.of(
                        active ? AuditType.CONNECTION_ACTIVATED : AuditType.CONNECTION_DEACTIVATED, actorUserId)
                .connection(id)
                .target(connection.getName());
        audit.recordFailure(entry, () -> {
            if (connection.isActive() == active) {
                throw ApiException.conflict("NO_CHANGE");
            }
        });
        connection.setActive(active, clock.instant());
        cacheRevision.advanceAfterCommit();
        databases.closeAfterCommit(id);
        audit.success(entry);
    }

    /** 接続を試す（CON-002）。保存する前の値でも試せる。{@code id} があり、パスワードが空なら、保存済みのものを使う。 */
    public TestResult test(Long id, ConnectionSettings settings, Long actorUserId) {
        ConnectionSettings target = settings;
        if (id != null && (settings.password() == null || settings.password().isEmpty())) {
            target = settings.withPassword(cipher.decrypt(require(id).getPasswordCipher()));
        }
        target.validate(true);
        AuditEntry entry = AuditEntry.of(AuditType.CONNECTION_TESTED, actorUserId)
                .connection(id)
                .target(target.name());
        try (Connection connection = databases.connectOnce(target)) {
            DatabaseMetaData metaData = connection.getMetaData();
            TestResult result = new TestResult(
                    null, metaData.getDatabaseProductName() + " " + metaData.getDatabaseProductVersion());
            audit.success(entry);
            return result;
        } catch (SQLException e) {
            ConnectFailure failure = target.type().dialect().classifyConnectFailure(e);
            audit.failure(entry, failure.name());
            return new TestResult(failure, null);
        }
    }

    /** @param unreadable 前の鍵が無いため読めず、そのままにした接続の名前。パスワードの入れ直しが要る */
    record Reencrypted(int count, List<String> unreadable) {}

    /** すべての接続のパスワードを、使用中の鍵で暗号化し直す（CON-003）。読めないものがあっても、ほかは進める。 */
    @Transactional
    Reencrypted reencrypt(Long actorUserId) {
        AuditEntry entry = AuditEntry.of(AuditType.CREDENTIALS_REENCRYPTED, actorUserId);
        int count = 0;
        List<String> unreadable = new ArrayList<>();
        for (TargetConnection connection : repository.findAllByOrderByNameAsc()) {
            if (cipher.usesActiveKey(connection.getPasswordCipher())) {
                continue;
            }
            try {
                connection.setPasswordCipher(cipher.encrypt(cipher.decrypt(connection.getPasswordCipher())));
                count++;
            } catch (ApiException e) {
                unreadable.add(connection.getName());
                audit.failure(
                        entry.connection(connection.getId()).target(connection.getName()),
                        e.code().name());
            }
        }
        if (count > 0) {
            audit.success(entry.with("count", count));
        }
        return new Reencrypted(count, unreadable);
    }

    int activeKeyId() {
        return cipher.activeKeyId();
    }

    int keyIdOf(TargetConnection connection) {
        return cipher.keyIdOf(connection.getPasswordCipher());
    }

    public List<String> schemasToImport(TargetConnection connection) {
        return connection.settings().schemas();
    }

    @Transactional
    public void imported(Long id) {
        require(id).setImportedAt(clock.instant());
        cacheRevision.advanceAfterCommit();
    }
}
