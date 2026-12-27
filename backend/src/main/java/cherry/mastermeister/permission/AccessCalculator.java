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

import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.SchemaCatalogs;
import cherry.mastermeister.connection.schema.TableMeta;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 利用者と接続の組ごとに、実効権限をまとめて求める（PRM-013）。 */
@Component
class AccessCalculator {

    private final SchemaCatalogs catalogs;
    private final PermissionRepository permissions;
    private final UserGroupMemberRepository members;

    AccessCalculator(SchemaCatalogs catalogs, PermissionRepository permissions, UserGroupMemberRepository members) {
        this.catalogs = catalogs;
        this.permissions = permissions;
        this.members = members;
    }

    @Cacheable(cacheNames = "access", key = "{#userId, #connectionId, @cacheRevision.current()}")
    @Transactional(readOnly = true)
    public ConnectionAccess calculate(long userId, long connectionId) {
        List<Long> groupIds = members.findByIdUserId(userId).stream()
                .map(member -> member.getId().groupId())
                .toList();
        Map<Scope, Setting> own = new HashMap<>();
        Map<Long, Map<Scope, Setting>> groups = new HashMap<>();
        for (Permission permission : permissions.findForUser(connectionId, userId, groupIds)) {
            Map<Scope, Setting> settings = permission.getSubjectType() == SubjectType.USER
                    ? own
                    : groups.computeIfAbsent(permission.getSubjectId(), id -> new HashMap<>());
            settings.put(permission.scope(), permission.setting());
        }
        return new ConnectionAccess(
                connectionId,
                catalogs.get(connectionId).tables().stream()
                        .map(table -> access(table, own, groups))
                        .filter(TableAccess::visible)
                        .toList());
    }

    static TableAccess access(TableMeta table, Map<Scope, Setting> own, Map<Long, Map<Scope, Setting>> groups) {
        Map<String, PrimaryLevel> levels = new LinkedHashMap<>();
        for (ColumnMeta column : table.columns()) {
            Scope scope = new Scope(table.schema(), table.name(), column.name());
            levels.put(
                    column.name(),
                    PermissionResolver.primary(scope, own, groups).value());
        }
        Scope scope = Scope.table(table.schema(), table.name());
        return new TableAccess(
                table,
                levels,
                PermissionResolver.create(scope, own, groups).value(),
                PermissionResolver.delete(scope, own, groups).value());
    }
}
