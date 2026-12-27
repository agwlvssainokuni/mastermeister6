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
import cherry.mastermeister.permission.PermissionService.OrphanView;
import cherry.mastermeister.permission.PermissionService.SchemaView;
import cherry.mastermeister.permission.PermissionService.Subject;
import cherry.mastermeister.permission.PermissionYamlService.Preview;
import cherry.mastermeister.user.UserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 権限の設定の API（管理者だけ）。 */
@RestController
@RequestMapping("/api/admin")
class PermissionAdminController {

    /** @param groups 利用者が入っているグループの名前 */
    record SubjectView(SubjectType type, long id, String name, String email, List<String> groups) {}

    record ChangeRequest(Subject subject, List<Scope> scopes, Field field, String value) {}

    record OrphanRequest(List<Long> ids) {}

    private static final MediaType YAML = new MediaType("application", "yaml", StandardCharsets.UTF_8);

    private final PermissionService service;
    private final PermissionYamlService yaml;
    private final UserRepository users;
    private final UserGroupRepository groups;
    private final UserGroupMemberRepository members;

    PermissionAdminController(
            PermissionService service,
            PermissionYamlService yaml,
            UserRepository users,
            UserGroupRepository groups,
            UserGroupMemberRepository members) {
        this.service = service;
        this.yaml = yaml;
        this.users = users;
        this.groups = groups;
        this.members = members;
    }

    /** 権限を付けられる利用者とグループ */
    @GetMapping("/permission-subjects")
    List<SubjectView> subjects() {
        List<UserGroup> allGroups = groups.findAllByOrderByNameAsc();
        Map<Long, Set<Long>> groupIds = members.findAll().stream()
                .collect(Collectors.groupingBy(
                        member -> member.getId().userId(),
                        Collectors.mapping(member -> member.getId().groupId(), Collectors.toSet())));
        List<SubjectView> result = new ArrayList<>();
        users.findAllByOrderByDisplayNameAscIdAsc()
                .forEach(user -> result.add(new SubjectView(
                        SubjectType.USER,
                        user.getId(),
                        user.getDisplayName(),
                        user.getEmail(),
                        allGroups.stream()
                                .filter(group -> groupIds.getOrDefault(user.getId(), Set.of())
                                        .contains(group.getId()))
                                .map(UserGroup::getName)
                                .toList())));
        allGroups.forEach(group ->
                result.add(new SubjectView(SubjectType.GROUP, group.getId(), group.getName(), null, List.of())));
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

    /** 取り込んだ構造に無くなった名前への設定（PRM-022） */
    @GetMapping("/connections/{connectionId}/permissions/orphans")
    List<OrphanView> orphans(@PathVariable long connectionId) {
        return service.orphans(connectionId);
    }

    @PostMapping("/connections/{connectionId}/permissions/orphans/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOrphans(
            @PathVariable long connectionId, @RequestBody OrphanRequest body, @AuthenticationPrincipal LoginUser user) {
        service.deleteOrphans(connectionId, body.ids() == null ? List.of() : body.ids(), user.id());
    }

    @GetMapping("/connections/{connectionId}/permissions/export")
    ResponseEntity<String> export(@PathVariable long connectionId, @AuthenticationPrincipal LoginUser user) {
        return ResponseEntity.ok()
                .contentType(YAML)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"permissions.yaml\"")
                .body(yaml.export(connectionId, user.id()));
    }

    @PostMapping("/connections/{connectionId}/permissions/import/preview")
    Preview previewImport(@PathVariable long connectionId, @RequestParam MultipartFile file) throws IOException {
        return yaml.preview(connectionId, file.getBytes());
    }

    @PostMapping("/connections/{connectionId}/permissions/import")
    Preview replaceAll(
            @PathVariable long connectionId,
            @RequestParam MultipartFile file,
            @RequestParam String revision,
            @AuthenticationPrincipal LoginUser user)
            throws IOException {
        return yaml.replace(connectionId, file.getBytes(), revision, user.id());
    }
}
