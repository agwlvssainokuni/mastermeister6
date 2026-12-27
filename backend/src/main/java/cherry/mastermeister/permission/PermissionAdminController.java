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

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.permission.PermissionService.Field;
import cherry.mastermeister.permission.PermissionService.SchemaView;
import cherry.mastermeister.permission.PermissionService.Subject;
import cherry.mastermeister.user.UserRepository;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 権限の設定の API（管理者だけ）。 */
@RestController
@RequestMapping("/api/admin")
class PermissionAdminController {

    /** @param groups 利用者が入っているグループの名前 */
    record SubjectView(SubjectType type, long id, String name, String email, List<String> groups) {}

    record ChangeRequest(Subject subject, List<Scope> scopes, Field field, String value) {}

    private final PermissionService service;
    private final UserRepository users;
    private final UserGroupRepository groups;

    PermissionAdminController(PermissionService service, UserRepository users, UserGroupRepository groups) {
        this.service = service;
        this.users = users;
        this.groups = groups;
    }

    /** 権限を付けられる利用者とグループ */
    @GetMapping("/permission-subjects")
    List<SubjectView> subjects() {
        List<SubjectView> result = new java.util.ArrayList<>();
        users.findAllByOrderByDisplayNameAscIdAsc()
                .forEach(user -> result.add(new SubjectView(
                        SubjectType.USER,
                        user.getId(),
                        user.getDisplayName(),
                        user.getEmail(),
                        groups.findByMember(user.getId()).stream()
                                .map(UserGroup::getName)
                                .toList())));
        groups.findAllByOrderByNameAsc()
                .forEach(group -> result.add(
                        new SubjectView(SubjectType.GROUP, group.getId(), group.getName(), null, List.of())));
        return result;
    }

    @GetMapping("/connections/{connectionId}/permissions")
    List<SchemaView> tree(
            @PathVariable long connectionId, @RequestParam SubjectType subjectType, @RequestParam long subjectId) {
        return service.tree(connectionId, new Subject(subjectType, subjectId));
    }

    @PutMapping("/connections/{connectionId}/permissions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(
            @PathVariable long connectionId, @RequestBody ChangeRequest body, @AuthenticationPrincipal LoginUser user) {
        service.change(
                connectionId,
                body.subject(),
                body.scopes() == null ? List.of() : body.scopes(),
                body.field(),
                body.value(),
                user.id());
    }
}
