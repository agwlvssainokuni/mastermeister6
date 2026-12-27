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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 対象DB への接続の設定（CON-001）。消すことはできず、使わなくなったら無効にする。 */
@Entity
@Table(name = "connections")
public class TargetConnection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private DbType dbType;

    @Column(nullable = false)
    private String host;

    @Column(nullable = false)
    private int port;

    @Column(nullable = false)
    private String databaseName;

    /** 取り込むスキーマ（改行区切り）。空ならすべて */
    @Column(length = 2000)
    private String schemaNames;

    /** 追加のパラメータ（{@code 名前=値} の改行区切り） */
    @Column(length = 2000)
    private String parameters;

    @Column(nullable = false)
    private String username;

    @Column(nullable = false, length = 2000)
    private String passwordCipher;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant importedAt;

    protected TargetConnection() {}

    TargetConnection(DbType dbType, Instant now) {
        this.dbType = dbType;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void update(ConnectionSettings settings, String passwordCipher, Instant now) {
        this.name = settings.name();
        this.host = settings.host();
        this.port = settings.port();
        this.databaseName = settings.database();
        this.schemaNames = settings.schemas().isEmpty() ? null : String.join("\n", settings.schemas());
        this.parameters = settings.parameters().isEmpty() ? null : String.join("\n", settings.parameters());
        this.username = settings.username();
        this.passwordCipher = passwordCipher;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public DbType getDbType() {
        return dbType;
    }

    String getPasswordCipher() {
        return passwordCipher;
    }

    void setPasswordCipher(String passwordCipher) {
        this.passwordCipher = passwordCipher;
    }

    public boolean isActive() {
        return active;
    }

    void setActive(boolean active, Instant now) {
        this.active = active;
        this.updatedAt = now;
    }

    public Instant getImportedAt() {
        return importedAt;
    }

    void setImportedAt(Instant importedAt) {
        this.importedAt = importedAt;
    }

    /** パスワードを除いた設定 */
    ConnectionSettings settings() {
        return new ConnectionSettings(
                name,
                dbType,
                host,
                port,
                databaseName,
                schemaNames == null ? java.util.List.of() : java.util.List.of(schemaNames.split("\n")),
                parameters == null ? java.util.List.of() : java.util.List.of(parameters.split("\n")),
                username,
                null);
    }
}
