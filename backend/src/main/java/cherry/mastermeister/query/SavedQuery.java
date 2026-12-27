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
package cherry.mastermeister.query;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;

/** 保存クエリ（QRY-030）。消さずに、廃止の印を付ける。 */
@Entity
@Table(name = "saved_queries")
class SavedQuery {

    enum Visibility {
        /** 接続を使える人なら誰でも */
        PUBLIC,
        PRIVATE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 1000)
    private String description;

    @Column(name = "sql_text", nullable = false, length = 50_000)
    private String sql;

    /** 名前と型だけ。値は持たない */
    @Convert(converter = ParametersConverter.class)
    @Column(nullable = false, length = 100_000)
    private List<QueryParameter> parameters;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Visibility visibility;

    @Column(nullable = false, updatable = false)
    private Long connectionId;

    @Column(nullable = false, updatable = false)
    private Long ownerId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant retiredAt;

    protected SavedQuery() {}

    SavedQuery(Long connectionId, Long ownerId, Instant now) {
        this.connectionId = connectionId;
        this.ownerId = ownerId;
        this.createdAt = now;
    }

    void update(
            String newName,
            String newDescription,
            String newSql,
            List<QueryParameter> newParameters,
            Visibility newVisibility,
            Instant now) {
        this.name = newName;
        this.description = newDescription;
        this.sql = newSql;
        this.parameters = newParameters;
        this.visibility = newVisibility;
        this.updatedAt = now;
    }

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }

    String getSql() {
        return sql;
    }

    List<QueryParameter> getParameters() {
        return parameters;
    }

    Visibility getVisibility() {
        return visibility;
    }

    Long getConnectionId() {
        return connectionId;
    }

    Long getOwnerId() {
        return ownerId;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }

    Instant getRetiredAt() {
        return retiredAt;
    }

    void setRetiredAt(Instant retiredAt) {
        this.retiredAt = retiredAt;
    }
}
