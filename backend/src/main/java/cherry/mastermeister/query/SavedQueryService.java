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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.common.persistence.SearchText;
import cherry.mastermeister.common.web.PageView;
import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.TargetConnectionRepository;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.AccessService.Access;
import cherry.mastermeister.query.SavedQuery.Visibility;
import cherry.mastermeister.query.sql.CheckedQuery;
import cherry.mastermeister.query.sql.QueryChecker;
import cherry.mastermeister.query.sql.QueryScope;
import cherry.mastermeister.user.User;
import cherry.mastermeister.user.UserRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 保存クエリ（QRY-030〜032）。 */
@Service
class SavedQueryService {

    /** @param schema SQL を確かめるときのスキーマ。保存はしない */
    record SaveRequest(
            String name,
            String description,
            String sql,
            List<QueryParameter> parameters,
            Visibility visibility,
            String schema) {}

    /** @param warning 保存はできたが、今の権限では使えないテーブル。無ければ null */
    record Saved(long id, Map<String, Object> warning) {}

    /**
     * 絞り込み。
     *
     * @param others ほかの接続で作ったものも出すか
     * @param retired 廃止したものを出すか。自分のものだけになる
     */
    record Filter(Boolean others, Boolean mine, Boolean retired, String text, Integer page) {}

    record SavedQueryView(
            long id,
            String name,
            String description,
            String sql,
            List<QueryParameter> parameters,
            Visibility visibility,
            long connectionId,
            String connectionName,
            String ownerName,
            boolean mine,
            boolean retired,
            Instant updatedAt,
            long executionCount,
            Instant lastExecutedAt) {}

    private static final int MAX_NAME = 100;
    private static final int MAX_DESCRIPTION = 1000;
    private static final Set<String> TABLE_REASONS = Set.of("TABLE_NOT_AVAILABLE", "TABLE_PARTIALLY_READABLE");

    private final SavedQueryRepository repository;
    private final QueryExecutionRepository executions;
    private final AccessService accessService;
    private final TargetConnectionRepository connections;
    private final UserRepository users;
    private final AuditService audit;
    private final AppProperties properties;
    private final Clock clock;

    SavedQueryService(
            SavedQueryRepository repository,
            QueryExecutionRepository executions,
            AccessService accessService,
            TargetConnectionRepository connections,
            UserRepository users,
            AuditService audit,
            AppProperties properties,
            Clock clock) {
        this.repository = repository;
        this.executions = executions;
        this.accessService = accessService;
        this.connections = connections;
        this.users = users;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    private List<Long> usableConnections(long userId) {
        return accessService.connections(userId).stream()
                .map(TargetConnection::getId)
                .toList();
    }

    /** 自分のものか、使える接続で作った、公開されていて廃止していないもの。それ以外は、無いものとする。 */
    @Transactional(readOnly = true)
    SavedQuery requireVisible(long userId, long id) {
        return repository
                .findById(id)
                .filter(found -> found.getOwnerId() == userId
                        || (found.getVisibility() == Visibility.PUBLIC
                                && found.getRetiredAt() == null
                                && usableConnections(userId).contains(found.getConnectionId())))
                .orElseThrow(ApiException::notFound);
    }

    /** 変えられるのは作った人だけ。管理者でも、ほかの人のものは変えられない。 */
    private SavedQuery requireOwn(long userId, long id) {
        SavedQuery found = requireVisible(userId, id);
        if (found.getOwnerId() != userId) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
        return found;
    }

    @Transactional(readOnly = true)
    SavedQueryView get(long userId, long id) {
        return views(userId, List.of(requireVisible(userId, id))).getFirst();
    }

    @Transactional(readOnly = true)
    PageView<SavedQueryView> search(long userId, long connectionId, Filter filter) {
        accessService.require(userId, connectionId);
        boolean retired = Boolean.TRUE.equals(filter.retired());
        boolean mine = retired || Boolean.TRUE.equals(filter.mine());
        boolean others = Boolean.TRUE.equals(filter.others());
        List<Long> usable = others ? usableConnections(userId) : List.of(connectionId);
        Page<SavedQuery> found = repository.findAll(
                (root, query, builder) -> {
                    List<Predicate> all = new ArrayList<>();
                    Predicate own = builder.equal(root.get("ownerId"), userId);
                    Predicate here = root.get("connectionId").in(usable);
                    all.add(retired ? builder.isNotNull(root.get("retiredAt")) : builder.isNull(root.get("retiredAt")));
                    if (!others) {
                        all.add(here);
                    }
                    all.add(
                            mine
                                    ? own
                                    : builder.or(
                                            own,
                                            builder.and(
                                                    here, builder.equal(root.get("visibility"), Visibility.PUBLIC))));
                    if (filter.text() != null && !filter.text().isBlank()) {
                        all.add(builder.or(
                                SearchText.contains(builder, root.get("name"), filter.text()),
                                SearchText.contains(builder, root.get("sql"), filter.text())));
                    }
                    return builder.and(all.toArray(Predicate[]::new));
                },
                PageView.request(filter.page() == null ? 1 : filter.page(), Sort.by("name", "id")));
        List<SavedQueryView> views = views(userId, found.getContent());
        return new PageView<>(views, found.getNumber() + 1, found.getSize(), found.getTotalElements());
    }

    private List<SavedQueryView> views(long userId, List<SavedQuery> found) {
        Map<Long, String> connectionNames =
                connections
                        .findAllById(
                                found.stream().map(SavedQuery::getConnectionId).collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(TargetConnection::getId, TargetConnection::getName));
        Map<Long, String> ownerNames =
                users.findAllById(found.stream().map(SavedQuery::getOwnerId).collect(Collectors.toSet())).stream()
                        .collect(Collectors.toMap(User::getId, User::getDisplayName));
        Map<Long, QueryExecutionRepository.Usage> usages =
                executions.usages(found.stream().map(SavedQuery::getId).toList()).stream()
                        .collect(Collectors.toMap(QueryExecutionRepository.Usage::savedQueryId, usage -> usage));
        return found.stream()
                .map(query -> {
                    var usage = usages.get(query.getId());
                    return new SavedQueryView(
                            query.getId(),
                            query.getName(),
                            query.getDescription(),
                            query.getSql(),
                            query.getParameters(),
                            query.getVisibility(),
                            query.getConnectionId(),
                            connectionNames.get(query.getConnectionId()),
                            ownerNames.get(query.getOwnerId()),
                            query.getOwnerId() == userId,
                            query.getRetiredAt() != null,
                            query.getUpdatedAt(),
                            usage == null ? 0 : usage.count(),
                            usage == null ? null : usage.last());
                })
                .toList();
    }

    @Transactional
    Saved create(long userId, long connectionId, SaveRequest request) {
        return save(userId, connectionId, new SavedQuery(connectionId, userId, clock.instant()), request);
    }

    /** 作った接続は変えない。 */
    @Transactional
    Saved update(long userId, long connectionId, long id, SaveRequest request) {
        return save(userId, connectionId, requireOwn(userId, id), request);
    }

    private Saved save(long userId, long connectionId, SavedQuery query, SaveRequest request) {
        Access access = accessService.require(userId, connectionId);
        String name = request.name() == null ? "" : request.name().strip();
        String description =
                request.description() == null ? "" : request.description().strip();
        List<FieldError> errors = new ArrayList<>();
        if (name.isEmpty()) {
            errors.add(new FieldError("name", FieldError.REQUIRED));
        } else if (name.length() > MAX_NAME) {
            errors.add(new FieldError("name", FieldError.TOO_LONG));
        } else if (name.chars().anyMatch(Character::isISOControl)) {
            errors.add(new FieldError("name", FieldError.INVALID_CHARACTER));
        }
        if (description.length() > MAX_DESCRIPTION) {
            errors.add(new FieldError("description", FieldError.TOO_LONG));
        } else if (description.indexOf('\0') >= 0) {
            errors.add(new FieldError("description", FieldError.INVALID_CHARACTER));
        }
        if (request.visibility() == null) {
            errors.add(new FieldError("visibility", FieldError.REQUIRED));
        }
        if (request.sql() == null || request.sql().isBlank()) {
            errors.add(new FieldError("sql", FieldError.REQUIRED));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        if (!access.tables().schemas().contains(request.schema())) {
            throw ApiException.notFound();
        }
        QueryScope scope = new QueryScope(
                access.connection().getDbType(),
                access.tables(),
                request.schema(),
                properties.query().extraFunctions());
        Map<String, Object> warning = null;
        List<CheckedQuery.Parameter> found;
        try {
            found = QueryChecker.check(request.sql(), scope).parameters();
        } catch (ApiException e) {
            // 今の権限では使えないだけなら、保存は止めない
            if (!TABLE_REASONS.contains(String.valueOf(e.details().get("reason")))) {
                throw e;
            }
            warning = e.details();
            found = QueryChecker.parameterNames(request.sql(), scope).stream()
                    .map(parameter -> new CheckedQuery.Parameter(parameter, ValueType.STRING, false))
                    .toList();
        }
        query.update(
                name,
                description.isEmpty() ? null : description,
                request.sql(),
                found.stream()
                        .map(parameter -> typed(parameter, request.parameters()))
                        .toList(),
                request.visibility(),
                clock.instant());
        long id = repository.save(query).getId();
        audit.success(AuditEntry.of(AuditType.QUERY_SAVED, userId)
                .connection(connectionId)
                .target(name)
                .with("savedQueryId", id)
                .with("visibility", request.visibility()));
        return new Saved(id, warning);
    }

    /** 画面で選んだ型があれば、それを使う。 */
    private static QueryParameter typed(CheckedQuery.Parameter parameter, List<QueryParameter> given) {
        QueryParameter chosen = QueryParameter.find(given, parameter.name());
        return chosen != null && QueryParameter.isType(chosen.type())
                ? chosen.withoutValue()
                : new QueryParameter(parameter.name(), parameter.type(), parameter.multiple(), null, null);
    }

    @Transactional
    void setRetired(long userId, long id, boolean retired) {
        SavedQuery query = requireOwn(userId, id);
        if ((query.getRetiredAt() != null) == retired) {
            throw ApiException.conflict("NO_CHANGE");
        }
        query.setRetiredAt(retired ? clock.instant() : null);
        audit.success(AuditEntry.of(retired ? AuditType.QUERY_RETIRED : AuditType.QUERY_RESTORED, userId)
                .connection(query.getConnectionId())
                .target(query.getName())
                .with("savedQueryId", id));
    }
}
