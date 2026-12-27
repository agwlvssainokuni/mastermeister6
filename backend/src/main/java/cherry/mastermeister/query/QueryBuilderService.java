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

import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.AccessService.Access;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.query.sql.QueryBuilder;
import cherry.mastermeister.query.sql.QueryModel;
import cherry.mastermeister.query.sql.QueryReader;
import cherry.mastermeister.query.sql.QueryScope;
import cherry.mastermeister.record.customization.Customizations;
import cherry.mastermeister.record.customization.Label;
import cherry.mastermeister.record.customization.TableCustomization;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** クエリビルダー（QRY-020〜022）。 */
@Service
class QueryBuilderService {

    record BuilderColumn(String name, Label label, String remarks, ValueType valueType) {}

    /** 同じスキーマの中の外部キー。つなぐ条件の候補にする */
    record BuilderKey(List<String> columns, String refTable, List<String> refColumns) {}

    /** @param available 全列を読めるか。読めない列があるテーブルは、名前だけを出して選べなくする */
    record BuilderTable(
            String name,
            Label label,
            String remarks,
            boolean available,
            List<BuilderColumn> columns,
            List<BuilderKey> foreignKeys) {}

    private final AccessService accessService;
    private final Customizations customizations;
    private final AppProperties properties;

    QueryBuilderService(AccessService accessService, Customizations customizations, AppProperties properties) {
        this.accessService = accessService;
        this.customizations = customizations;
        this.properties = properties;
    }

    private QueryScope scope(Access access, String schema) {
        if (schema == null || !access.tables().schemas().contains(schema)) {
            throw ApiException.notFound();
        }
        return new QueryScope(
                access.connection().getDbType(),
                access.tables(),
                schema,
                properties.query().extraFunctions());
    }

    List<BuilderTable> tables(long userId, long connectionId, String schema) {
        Access access = accessService.require(userId, connectionId);
        Customizations.Loaded custom = customizations.get(connectionId);
        return scope(access, schema).tables().tables().stream()
                .filter(found -> found.table().schema().equals(schema))
                .map(found ->
                        view(access, found, custom.table(schema, found.table().name())))
                .toList();
    }

    private static BuilderTable view(Access access, TableAccess found, Optional<TableCustomization> custom) {
        boolean available = found.fullyReadable();
        List<BuilderColumn> columns = !available
                ? List.of()
                : found.table().columns().stream()
                        .map(column -> new BuilderColumn(
                                column.name(),
                                custom.flatMap(table -> table.column(column.name()))
                                        .map(TableCustomization.ColumnCustomization::label)
                                        .orElse(null),
                                column.remarks(),
                                column.valueType()))
                        .toList();
        List<BuilderKey> keys = !available
                ? List.of()
                : access.tables().visibleForeignKeys(found).stream()
                        .filter(key -> key.refSchema().equals(found.table().schema()))
                        .map(key -> new BuilderKey(key.columns(), key.refTable(), key.refColumns()))
                        .toList();
        return new BuilderTable(
                found.table().name(),
                custom.map(TableCustomization::label).orElse(null),
                found.table().remarks(),
                available,
                columns,
                keys);
    }

    String build(long userId, long connectionId, String schema, QueryModel model) {
        QueryScope scope = scope(accessService.require(userId, connectionId), schema);
        if (model == null) {
            throw ApiException.validation("model", FieldError.REQUIRED);
        }
        return QueryBuilder.build(model, scope);
    }

    QueryModel read(long userId, long connectionId, String schema, String sql) {
        return QueryReader.read(sql == null ? "" : sql, scope(accessService.require(userId, connectionId), schema));
    }
}
