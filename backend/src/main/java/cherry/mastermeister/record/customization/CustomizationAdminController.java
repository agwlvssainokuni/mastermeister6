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
package cherry.mastermeister.record.customization;

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.record.customization.CustomizationYamlService.Preview;
import cherry.mastermeister.record.customization.CustomizationYamlService.TableName;
import cherry.mastermeister.record.customization.CustomizationYamlService.TableView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** カスタマイズの API（管理者だけ）。 */
@RestController
@RequestMapping("/api/admin/connections/{connectionId}/customization")
class CustomizationAdminController {

    record TemplateRequest(List<TableName> tables) {}

    private static final MediaType YAML = new MediaType("application", "yaml", StandardCharsets.UTF_8);

    private final CustomizationYamlService service;

    CustomizationAdminController(CustomizationYamlService service) {
        this.service = service;
    }

    @GetMapping
    List<TableView> list(@PathVariable long connectionId) {
        return service.list(connectionId);
    }

    @GetMapping("/tables")
    List<TableName> tables(@PathVariable long connectionId) {
        return service.tables(connectionId);
    }

    private static ResponseEntity<String> yaml(String name, String body) {
        return ResponseEntity.ok()
                .contentType(YAML)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .body(body);
    }

    @GetMapping("/export")
    ResponseEntity<String> export(@PathVariable long connectionId, @AuthenticationPrincipal LoginUser user) {
        return yaml("customization.yaml", service.export(connectionId, user.id()));
    }

    @PostMapping("/template")
    ResponseEntity<String> template(@PathVariable long connectionId, @RequestBody TemplateRequest body) {
        return yaml(
                "customization-template.yaml",
                service.template(connectionId, body.tables() == null ? List.of() : body.tables()));
    }

    @PostMapping("/import/preview")
    Preview preview(@PathVariable long connectionId, @RequestParam MultipartFile file) throws IOException {
        return service.preview(connectionId, file.getBytes());
    }

    @PostMapping("/import")
    Preview replaceAll(
            @PathVariable long connectionId,
            @RequestParam MultipartFile file,
            @RequestParam String revision,
            @AuthenticationPrincipal LoginUser user)
            throws IOException {
        return service.replace(connectionId, file.getBytes(), revision, user.id());
    }
}
