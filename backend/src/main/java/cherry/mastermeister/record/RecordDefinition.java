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

import cherry.mastermeister.common.security.OpaqueTokens;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.permission.TableAccess.Restriction;
import cherry.mastermeister.record.customization.Label;
import cherry.mastermeister.record.customization.TableCustomization.Option;
import cherry.mastermeister.record.customization.TableCustomization.SortKey;
import cherry.mastermeister.record.customization.TableCustomization.Validation;
import cherry.mastermeister.record.customization.Widget;
import java.util.List;
import java.util.Optional;

/**
 * 画面に渡す、テーブルの定義（REC-002）。
 *
 * @param version 定義の版。権限・取込・カスタマイズが変わると変わる
 * @param requiredNotEditable 必ず値が要るのに入れられない列の数。行を追加できない理由を示すときに使う
 */
record RecordDefinition(
        String version,
        String schema,
        String name,
        Label label,
        String remarks,
        boolean view,
        Restriction createRestriction,
        int requiredNotEditable,
        Restriction deleteRestriction,
        List<SortKey> defaultSort,
        List<Column> columns) {

    /** @param required 行を追加するとき、必ず値を入れる列か */
    record Column(
            String name,
            Label label,
            String remarks,
            String typeName,
            ValueType valueType,
            Integer maxLength,
            Integer precision,
            Integer scale,
            boolean nullable,
            boolean hasDefault,
            boolean autoNumber,
            boolean primaryKey,
            boolean required,
            Widget widget,
            List<Option> options,
            List<Validation> validations,
            Restriction updateRestriction,
            Restriction insertRestriction,
            ReferenceView reference) {}

    /**
     * 値を選べる参照先（REC-030）。
     *
     * @param columns 1行を選ぶと、いっしょに値の入る列
     */
    record ReferenceView(List<String> columns, String schema, String table, Label label, String remarks) {

        private static ReferenceView of(Reference reference) {
            return new ReferenceView(
                    reference.columns(),
                    reference.target().table().schema(),
                    reference.target().table().name(),
                    reference.target().custom().label(),
                    reference.target().table().remarks());
        }
    }

    static RecordDefinition of(RecordTables.Target target) {
        RecordTable table = target.table();
        List<String> primaryKey = table.visiblePrimaryKey();
        List<Column> columns = table.columns().stream()
                .map(column -> new Column(
                        column.name(),
                        column.custom().label(),
                        column.meta().remarks(),
                        column.meta().typeName(),
                        column.meta().valueType(),
                        column.meta().maxLength(),
                        column.meta().precision(),
                        column.meta().scale(),
                        column.meta().nullable(),
                        column.meta().defaultValue() != null,
                        column.meta().autoNumber(),
                        primaryKey.contains(column.name()),
                        RecordTable.required(column.meta()),
                        column.widget(),
                        column.custom().options(),
                        column.custom().validations(),
                        column.update(),
                        column.insert(),
                        Optional.ofNullable(target.references().get(column.name()))
                                .map(ReferenceView::of)
                                .orElse(null)))
                .toList();
        RecordDefinition definition = new RecordDefinition(
                "",
                table.table().schema(),
                table.table().name(),
                table.custom().label(),
                table.table().remarks(),
                table.table().view(),
                table.createRestriction(),
                table.requiredNotEditable(),
                table.deleteRestriction(),
                table.defaultSort(),
                columns);
        return definition.withVersion(OpaqueTokens.hash(definition.toString()));
    }

    private RecordDefinition withVersion(String value) {
        return new RecordDefinition(
                value,
                schema,
                name,
                label,
                remarks,
                view,
                createRestriction,
                requiredNotEditable,
                deleteRestriction,
                defaultSort,
                columns);
    }
}
