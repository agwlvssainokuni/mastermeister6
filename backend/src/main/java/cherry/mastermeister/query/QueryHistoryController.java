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
import cherry.mastermeister.common.web.PageView;
import cherry.mastermeister.query.QueryHistoryService.ExecutionView;
import cherry.mastermeister.query.QueryHistoryService.Filter;
import cherry.mastermeister.query.QueryHistoryService.Options;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 履歴の API。権限の無くなった接続の分も見られるよう、接続の下には置かない（QRY-041）。 */
@RestController
@RequestMapping("/api/query-history")
class QueryHistoryController {

    private final QueryHistoryService service;

    QueryHistoryController(QueryHistoryService service) {
        this.service = service;
    }

    @PostMapping("/search")
    PageView<ExecutionView> search(@RequestBody Filter body, @AuthenticationPrincipal LoginUser user) {
        return service.search(user, body);
    }

    @GetMapping("/options")
    Options options(@AuthenticationPrincipal LoginUser user) {
        return service.options(user);
    }

    @GetMapping("/{id}")
    ExecutionView get(@PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        return service.get(user, id);
    }
}
