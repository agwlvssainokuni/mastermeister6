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
package cherry.mastermeister.record;

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.permission.TableAccess.Restriction;
import java.util.List;
import java.util.Optional;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 接続・テーブル・行の一覧の API。名前は URL でなく本文で受け取る（COM-001）。 */
@RestController
@RequestMapping("/api/connections")
class RecordController {

    record ConnectionView(long id, String name) {}

    record TableSummary(
            String schema,
            String name,
            String remarks,
            boolean view,
            boolean canCreate,
            boolean canUpdate,
            boolean canDelete) {}

    record TableRequest(String schema, String table) {}

    record ColumnView(
            String name,
            String typeName,
            ValueType valueType,
            Integer maxLength,
            Integer precision,
            Integer scale,
            boolean nullable,
            String defaultValue,
            boolean autoNumber,
            boolean primaryKey,
            String remarks,
            Restriction updateRestriction,
            Restriction insertRestriction) {}

    record TableDefinition(
            String schema,
            String name,
            String remarks,
            boolean view,
            Restriction createRestriction,
            Restriction deleteRestriction,
            List<ColumnView> columns,
            List<String> primaryKey,
            List<UniqueView> uniques,
            List<ForeignKeyView> foreignKeys) {}

    record UniqueView(String name, List<String> columns) {}

    record ForeignKeyView(
            String name, List<String> columns, String refSchema, String refTable, List<String> refColumns) {}

    record SortRequest(String column, String direction) {}

    record SearchRequest(String schema, String table, List<SortRequest> sort, Integer page, Integer size) {}

    private final AccessService accessService;
    private final RecordService records;

    RecordController(AccessService accessService, RecordService records) {
        this.accessService = accessService;
        this.records = records;
    }

    @GetMapping
    List<ConnectionView> connections(@AuthenticationPrincipal LoginUser user) {
        return accessService.connections(user.id()).stream()
                .map(connection -> new ConnectionView(connection.getId(), connection.getName()))
                .toList();
    }

    @GetMapping("/{connectionId}/schemas")
    List<String> schemas(@PathVariable long connectionId, @AuthenticationPrincipal LoginUser user) {
        return accessService.require(user.id(), connectionId).tables().schemas();
    }

    @PostMapping("/{connectionId}/tables")
    List<TableSummary> tables(@PathVariable long connectionId, @AuthenticationPrincipal LoginUser user) {
        return accessService.require(user.id(), connectionId).tables().tables().stream()
                .map(access -> new TableSummary(
                        access.table().schema(),
                        access.table().name(),
                        access.table().remarks(),
                        access.table().view(),
                        access.createRestriction().isEmpty(),
                        access.readableColumns().stream()
                                .anyMatch(column ->
                                        access.updateRestriction(column).isEmpty()),
                        access.deleteRestriction().isEmpty()))
                .toList();
    }

    @PostMapping("/{connectionId}/tables/definition")
    TableDefinition definition(
            @PathVariable long connectionId, @RequestBody TableRequest body, @AuthenticationPrincipal LoginUser user) {
        AccessService.Access connection = accessService.require(user.id(), connectionId);
        TableAccess access = connection.require(body.schema(), body.table());
        List<String> primaryKey = access.visiblePrimaryKey();
        return new TableDefinition(
                access.table().schema(),
                access.table().name(),
                access.table().remarks(),
                access.table().view(),
                orNull(access.createRestriction()),
                orNull(access.deleteRestriction()),
                access.readableColumns().stream()
                        .map(column -> view(access, column, primaryKey.contains(column.name())))
                        .toList(),
                primaryKey,
                access.visibleUniques().stream()
                        .map(unique -> new UniqueView(unique.name(), unique.columns()))
                        .toList(),
                connection.tables().visibleForeignKeys(access).stream()
                        .map(key -> new ForeignKeyView(
                                key.name(), key.columns(), key.refSchema(), key.refTable(), key.refColumns()))
                        .toList());
    }

    private static ColumnView view(TableAccess access, ColumnMeta c, boolean primaryKey) {
        return new ColumnView(
                c.name(),
                c.typeName(),
                c.valueType(),
                c.maxLength(),
                c.precision(),
                c.scale(),
                c.nullable(),
                c.defaultValue(),
                c.autoNumber(),
                primaryKey,
                c.remarks(),
                orNull(access.updateRestriction(c)),
                orNull(access.insertRestriction(c)));
    }

    private static Restriction orNull(Optional<Restriction> restriction) {
        return restriction.orElse(null);
    }

    @PostMapping("/{connectionId}/records/search")
    RecordService.Page search(
            @PathVariable long connectionId, @RequestBody SearchRequest body, @AuthenticationPrincipal LoginUser user) {
        List<RecordService.Sort> sorts = body.sort() == null
                ? List.of()
                : body.sort().stream()
                        .map(sort -> new RecordService.Sort(sort.column(), "DESC".equals(sort.direction())))
                        .toList();
        return records.search(user.id(), connectionId, body.schema(), body.table(), sorts, body.page(), body.size());
    }
}
