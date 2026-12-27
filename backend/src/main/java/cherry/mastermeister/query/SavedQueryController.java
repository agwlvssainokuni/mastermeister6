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
import cherry.mastermeister.query.SavedQueryService.Filter;
import cherry.mastermeister.query.SavedQueryService.SaveRequest;
import cherry.mastermeister.query.SavedQueryService.Saved;
import cherry.mastermeister.query.SavedQueryService.SavedQueryView;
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

/** 保存クエリの API。 */
@RestController
@RequestMapping("/api/connections/{connectionId}/saved-queries")
class SavedQueryController {

    private final SavedQueryService service;

    SavedQueryController(SavedQueryService service) {
        this.service = service;
    }

    @PostMapping("/search")
    PageView<SavedQueryView> search(
            @PathVariable long connectionId, @RequestBody Filter body, @AuthenticationPrincipal LoginUser user) {
        return service.search(user.id(), connectionId, body);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Saved create(
            @PathVariable long connectionId, @RequestBody SaveRequest body, @AuthenticationPrincipal LoginUser user) {
        return service.create(user.id(), connectionId, body);
    }

    @GetMapping("/{id}")
    SavedQueryView get(
            @PathVariable long connectionId, @PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        return service.get(user.id(), id);
    }

    @PutMapping("/{id}")
    Saved update(
            @PathVariable long connectionId,
            @PathVariable long id,
            @RequestBody SaveRequest body,
            @AuthenticationPrincipal LoginUser user) {
        return service.update(user.id(), connectionId, id, body);
    }

    @PostMapping("/{id}/retire")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retire(@PathVariable long connectionId, @PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        service.setRetired(user.id(), id, true);
    }

    @PostMapping("/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@PathVariable long connectionId, @PathVariable long id, @AuthenticationPrincipal LoginUser user) {
        service.setRetired(user.id(), id, false);
    }
}
