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

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.connection.schema.ImportResult;
import cherry.mastermeister.connection.schema.SchemaImportService;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 接続の管理の API（管理者だけ）。 */
@RestController
@RequestMapping("/api/admin/connections")
class ConnectionAdminController {

    record ConnectionView(
            long id,
            String name,
            DbType type,
            String host,
            int port,
            String database,
            List<String> schemas,
            List<String> parameters,
            String username,
            boolean active,
            Instant importedAt,
            int keyId) {}

    record TestRequest(Long id, ConnectionSettings settings) {}

    record TypeView(DbType type, int defaultPort) {}

    /** @param activeKeyId 新しく暗号化するときに使う鍵の番号 */
    record OptionsView(List<TypeView> types, int activeKeyId) {}

    private final ConnectionService service;
    private final SchemaImportService importService;

    ConnectionAdminController(ConnectionService service, SchemaImportService importService) {
        this.service = service;
        this.importService = importService;
    }

    private ConnectionView view(TargetConnection connection) {
        ConnectionSettings s = connection.settings();
        return new ConnectionView(
                connection.getId(),
                s.name(),
                s.type(),
                s.host(),
                s.port(),
                s.database(),
                s.schemas(),
                s.parameters(),
                s.username(),
                connection.isActive(),
                connection.getImportedAt(),
                service.keyIdOf(connection));
    }

    @GetMapping
    List<ConnectionView> list() {
        return service.list().stream().map(this::view).toList();
    }

    @GetMapping("/options")
    OptionsView options() {
        return new OptionsView(
                Arrays.stream(DbType.values())
                        .map(type -> new TypeView(type, type.dialect().defaultPort()))
                        .toList(),
                service.activeKeyId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ConnectionView create(@RequestBody ConnectionSettings body, @AuthenticationPrincipal LoginUser user) {
        return view(service.create(body, user.id()));
    }

    @PutMapping("/{id}")
    ConnectionView update(
            @PathVariable long id, @RequestBody ConnectionSettings body, @AuthenticationPrincipal LoginUser user) {
        return view(service.update(id, body, user.id()));
    }

    @PostMapping("/{id}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activate(@PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        service.setActive(id, true, user.id());
    }

    @PostMapping("/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivate(@PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        service.setActive(id, false, user.id());
    }

    @PostMapping("/test")
    ConnectionService.TestResult test(@RequestBody TestRequest body, @AuthenticationPrincipal LoginUser user) {
        return service.test(body.id(), body.settings(), user.id());
    }

    @PostMapping("/{id}/import")
    ImportResult importSchema(@PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        return importService.run(id, user.id());
    }

    @PostMapping("/reencrypt")
    Map<String, Integer> reencrypt(@AuthenticationPrincipal LoginUser user) {
        return Map.of("count", service.reencrypt(user.id()));
    }
}
