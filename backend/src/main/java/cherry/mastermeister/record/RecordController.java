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
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.record.RecordApplyService.Applied;
import cherry.mastermeister.record.RecordApplyService.ApplyRequest;
import cherry.mastermeister.record.RecordTable.RecordColumn;
import cherry.mastermeister.record.customization.Customizations;
import cherry.mastermeister.record.customization.Label;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 接続・テーブル・行の API。名前は URL でなく本文で受け取る（COM-001）。 */
@RestController
@RequestMapping("/api/connections")
class RecordController {

    record ConnectionView(long id, String name) {}

    record TableSummary(
            String schema,
            String name,
            Label label,
            String remarks,
            boolean view,
            boolean canCreate,
            boolean canUpdate,
            boolean canDelete) {}

    record TableRequest(String schema, String table) {}

    record StructureColumn(
            String name,
            String typeName,
            Integer maxLength,
            Integer precision,
            Integer scale,
            boolean nullable,
            String defaultValue,
            boolean autoNumber,
            boolean primaryKey,
            String remarks) {}

    record UniqueView(String name, List<String> columns) {}

    record ForeignKeyView(
            String name, List<String> columns, String refSchema, String refTable, List<String> refColumns) {}

    record Structure(
            String schema,
            String name,
            String remarks,
            boolean view,
            List<StructureColumn> columns,
            List<String> primaryKey,
            List<UniqueView> uniques,
            List<ForeignKeyView> foreignKeys) {}

    record SearchRequest(
            String schema,
            String table,
            List<RecordQuery.Condition> conditions,
            String where,
            List<RecordQuery.Sort> sort,
            String orderBy,
            Integer page,
            Integer size) {}

    record GetRequest(String schema, String table, Map<String, String> key) {}

    private final AccessService accessService;
    private final Customizations customizations;
    private final RecordService records;
    private final RecordApplyService applyService;
    private final ReferenceService references;

    RecordController(
            AccessService accessService,
            Customizations customizations,
            RecordService records,
            RecordApplyService applyService,
            ReferenceService references) {
        this.accessService = accessService;
        this.customizations = customizations;
        this.records = records;
        this.applyService = applyService;
        this.references = references;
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
        var custom = customizations.get(connectionId);
        return accessService.require(user.id(), connectionId).tables().tables().stream()
                .map(access -> summary(new RecordTable(
                        access,
                        custom.table(access.table().schema(), access.table().name()))))
                .toList();
    }

    private static TableSummary summary(RecordTable table) {
        return new TableSummary(
                table.table().schema(),
                table.table().name(),
                table.custom().label(),
                table.table().remarks(),
                table.table().view(),
                table.createRestriction() == null,
                table.columns().stream().map(RecordColumn::update).anyMatch(java.util.Objects::isNull),
                table.deleteRestriction() == null);
    }

    /** 取り込んだ構造（CON-024）。カスタマイズ定義は重ねない。 */
    @PostMapping("/{connectionId}/tables/structure")
    Structure structure(
            @PathVariable long connectionId, @RequestBody TableRequest body, @AuthenticationPrincipal LoginUser user) {
        AccessService.Access connection = accessService.require(user.id(), connectionId);
        TableAccess access = connection.require(body.schema(), body.table());
        List<String> primaryKey = access.visiblePrimaryKey();
        return new Structure(
                access.table().schema(),
                access.table().name(),
                access.table().remarks(),
                access.table().view(),
                access.readableColumns().stream()
                        .map(c -> new StructureColumn(
                                c.name(),
                                c.typeName(),
                                c.maxLength(),
                                c.precision(),
                                c.scale(),
                                c.nullable(),
                                c.defaultValue(),
                                c.autoNumber(),
                                primaryKey.contains(c.name()),
                                c.remarks()))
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

    /** 一覧と編集のための定義（REC-002）。カスタマイズ定義を重ねたもの。 */
    @PostMapping("/{connectionId}/tables/definition")
    RecordDefinition definition(
            @PathVariable long connectionId, @RequestBody TableRequest body, @AuthenticationPrincipal LoginUser user) {
        return records.definition(user.id(), connectionId, body.schema(), body.table());
    }

    @PostMapping("/{connectionId}/records/search")
    RecordService.Page search(
            @PathVariable long connectionId, @RequestBody SearchRequest body, @AuthenticationPrincipal LoginUser user) {
        RecordQuery query = new RecordQuery(body.conditions(), body.where(), body.sort(), body.orderBy());
        return records.search(user.id(), connectionId, body.schema(), body.table(), query, body.page(), body.size());
    }

    @PostMapping("/{connectionId}/references/search")
    ReferenceService.Page references(
            @PathVariable long connectionId,
            @RequestBody ReferenceService.Request body,
            @AuthenticationPrincipal LoginUser user) {
        return references.search(user.id(), connectionId, body);
    }

    @PostMapping("/{connectionId}/records/get")
    RecordRow get(
            @PathVariable long connectionId, @RequestBody GetRequest body, @AuthenticationPrincipal LoginUser user) {
        return records.get(user.id(), connectionId, body.schema(), body.table(), body.key());
    }

    @PostMapping("/{connectionId}/records/apply")
    Applied apply(
            @PathVariable long connectionId, @RequestBody ApplyRequest body, @AuthenticationPrincipal LoginUser user) {
        return applyService.apply(user.id(), connectionId, body);
    }
}
