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
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** グループの管理（PRM-001）。 */
@Service
class GroupService {

    /** @param members 所属の件数 @param permissions 権限の設定の件数（すべての接続の合計） */
    record GroupView(long id, String name, long members, long permissions) {}

    record MemberView(long id, String displayName, String email, boolean suspended) {}

    private final UserGroupRepository groups;
    private final UserGroupMemberRepository members;
    private final PermissionRepository permissions;
    private final UserRepository users;
    private final CacheRevision cacheRevision;
    private final AuditService audit;

    GroupService(
            UserGroupRepository groups,
            UserGroupMemberRepository members,
            PermissionRepository permissions,
            UserRepository users,
            CacheRevision cacheRevision,
            AuditService audit) {
        this.groups = groups;
        this.members = members;
        this.permissions = permissions;
        this.users = users;
        this.cacheRevision = cacheRevision;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    List<GroupView> list() {
        Map<Long, Long> counts = members.findAll().stream()
                .collect(Collectors.groupingBy(member -> member.getId().groupId(), Collectors.counting()));
        return groups.findAllByOrderByNameAsc().stream()
                .map(group -> new GroupView(
                        group.getId(),
                        group.getName(),
                        counts.getOrDefault(group.getId(), 0L),
                        permissions.countBySubjectTypeAndSubjectId(SubjectType.GROUP, group.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    List<MemberView> members(Long id) {
        groups.findById(id).orElseThrow(ApiException::notFound);
        List<Long> ids = members.findByIdGroupId(id).stream()
                .map(member -> member.getId().userId())
                .toList();
        return users.findAllById(ids).stream()
                .sorted(Comparator.comparing(User::getDisplayName).thenComparing(User::getId))
                .map(user -> new MemberView(user.getId(), user.getDisplayName(), user.getEmail(), user.isSuspended()))
                .toList();
    }

    @Transactional
    void create(String rawName, Long actorUserId) {
        String name = checkName(rawName, null);
        save(new UserGroup(name));
        audit.success(AuditEntry.of(AuditType.GROUP_CREATED, actorUserId).target(name));
    }

    @Transactional
    void rename(Long id, String rawName, Long actorUserId) {
        UserGroup group = lock(id);
        String name = checkName(rawName, id);
        String before = group.getName();
        if (name.equals(before)) {
            return;
        }
        group.setName(name);
        save(group);
        audit.success(AuditEntry.of(AuditType.GROUP_RENAMED, actorUserId)
                .target(name)
                .with("before", before)
                .with("after", name));
    }

    private String checkName(String rawName, Long id) {
        String name = rawName == null ? "" : rawName.strip();
        if (name.isEmpty()) {
            throw ApiException.validation("name", FieldError.REQUIRED);
        }
        if (name.length() > 100) {
            throw ApiException.validation("name", FieldError.TOO_LONG);
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.validation("name", FieldError.INVALID_CHARACTER);
        }
        groups.findByName(name).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw ApiException.validation("name", FieldError.DUPLICATE);
        });
        return name;
    }

    private void save(UserGroup group) {
        try {
            groups.saveAndFlush(group);
        } catch (DataIntegrityViolationException e) {
            // 同じ名前のグループが、同時に作られた
            throw ApiException.validation("name", FieldError.DUPLICATE);
        }
    }

    private UserGroup lock(Long id) {
        return groups.lockById(id).orElseThrow(ApiException::notFound);
    }

    /** 所属と権限も一緒に消す。 */
    @Transactional
    void delete(Long id, Long actorUserId) {
        UserGroup group = lock(id);
        int memberCount = members.deleteByGroup(id);
        int permissionCount = permissions.deleteBySubject(SubjectType.GROUP, id);
        groups.delete(group);
        cacheRevision.advanceAfterCommit();
        audit.success(AuditEntry.of(AuditType.GROUP_DELETED, actorUserId)
                .target(group.getName())
                .with("members", memberCount)
                .with("permissions", permissionCount));
    }

    /** すでに入っている人は飛ばす。 */
    @Transactional
    void addMembers(Long id, List<Long> userIds, Long actorUserId) {
        UserGroup group = lock(id);
        List<Long> requested = userIds.stream().distinct().toList();
        List<User> found = users.findAllById(requested);
        if (requested.isEmpty() || found.size() != requested.size()) {
            throw ApiException.validation("userIds", requested.isEmpty() ? FieldError.REQUIRED : FieldError.NOT_FOUND);
        }
        for (User user : found) {
            if (!members.existsById(new UserGroupMember.Id(id, user.getId()))) {
                members.save(new UserGroupMember(id, user.getId()));
                audit.success(AuditEntry.of(AuditType.GROUP_MEMBER_ADDED, actorUserId)
                        .target(group.getName())
                        .with("user", user.getEmail()));
            }
        }
        cacheRevision.advanceAfterCommit();
    }

    @Transactional
    void removeMember(Long id, Long userId, Long actorUserId) {
        UserGroup group = lock(id);
        UserGroupMember member =
                members.findById(new UserGroupMember.Id(id, userId)).orElseThrow(ApiException::notFound);
        members.delete(member);
        cacheRevision.advanceAfterCommit();
        audit.success(AuditEntry.of(AuditType.GROUP_MEMBER_REMOVED, actorUserId)
                .target(group.getName())
                .with("user", users.findById(userId).orElseThrow().getEmail()));
    }
}
