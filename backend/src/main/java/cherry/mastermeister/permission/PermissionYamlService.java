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
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.common.security.OpaqueTokens;
import cherry.mastermeister.common.yaml.YamlReader;
import cherry.mastermeister.common.yaml.YamlReader.Entry;
import cherry.mastermeister.common.yaml.YamlWriter;
import cherry.mastermeister.connection.ConnectionService;
import cherry.mastermeister.connection.schema.SchemaCatalog;
import cherry.mastermeister.connection.schema.SchemaCatalogs;
import cherry.mastermeister.permission.PermissionService.Subject;
import cherry.mastermeister.user.Emails;
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 権限の YAML の出力と取込（PRM-030・PRM-031）。取込は、その接続の権限をすべて置き換える。 */
@Service
class PermissionYamlService {

    enum Kind {
        ADDED,
        CHANGED,
        REMOVED
    }

    record Change(Kind kind, SubjectType subjectType, String subject, String scope, Setting before, Setting after) {}

    /** 取り込んだ構造に無い名前 */
    record Warning(String location, int line, String scope) {}

    /**
     * 調べた結果。一覧は {@link #SHOWN} 件までで、件数はすべてを数えたもの。
     *
     * @param revision 実行のときに渡す値。調べた内容と、今の権限の両方を表す
     */
    record Preview(
            String revision,
            int added,
            int changed,
            int removed,
            int unchanged,
            List<Change> changes,
            int warningCount,
            List<Warning> warnings) {}

    private record Key(SubjectType type, Long subjectId, Scope scope) {}

    /** 読んだ内容。ここまで来たら誤りは無い */
    private record Parsed(Map<Key, Setting> settings, List<Warning> warnings) {}

    /** 利用者とグループの、名前と ID の対応 */
    private record Names(Map<Long, String> users, Map<Long, String> groups) {

        String of(Key key) {
            return (key.type() == SubjectType.USER ? users : groups).get(key.subjectId());
        }

        Map<String, Long> idsOf(SubjectType type) {
            return (type == SubjectType.USER ? users : groups)
                    .entrySet().stream().collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
        }
    }

    private static final int SHOWN = 500;

    private static final Set<String> LEVELS =
            Arrays.stream(PrimaryLevel.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    private final PermissionRepository repository;
    private final UserRepository users;
    private final UserGroupRepository groups;
    private final ConnectionService connections;
    private final SchemaCatalogs catalogs;
    private final CacheRevision cacheRevision;
    private final AuditService audit;

    PermissionYamlService(
            PermissionRepository repository,
            UserRepository users,
            UserGroupRepository groups,
            ConnectionService connections,
            SchemaCatalogs catalogs,
            CacheRevision cacheRevision,
            AuditService audit) {
        this.repository = repository;
        this.users = users;
        this.groups = groups;
        this.connections = connections;
        this.catalogs = catalogs;
        this.cacheRevision = cacheRevision;
        this.audit = audit;
    }

    private static Names names(List<User> users, List<UserGroup> groups) {
        return new Names(
                users.stream().collect(Collectors.toMap(User::getId, User::getEmail)),
                groups.stream().collect(Collectors.toMap(UserGroup::getId, UserGroup::getName)));
    }

    // ---- 出力

    @Transactional(readOnly = true)
    String export(Long connectionId, Long actorUserId) {
        String connectionName = connections.require(connectionId).getName();
        Names names = names(users.findAll(), groups.findAll());
        Map<SubjectType, TreeMap<String, List<Permission>>> bySubject = new HashMap<>();
        List<Permission> all = repository.findByConnectionId(connectionId);
        for (Permission permission : all) {
            bySubject
                    .computeIfAbsent(permission.getSubjectType(), type -> new TreeMap<>())
                    .computeIfAbsent(names.of(keyOf(permission)), name -> new ArrayList<>())
                    .add(permission);
        }
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("version", 1);
        document.put("users", subjects("email", bySubject.get(SubjectType.USER)));
        document.put("groups", subjects("name", bySubject.get(SubjectType.GROUP)));
        audit.success(AuditEntry.of(AuditType.PERMISSIONS_EXPORTED, actorUserId)
                .connection(connectionId)
                .target(connectionName)
                .with("permissions", all.size()));
        return YamlWriter.write(document);
    }

    private static List<Map<String, Object>> subjects(String nameKey, TreeMap<String, List<Permission>> subjects) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (subjects != null) {
            subjects.forEach((name, permissions) -> {
                Map<String, Object> subject = new LinkedHashMap<>();
                subject.put(nameKey, name);
                subject.put(
                        "permissions",
                        permissions.stream()
                                .sorted(Comparator.comparing(
                                                (Permission p) -> p.scope().schema())
                                        .thenComparing(p -> p.scope().table())
                                        .thenComparing(p -> p.scope().column()))
                                .map(PermissionYamlService::inline)
                                .toList());
                result.add(subject);
            });
        }
        return result;
    }

    private static YamlWriter.Inline inline(Permission permission) {
        Map<String, Object> values = new LinkedHashMap<>();
        Scope scope = permission.scope();
        Setting setting = permission.setting();
        values.put("schema", scope.schema());
        values.put("table", scope.table().isEmpty() ? null : scope.table());
        values.put("column", scope.column().isEmpty() ? null : scope.column());
        values.put(
                "primary", setting.primary() == null ? null : setting.primary().name());
        values.put("create", setting.create());
        values.put("delete", setting.delete());
        values.values().removeIf(java.util.Objects::isNull);
        return new YamlWriter.Inline(values);
    }

    private static Key keyOf(Permission permission) {
        return new Key(permission.getSubjectType(), permission.getSubjectId(), permission.scope());
    }

    // ---- 取込

    @Transactional(readOnly = true)
    Preview preview(Long connectionId, byte[] content) {
        connections.require(connectionId);
        Names names = names(users.findAll(), groups.findAll());
        return compare(
                content, parse(connectionId, content, names), repository.findByConnectionId(connectionId), names);
    }

    /** @param revision 調べたときに返した値。内容か今の権限が変わっていれば、何もせずに断る */
    @Transactional
    Preview replace(Long connectionId, byte[] content, String revision, Long actorUserId) {
        AuditEntry entry = AuditEntry.of(AuditType.PERMISSIONS_IMPORTED, actorUserId)
                .connection(connectionId)
                .target(connections.lock(connectionId).getName());
        try {
            // 取り込んでいる間に、グループを消させない
            Names names = names(users.findAll(), groups.lockAll());
            Parsed parsed = parse(connectionId, content, names);
            List<Permission> current = repository.findByConnectionId(connectionId);
            Preview preview = compare(content, parsed, current, names);
            if (!preview.revision().equals(revision)) {
                throw new ApiException(ErrorCode.REVISION_CHANGED);
            }
            apply(connectionId, parsed.settings(), current);
            cacheRevision.advanceAfterCommit();
            audit.success(entry.with("added", preview.added())
                    .with("changed", preview.changed())
                    .with("removed", preview.removed())
                    // 変える前と後の値。多すぎるときは、件数だけで分かるようにする
                    .with("changes", preview.changes()));
            return preview;
        } catch (ApiException e) {
            audit.failure(entry, e.code().name());
            throw e;
        }
    }

    private void apply(Long connectionId, Map<Key, Setting> wanted, List<Permission> current) {
        Map<Key, Permission> existing =
                current.stream().collect(Collectors.toMap(PermissionYamlService::keyOf, Function.identity()));
        existing.forEach((key, permission) -> {
            Setting after = wanted.get(key);
            if (after == null) {
                repository.delete(permission);
            } else if (!after.equals(permission.setting())) {
                permission.set(after);
            }
        });
        wanted.forEach((key, setting) -> {
            if (!existing.containsKey(key)) {
                Permission permission = new Permission(connectionId, key.type(), key.subjectId(), key.scope());
                permission.set(setting);
                repository.save(permission);
            }
        });
    }

    private static Preview compare(byte[] content, Parsed parsed, List<Permission> permissions, Names names) {
        Map<Key, Setting> current =
                permissions.stream().collect(Collectors.toMap(PermissionYamlService::keyOf, Permission::setting));
        List<Change> changes = new ArrayList<>();
        int unchanged = 0;
        for (var entry : parsed.settings().entrySet()) {
            Setting before = current.get(entry.getKey());
            if (entry.getValue().equals(before)) {
                unchanged++;
            } else {
                changes.add(change(
                        before == null ? Kind.ADDED : Kind.CHANGED, entry.getKey(), before, entry.getValue(), names));
            }
        }
        current.forEach((key, before) -> {
            if (!parsed.settings().containsKey(key)) {
                changes.add(change(Kind.REMOVED, key, before, null, names));
            }
        });
        changes.sort(Comparator.comparing(Change::subjectType)
                .thenComparing(Change::subject)
                .thenComparing(Change::scope));
        return new Preview(
                revision(content, current),
                count(changes, Kind.ADDED),
                count(changes, Kind.CHANGED),
                count(changes, Kind.REMOVED),
                unchanged,
                changes.stream().limit(SHOWN).toList(),
                parsed.warnings().size(),
                parsed.warnings().stream().limit(SHOWN).toList());
    }

    private static Change change(Kind kind, Key key, Setting before, Setting after, Names names) {
        return new Change(kind, key.type(), names.of(key), key.scope().toString(), before, after);
    }

    private static int count(List<Change> changes, Kind kind) {
        return (int) changes.stream().filter(change -> change.kind() == kind).count();
    }

    private static String revision(byte[] content, Map<Key, Setting> current) {
        String permissions = current.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .sorted()
                .collect(Collectors.joining("\n"));
        return OpaqueTokens.hash(OpaqueTokens.hash(new String(content, StandardCharsets.UTF_8)) + "\n" + permissions);
    }

    private Parsed parse(Long connectionId, byte[] content, Names names) {
        YamlReader yaml = new YamlReader();
        Map<Key, Setting> settings = new LinkedHashMap<>();
        List<Warning> warnings = new ArrayList<>();
        Entry root = yaml.read(content, "version", "users", "groups");
        if (root != null) {
            String version = root.requiredText("version");
            if (version != null && !version.equals("1")) {
                root.problem("version", FieldError.UNSUPPORTED_VERSION);
            }
            SchemaCatalog catalog = catalogs.get(connectionId);
            readSubjects(root, SubjectType.USER, names, catalog, settings, warnings);
            readSubjects(root, SubjectType.GROUP, names, catalog, settings, warnings);
        }
        yaml.throwIfInvalid();
        return new Parsed(settings, warnings);
    }

    private static void readSubjects(
            Entry root,
            SubjectType type,
            Names names,
            SchemaCatalog catalog,
            Map<Key, Setting> settings,
            List<Warning> warnings) {
        boolean user = type == SubjectType.USER;
        String nameKey = user ? "email" : "name";
        Map<String, Long> ids = names.idsOf(type);
        Map<String, Subject> seen = new HashMap<>();
        for (Entry entry : root.entries(user ? "users" : "groups", nameKey, "permissions")) {
            String raw = entry.requiredText(nameKey);
            String name = raw == null || !user ? raw : Emails.normalize(raw);
            Long id = name == null ? null : ids.get(name);
            if (name != null && id == null) {
                entry.problem(nameKey, FieldError.NOT_FOUND);
            } else if (name != null && seen.put(name, new Subject(type, id)) != null) {
                entry.problem(nameKey, FieldError.DUPLICATE);
            }
            Set<Scope> scopes = new java.util.HashSet<>();
            for (Entry permission :
                    entry.entries("permissions", "schema", "table", "column", "primary", "create", "delete")) {
                // 利用者かグループが無くても、中の誤りは最後まで調べる
                readPermission(permission, scopes, catalog, warnings, (scope, setting) -> {
                    if (id != null) {
                        settings.put(new Key(type, id, scope), setting);
                    }
                });
            }
        }
    }

    private static void readPermission(
            Entry entry,
            Set<Scope> scopes,
            SchemaCatalog catalog,
            List<Warning> warnings,
            java.util.function.BiConsumer<Scope, Setting> accept) {
        String schema = entry.requiredText("schema");
        String table = entry.text("table");
        String column = entry.text("column");
        String primary = entry.choice("primary", LEVELS);
        Boolean create = entry.bool("create");
        Boolean delete = entry.bool("delete");
        if (entry.has("column") && !entry.has("table")) {
            entry.problem("table", FieldError.REQUIRED);
            return;
        }
        if (entry.has("column")) {
            for (String auxiliary : List.of("create", "delete")) {
                if (entry.has(auxiliary)) {
                    entry.problem(auxiliary, FieldError.NOT_ALLOWED);
                }
            }
        }
        if (!entry.has("primary") && !entry.has("create") && !entry.has("delete")) {
            entry.problem("primary", FieldError.REQUIRED);
        }
        if (schema == null || (entry.has("table") && table == null) || (entry.has("column") && column == null)) {
            return;
        }
        Scope scope = new Scope(schema, table, column);
        if (!scopes.add(scope)) {
            entry.problem(FieldError.DUPLICATE);
            return;
        }
        if (!scope.existsIn(catalog)) {
            warnings.add(new Warning(entry.path(), entry.line(), scope.toString()));
        }
        accept.accept(scope, new Setting(primary == null ? null : PrimaryLevel.valueOf(primary), create, delete));
    }
}
