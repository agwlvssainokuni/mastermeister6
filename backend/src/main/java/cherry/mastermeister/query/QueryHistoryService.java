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
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.persistence.SearchText;
import cherry.mastermeister.common.web.PageView;
import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.TargetConnectionRepository;
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 実行の履歴（QRY-040〜042）。一般の利用者には、自分の分だけを見せる。 */
@Service
class QueryHistoryService {

    enum Kind {
        SAVED,
        DIRECT
    }

    /**
     * 絞り込み。null の項目は使わない。
     *
     * @param userId 管理者だけが使える。ほかの人が指定しても、自分の分だけになる
     */
    record Filter(
            Instant from,
            Instant to,
            Long connectionId,
            String schema,
            String text,
            Kind kind,
            Boolean success,
            Long userId,
            Integer page) {}

    record ExecutionView(
            long id,
            Instant executedAt,
            long userId,
            String userName,
            long connectionId,
            String connectionName,
            String schema,
            String sql,
            List<QueryParameter> parameters,
            Long savedQueryId,
            String savedQueryName,
            String result,
            Integer rowCount,
            boolean moreRows,
            long elapsedMillis) {}

    record Choice(long id, String name) {}

    record Options(List<Choice> connections, List<String> schemas, List<Choice> users) {}

    private final QueryExecutionRepository executions;
    private final TargetConnectionRepository connections;
    private final UserRepository users;

    QueryHistoryService(
            QueryExecutionRepository executions, TargetConnectionRepository connections, UserRepository users) {
        this.executions = executions;
        this.connections = connections;
        this.users = users;
    }

    @Transactional
    long add(QueryExecution execution) {
        return executions.save(execution).getId();
    }

    /** 続きのページと CSV のため。管理者でも、ほかの人の実行の続きはできない。 */
    @Transactional(readOnly = true)
    QueryExecution requireOwn(long userId, long connectionId, long id) {
        return executions
                .findById(id)
                .filter(found -> found.getUserId() == userId && found.getConnectionId() == connectionId)
                .orElseThrow(ApiException::notFound);
    }

    @Transactional(readOnly = true)
    PageView<ExecutionView> search(LoginUser user, Filter filter) {
        Long only = user.admin() ? filter.userId() : Long.valueOf(user.id());
        Page<QueryExecution> found = executions.findAll(
                (root, query, builder) -> {
                    List<Predicate> all = new ArrayList<>();
                    if (only != null) {
                        all.add(builder.equal(root.get("userId"), only));
                    }
                    if (filter.connectionId() != null) {
                        all.add(builder.equal(root.get("connectionId"), filter.connectionId()));
                    }
                    if (filter.schema() != null && !filter.schema().isEmpty()) {
                        all.add(builder.equal(root.get("schemaName"), filter.schema()));
                    }
                    if (filter.from() != null) {
                        all.add(builder.greaterThanOrEqualTo(root.get("executedAt"), filter.from()));
                    }
                    if (filter.to() != null) {
                        all.add(builder.lessThan(root.get("executedAt"), filter.to()));
                    }
                    if (filter.kind() != null) {
                        all.add(
                                filter.kind() == Kind.SAVED
                                        ? builder.isNotNull(root.get("savedQueryId"))
                                        : builder.isNull(root.get("savedQueryId")));
                    }
                    if (filter.success() != null) {
                        all.add(
                                filter.success()
                                        ? builder.equal(root.get("result"), QueryExecution.SUCCESS)
                                        : builder.notEqual(root.get("result"), QueryExecution.SUCCESS));
                    }
                    if (filter.text() != null && !filter.text().isBlank()) {
                        all.add(builder.or(
                                SearchText.contains(builder, root.get("sql"), filter.text()),
                                SearchText.contains(builder, root.get("savedQueryName"), filter.text())));
                    }
                    return builder.and(all.toArray(Predicate[]::new));
                },
                PageView.request(
                        filter.page() == null ? 1 : filter.page(), Sort.by("id").descending()));
        Names names = names(found.getContent());
        return PageView.of(found, names::view);
    }

    @Transactional(readOnly = true)
    ExecutionView get(LoginUser user, long id) {
        QueryExecution found = executions
                .findById(id)
                .filter(execution -> user.admin() || execution.getUserId() == user.id())
                .orElseThrow(ApiException::notFound);
        return names(List.of(found)).view(found);
    }

    /** 絞り込みの選択肢。見られる履歴にあるものだけを出す。 */
    @Transactional(readOnly = true)
    Options options(LoginUser user) {
        return new Options(
                choices(connectionNames(executions.connectionIds(user.id(), user.admin()))),
                executions.schemas(user.id(), user.admin()),
                user.admin() ? choices(userNames(executions.userIds())) : List.of());
    }

    private static List<Choice> choices(Map<Long, String> names) {
        return names.entrySet().stream()
                .map(entry -> new Choice(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing((Choice choice) -> choice.name().toLowerCase(Locale.ROOT)))
                .toList();
    }

    private Map<Long, String> connectionNames(Collection<Long> ids) {
        return connections.findAllById(ids).stream()
                .collect(Collectors.toMap(TargetConnection::getId, TargetConnection::getName));
    }

    private Map<Long, String> userNames(Collection<Long> ids) {
        return users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, User::getDisplayName));
    }

    private Names names(List<QueryExecution> found) {
        return new Names(
                connectionNames(found.stream()
                        .map(QueryExecution::getConnectionId)
                        .distinct()
                        .toList()),
                userNames(
                        found.stream().map(QueryExecution::getUserId).distinct().toList()));
    }

    private record Names(Map<Long, String> connections, Map<Long, String> users) {

        private ExecutionView view(QueryExecution execution) {
            return new ExecutionView(
                    execution.getId(),
                    execution.getExecutedAt(),
                    execution.getUserId(),
                    Objects.requireNonNullElse(users.get(execution.getUserId()), ""),
                    execution.getConnectionId(),
                    Objects.requireNonNullElse(connections.get(execution.getConnectionId()), ""),
                    execution.getSchemaName(),
                    execution.getSql(),
                    execution.getParameters(),
                    execution.getSavedQueryId(),
                    execution.getSavedQueryName(),
                    execution.getResult(),
                    execution.getRowCount(),
                    execution.isMoreRows(),
                    execution.getElapsedMillis());
        }
    }
}
