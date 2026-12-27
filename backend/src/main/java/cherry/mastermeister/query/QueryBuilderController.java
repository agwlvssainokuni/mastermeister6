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

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.query.QueryBuilderService.BuilderTable;
import cherry.mastermeister.query.sql.QueryModel;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** クエリビルダーの API。 */
@RestController
@RequestMapping("/api/connections/{connectionId}/queries")
class QueryBuilderController {

    record SchemaRequest(String schema) {}

    record BuildRequest(String schema, QueryModel model) {}

    record Built(String sql) {}

    record ParseRequest(String schema, String sql) {}

    private final QueryBuilderService service;

    QueryBuilderController(QueryBuilderService service) {
        this.service = service;
    }

    @PostMapping("/tables")
    List<BuilderTable> tables(
            @PathVariable long connectionId, @RequestBody SchemaRequest body, @AuthenticationPrincipal LoginUser user) {
        return service.tables(user.id(), connectionId, body.schema());
    }

    @PostMapping("/build")
    Built build(
            @PathVariable long connectionId, @RequestBody BuildRequest body, @AuthenticationPrincipal LoginUser user) {
        return new Built(service.build(user.id(), connectionId, body.schema(), body.model()));
    }

    @PostMapping("/parse")
    QueryModel parse(
            @PathVariable long connectionId, @RequestBody ParseRequest body, @AuthenticationPrincipal LoginUser user) {
        return service.read(user.id(), connectionId, body.schema(), body.sql());
    }
}
