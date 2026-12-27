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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.CacheRevision;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ConnectionService;
import cherry.mastermeister.connection.schema.SchemaCatalog;
import cherry.mastermeister.connection.schema.SchemaCatalogs;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.PermissionResolver.Resolved;
import cherry.mastermeister.user.UserRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 権限の設定（PRM-020・PRM-021）。 */
@Service
public class PermissionService {

    /** 権限を付ける相手 */
    public record Subject(SubjectType type, Long id) {}

    /** 変える項目 */
    public enum Field {
        PRIMARY,
        CREATE,
        DELETE
    }

    /** 実効の値と、その元。group はグループの設定のときの名前 */
    record EffectiveView(String value, String scope, Scope.Level level, String group) {}

    record ColumnView(
            String name,
            String typeName,
            boolean primaryKey,
            boolean foreignKey,
            boolean nullable,
            String remarks,
            PrimaryLevel primary,
            EffectiveView effective) {}

    record TableView(
            String name,
            boolean view,
            String remarks,
            PrimaryLevel primary,
            Boolean create,
            Boolean delete,
            EffectiveView effective,
            EffectiveView effectiveCreate,
            EffectiveView effectiveDelete,
            List<ColumnView> columns) {}

    record SchemaView(
            String name,
            PrimaryLevel primary,
            Boolean create,
            Boolean delete,
            EffectiveView effective,
            EffectiveView effectiveCreate,
            EffectiveView effectiveDelete,
            List<TableView> tables) {}

    private final PermissionRepository repository;
    private final UserGroupRepository groups;
    private final UserRepository users;
    private final ConnectionService connections;
    private final SchemaCatalogs catalogs;
    private final CacheRevision cacheRevision;
    private final AuditService audit;

    PermissionService(
            PermissionRepository repository,
            UserGroupRepository groups,
            UserRepository users,
            ConnectionService connections,
            SchemaCatalogs catalogs,
            CacheRevision cacheRevision,
            AuditService audit) {
        this.repository = repository;
        this.groups = groups;
        this.users = users;
        this.connections = connections;
        this.catalogs = catalogs;
        this.cacheRevision = cacheRevision;
        this.audit = audit;
    }

    private String nameOf(Subject subject) {
        if (subject == null || subject.type() == null || subject.id() == null) {
            throw ApiException.notFound();
        }
        return switch (subject.type()) {
            case USER ->
                users.findById(subject.id()).orElseThrow(ApiException::notFound).getEmail();
            case GROUP ->
                groups.findById(subject.id())
                        .orElseThrow(ApiException::notFound)
                        .getName();
        };
    }

    private Map<Scope, Setting> settings(Long connectionId, Subject subject) {
        Map<Scope, Setting> result = new HashMap<>();
        repository
                .findByConnectionIdAndSubjectTypeAndSubjectId(connectionId, subject.type(), subject.id())
                .forEach(permission -> result.put(permission.scope(), permission.setting()));
        return result;
    }

    /** 設定した値と実効の値を、スキーマ → テーブル → 列の木で返す。 */
    @Transactional(readOnly = true)
    List<SchemaView> tree(Long connectionId, Subject subject) {
        connections.require(connectionId);
        nameOf(subject);
        Map<Scope, Setting> own = settings(connectionId, subject);
        Map<Long, String> groupNames = new LinkedHashMap<>();
        Map<Long, Map<Scope, Setting>> groupSettings = new HashMap<>();
        if (subject.type() == SubjectType.USER) {
            for (UserGroup group : groups.findByMember(subject.id())) {
                groupNames.put(group.getId(), group.getName());
                groupSettings.put(group.getId(), settings(connectionId, new Subject(SubjectType.GROUP, group.getId())));
            }
        }
        List<SchemaView> result = new ArrayList<>();
        List<TableMeta> tables = catalogs.get(connectionId).tables();
        for (String schema : catalogs.get(connectionId).schemas()) {
            Scope schemaScope = Scope.schema(schema);
            Setting setting = own.getOrDefault(schemaScope, Setting.UNSET);
            result.add(new SchemaView(
                    schema,
                    setting.primary(),
                    setting.create(),
                    setting.delete(),
                    effective(schemaScope, own, groupSettings, groupNames),
                    auxiliary(PermissionResolver.create(schemaScope, own, groupSettings), groupNames),
                    auxiliary(PermissionResolver.delete(schemaScope, own, groupSettings), groupNames),
                    tables.stream()
                            .filter(table -> table.schema().equals(schema))
                            .map(table -> tableView(table, own, groupSettings, groupNames))
                            .toList()));
        }
        return result;
    }

    private static TableView tableView(
            TableMeta table,
            Map<Scope, Setting> own,
            Map<Long, Map<Scope, Setting>> groupSettings,
            Map<Long, String> groupNames) {
        Scope tableScope = Scope.table(table.schema(), table.name());
        Setting setting = own.getOrDefault(tableScope, Setting.UNSET);
        List<ColumnView> columns = table.columns().stream()
                .map(column -> {
                    Scope scope = new Scope(table.schema(), table.name(), column.name());
                    return new ColumnView(
                            column.name(),
                            column.typeName(),
                            column.primaryKey(),
                            table.constraints().stream()
                                    .anyMatch(c ->
                                            c.refTable() != null && c.columns().contains(column.name())),
                            column.nullable(),
                            column.remarks(),
                            own.getOrDefault(scope, Setting.UNSET).primary(),
                            effective(scope, own, groupSettings, groupNames));
                })
                .toList();
        return new TableView(
                table.name(),
                table.view(),
                table.remarks(),
                setting.primary(),
                setting.create(),
                setting.delete(),
                effective(tableScope, own, groupSettings, groupNames),
                auxiliary(PermissionResolver.create(tableScope, own, groupSettings), groupNames),
                auxiliary(PermissionResolver.delete(tableScope, own, groupSettings), groupNames),
                columns);
    }

    private static EffectiveView effective(
            Scope scope,
            Map<Scope, Setting> own,
            Map<Long, Map<Scope, Setting>> groupSettings,
            Map<Long, String> groupNames) {
        Resolved<PrimaryLevel> resolved = PermissionResolver.primary(scope, own, groupSettings);
        return view(resolved.value().name(), resolved, groupNames);
    }

    private static EffectiveView auxiliary(Resolved<Boolean> resolved, Map<Long, String> groupNames) {
        return view(resolved.value() ? "ALLOW" : "DENY", resolved, groupNames);
    }

    private static EffectiveView view(String value, Resolved<?> resolved, Map<Long, String> groupNames) {
        Scope source = resolved.scope();
        return new EffectiveView(
                value,
                source == null ? null : source.toString(),
                source == null ? null : source.level(),
                resolved.groupId() == null ? null : groupNames.get(resolved.groupId()));
    }

    /**
     * 選んだ範囲に、同じ値をまとめて付ける。全部成功するか、全部取り消すか。
     *
     * @param value 主権限なら NONE・READ・UPDATE、補助権限なら ALLOW・DENY。未設定に戻すときは null
     */
    @Transactional
    public void change(
            Long connectionId, Subject subject, List<Scope> scopes, Field field, String value, Long actorUserId) {
        connections.lock(connectionId);
        String subjectName = nameOf(subject);
        if (subject.type() == SubjectType.GROUP) {
            // 付けている間に、グループを消させない
            groups.lockById(subject.id()).orElseThrow(ApiException::notFound);
        }
        SchemaCatalog catalog = catalogs.get(connectionId);
        if (scopes.isEmpty() || field == null) {
            throw ApiException.validation("scopes", FieldError.REQUIRED);
        }
        Object parsed = parse(field, value);
        for (Scope scope : scopes) {
            if (field != Field.PRIMARY && scope.level() == Scope.Level.COLUMN) {
                throw ApiException.validation("scopes", FieldError.NOT_ALLOWED);
            }
            if (!scope.existsIn(catalog)) {
                throw ApiException.notFound();
            }
            Permission permission = repository
                    .findOne(connectionId, subject.type(), subject.id(), scope.schema(), scope.table(), scope.column())
                    .orElseGet(() -> new Permission(connectionId, subject.type(), subject.id(), scope));
            Setting before = permission.setting();
            Setting after = switch (field) {
                case PRIMARY -> new Setting((PrimaryLevel) parsed, before.create(), before.delete());
                case CREATE -> new Setting(before.primary(), (Boolean) parsed, before.delete());
                case DELETE -> new Setting(before.primary(), before.create(), (Boolean) parsed);
            };
            if (after.equals(before)) {
                continue;
            }
            permission.set(after);
            if (after.isUnset()) {
                repository.delete(permission);
            } else {
                repository.save(permission);
            }
            audit.success(AuditEntry.of(AuditType.PERMISSION_CHANGED, actorUserId)
                    .connection(connectionId)
                    .target(scope.toString())
                    .with("subjectType", subject.type())
                    .with("subject", subjectName)
                    .with("field", field)
                    .with("before", describe(field, before))
                    .with("after", describe(field, after)));
        }
        cacheRevision.advanceAfterCommit();
    }

    private static Object parse(Field field, String value) {
        if (value == null) {
            return null;
        }
        if (field == Field.PRIMARY) {
            for (PrimaryLevel level : PrimaryLevel.values()) {
                if (level.name().equals(value)) {
                    return level;
                }
            }
        } else if (value.equals("ALLOW") || value.equals("DENY")) {
            return value.equals("ALLOW");
        }
        throw ApiException.validation("value", FieldError.INVALID_VALUE);
    }

    private static String describe(Field field, Setting setting) {
        return switch (field) {
            case PRIMARY ->
                setting.primary() == null ? "UNSET" : setting.primary().name();
            case CREATE -> describe(setting.create());
            case DELETE -> describe(setting.delete());
        };
    }

    private static String describe(Boolean value) {
        return value == null ? "UNSET" : value ? "ALLOW" : "DENY";
    }

    // ---- 対象が無くなった権限（PRM-022）

    /** 取り込んだ構造に無い名前への設定 */
    record OrphanView(
            long id,
            SubjectType subjectType,
            String subject,
            String scope,
            Scope.Level level,
            PrimaryLevel primary,
            Boolean create,
            Boolean delete) {}

    @Transactional(readOnly = true)
    List<OrphanView> orphans(Long connectionId) {
        connections.require(connectionId);
        SchemaCatalog catalog = catalogs.get(connectionId);
        return repository.findByConnectionId(connectionId).stream()
                .filter(permission -> !permission.scope().existsIn(catalog))
                .map(permission -> new OrphanView(
                        permission.getId(),
                        permission.getSubjectType(),
                        nameOf(new Subject(permission.getSubjectType(), permission.getSubjectId())),
                        permission.scope().toString(),
                        permission.scope().level(),
                        permission.setting().primary(),
                        permission.setting().create(),
                        permission.setting().delete()))
                .sorted(Comparator.comparing(OrphanView::scope)
                        .thenComparing(OrphanView::subjectType)
                        .thenComparing(OrphanView::subject))
                .toList();
    }

    /** 一覧を見た後に対象が戻っていたら、その設定は消さない。 */
    @Transactional
    void deleteOrphans(Long connectionId, List<Long> ids, Long actorUserId) {
        connections.lock(connectionId);
        SchemaCatalog catalog = catalogs.get(connectionId);
        for (Permission permission : repository.findByConnectionId(connectionId)) {
            if (!ids.contains(permission.getId()) || permission.scope().existsIn(catalog)) {
                continue;
            }
            repository.delete(permission);
            for (Field field : Field.values()) {
                String before = describe(field, permission.setting());
                if (!before.equals("UNSET")) {
                    audit.success(AuditEntry.of(AuditType.PERMISSION_CHANGED, actorUserId)
                            .connection(connectionId)
                            .target(permission.scope().toString())
                            .with("subjectType", permission.getSubjectType())
                            .with(
                                    "subject",
                                    nameOf(new Subject(permission.getSubjectType(), permission.getSubjectId())))
                            .with("field", field)
                            .with("before", before)
                            .with("after", "UNSET"));
                }
            }
        }
        cacheRevision.advanceAfterCommit();
    }
}
