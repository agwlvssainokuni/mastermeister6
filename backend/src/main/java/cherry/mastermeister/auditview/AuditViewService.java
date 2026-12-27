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
package cherry.mastermeister.auditview;

import cherry.mastermeister.audit.AuditEvent;
import cherry.mastermeister.audit.AuditEventRepository;
import cherry.mastermeister.audit.AuditType;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** 監査の記録を探して見る（UI-030）。変えることも消すこともできない。 */
@Service
class AuditViewService {

    /** 絞り込み。null か空の項目は使わない */
    record Filter(
            Instant from,
            Instant to,
            AuditType type,
            AuditEvent.Result result,
            Long actorUserId,
            Long connectionId,
            String target,
            Integer page) {}

    /** @param actor 操作した人。分からなければ null */
    record AuditRow(
            long id,
            Instant occurredAt,
            AuditType type,
            AuditEvent.Result result,
            String reason,
            String actor,
            String connection,
            String target) {}

    /** @param detail 種類ごとの項目 */
    record AuditDetail(AuditRow event, Map<String, Object> detail, String traceId) {}

    record Choice(long id, String name) {}

    record Options(List<AuditType> types, List<Choice> users, List<Choice> connections) {}

    private static final TypeReference<Map<String, Object>> DETAIL = new TypeReference<>() {};

    private final AuditEventRepository events;
    private final UserRepository users;
    private final TargetConnectionRepository connections;
    private final ObjectMapper objectMapper;

    AuditViewService(
            AuditEventRepository events,
            UserRepository users,
            TargetConnectionRepository connections,
            ObjectMapper objectMapper) {
        this.events = events;
        this.users = users;
        this.connections = connections;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    PageView<AuditRow> search(Filter filter) {
        Page<AuditEvent> found = events.findAll(
                (root, query, builder) -> {
                    List<Predicate> all = new ArrayList<>();
                    if (filter.from() != null) {
                        all.add(builder.greaterThanOrEqualTo(root.get("occurredAt"), filter.from()));
                    }
                    if (filter.to() != null) {
                        all.add(builder.lessThan(root.get("occurredAt"), filter.to()));
                    }
                    if (filter.type() != null) {
                        all.add(builder.equal(root.get("type"), filter.type()));
                    }
                    if (filter.result() != null) {
                        all.add(builder.equal(root.get("result"), filter.result()));
                    }
                    if (filter.actorUserId() != null) {
                        all.add(builder.equal(root.get("actorUserId"), filter.actorUserId()));
                    }
                    if (filter.connectionId() != null) {
                        all.add(builder.equal(root.get("connectionId"), filter.connectionId()));
                    }
                    if (filter.target() != null && !filter.target().isBlank()) {
                        all.add(SearchText.contains(builder, root.get("target"), filter.target()));
                    }
                    return builder.and(all.toArray(Predicate[]::new));
                },
                // 成功は確定の後に書くため、番号の順と、起きた順が違うことがある
                PageView.request(
                        filter.page() == null ? 1 : filter.page(),
                        Sort.by("occurredAt", "id").descending()));
        Names names = names(found.getContent());
        return PageView.of(found, names::row);
    }

    @Transactional(readOnly = true)
    AuditDetail get(long id) {
        AuditEvent event = events.findById(id).orElseThrow(ApiException::notFound);
        return new AuditDetail(
                names(List.of(event)).row(event),
                event.getDetail() == null ? Map.of() : objectMapper.readValue(event.getDetail(), DETAIL),
                event.getTraceId());
    }

    /** 絞り込みの選択肢。同じ氏名の人を見分けられるよう、メールアドレスも付ける。 */
    @Transactional(readOnly = true)
    Options options() {
        return new Options(
                List.of(AuditType.values()),
                users.findAllByOrderByDisplayNameAscIdAsc().stream()
                        .map(user -> new Choice(user.getId(), nameOf(user)))
                        .toList(),
                connections.findAllByOrderByNameAsc().stream()
                        .map(connection -> new Choice(connection.getId(), connection.getName()))
                        .toList());
    }

    private static String nameOf(User user) {
        return user.getDisplayName().equals(user.getEmail())
                ? user.getEmail()
                : user.getDisplayName() + " (" + user.getEmail() + ")";
    }

    private Names names(List<AuditEvent> found) {
        return new Names(
                users
                        .findAllById(found.stream()
                                .map(AuditEvent::getActorUserId)
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(User::getId, AuditViewService::nameOf)),
                connections
                        .findAllById(found.stream()
                                .map(AuditEvent::getConnectionId)
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(TargetConnection::getId, TargetConnection::getName)));
    }

    private record Names(Map<Long, String> users, Map<Long, String> connections) {

        private AuditRow row(AuditEvent event) {
            return new AuditRow(
                    event.getId(),
                    event.getOccurredAt(),
                    event.getType(),
                    event.getResult(),
                    event.getReason(),
                    event.getActorUserId() == null ? null : users.get(event.getActorUserId()),
                    event.getConnectionId() == null ? null : connections.get(event.getConnectionId()),
                    event.getTarget());
        }
    }
}
