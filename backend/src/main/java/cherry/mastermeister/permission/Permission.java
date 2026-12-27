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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 権限の設定の1行（PRM-010）。 */
@Entity
@Table(name = "permissions")
class Permission {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long connectionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private SubjectType subjectType;

    @Column(nullable = false, updatable = false)
    private Long subjectId;

    @Column(nullable = false, updatable = false)
    private String schemaName;

    @Column(nullable = false, updatable = false)
    private String tableName;

    @Column(nullable = false, updatable = false)
    private String columnName;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private PrimaryLevel primaryLevel;

    private Boolean canCreate;

    private Boolean canDelete;

    protected Permission() {}

    Permission(Long connectionId, SubjectType subjectType, Long subjectId, Scope scope) {
        this.connectionId = connectionId;
        this.subjectType = subjectType;
        this.subjectId = subjectId;
        this.schemaName = scope.schema();
        this.tableName = scope.table();
        this.columnName = scope.column();
    }

    Long getId() {
        return id;
    }

    SubjectType getSubjectType() {
        return subjectType;
    }

    Long getSubjectId() {
        return subjectId;
    }

    Scope scope() {
        return new Scope(schemaName, tableName, columnName);
    }

    Setting setting() {
        return new Setting(primaryLevel, canCreate, canDelete);
    }

    void set(Setting setting) {
        this.primaryLevel = setting.primary();
        this.canCreate = setting.create();
        this.canDelete = setting.delete();
    }
}
