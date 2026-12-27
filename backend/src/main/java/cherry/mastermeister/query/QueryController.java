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
import cherry.mastermeister.common.csv.Spool;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.ProblemFactory;
import cherry.mastermeister.common.web.CsvResponse;
import cherry.mastermeister.query.QueryService.Result;
import cherry.mastermeister.query.QueryService.RunRequest;
import cherry.mastermeister.query.sql.CheckedQuery;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** クエリの実行の API。 */
@RestController
@RequestMapping("/api/connections/{connectionId}/queries")
class QueryController {

    record SqlRequest(String schema, String sql) {}

    record PageRequest(Integer page, Integer size) {}

    record ExportRequest(Boolean guardFormulas) {}

    /** @param problem 実行できない理由（エラー応答と同じ形）。無ければ null */
    record Inspection(List<CheckedQuery.Parameter> parameters, Map<String, Object> problem) {}

    private final QueryService service;
    private final ProblemFactory problems;

    QueryController(QueryService service, ProblemFactory problems) {
        this.service = service;
        this.problems = problems;
    }

    /** 書いている途中の SQL から、パラメータと誤りを見つける。実行はしない。 */
    @PostMapping("/inspect")
    Inspection inspect(
            @PathVariable long connectionId,
            @RequestBody SqlRequest body,
            @AuthenticationPrincipal LoginUser user,
            HttpServletRequest request) {
        String sql = body.sql() == null ? "" : body.sql();
        try {
            return new Inspection(service.inspect(user.id(), connectionId, body.schema(), sql), null);
        } catch (ApiException e) {
            if (e.code() != ErrorCode.SQL_REJECTED) {
                throw e;
            }
            return new Inspection(
                    service.parameterNames(user.id(), connectionId, body.schema(), sql),
                    problems.create(request, e.code(), List.of(), e.details()));
        }
    }

    @PostMapping("/run")
    Result run(@PathVariable long connectionId, @RequestBody RunRequest body, @AuthenticationPrincipal LoginUser user) {
        return service.run(user.id(), connectionId, body);
    }

    @PostMapping("/executions/{executionId}/rows")
    Result rows(
            @PathVariable long connectionId,
            @PathVariable long executionId,
            @RequestBody PageRequest body,
            @AuthenticationPrincipal LoginUser user) {
        return service.page(user.id(), connectionId, executionId, body.page(), body.size());
    }

    @PostMapping("/executions/{executionId}/export")
    void export(
            @PathVariable long connectionId,
            @PathVariable long executionId,
            @RequestBody ExportRequest body,
            @AuthenticationPrincipal LoginUser user,
            HttpServletResponse response)
            throws IOException {
        try (Spool spool =
                service.export(user.id(), connectionId, executionId, Boolean.TRUE.equals(body.guardFormulas()))) {
            CsvResponse.send(spool, response);
        }
    }
}
