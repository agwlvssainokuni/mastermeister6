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

import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.permission.TableAccess.Restriction;
import cherry.mastermeister.record.customization.Label;
import cherry.mastermeister.record.customization.TableCustomization;
import cherry.mastermeister.record.customization.TableCustomization.ColumnCustomization;
import cherry.mastermeister.record.customization.TableCustomization.SortKey;
import cherry.mastermeister.record.customization.Widget;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 構造・権限・カスタマイズ定義を重ねた、画面から見たテーブル（REC-002・REC-051）。 */
final class RecordTable {

    /** 画面に出す列 */
    record RecordColumn(ColumnMeta meta, ColumnCustomization custom, Restriction update, Restriction insert) {

        String name() {
            return meta.name();
        }

        Widget widget() {
            return custom.widget() == null ? Widget.defaultOf(meta) : custom.widget();
        }
    }

    private final TableAccess access;
    private final TableCustomization custom;
    private final List<RecordColumn> columns;

    RecordTable(TableAccess access, Optional<TableCustomization> custom) {
        this.access = access;
        TableMeta table = access.table();
        this.custom = custom.orElseGet(
                () -> new TableCustomization(table.schema(), table.name(), null, List.of(), List.of()));
        // 並べ替えは安定なので、順を決めていない列は DB の順のまま後ろに並ぶ
        this.columns = access.readableColumns().stream()
                .filter(column -> !customOf(column).hidden())
                .sorted(Comparator.comparing(
                        column -> customOf(column).order(), Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::column)
                .toList();
    }

    private ColumnCustomization customOf(ColumnMeta column) {
        return custom.column(column.name())
                .orElseGet(() -> new ColumnCustomization(
                        column.name(), null, null, null, List.of(), null, List.of(), false, false));
    }

    private RecordColumn column(ColumnMeta column) {
        ColumnCustomization definition = customOf(column);
        Optional<Restriction> readOnly =
                definition.readOnly() ? Optional.of(Restriction.READ_ONLY_BY_CUSTOMIZATION) : Optional.empty();
        return new RecordColumn(
                column,
                definition,
                access.updateRestriction(column).or(() -> readOnly).orElse(null),
                access.insertRestriction(column).or(() -> readOnly).orElse(null));
    }

    TableMeta table() {
        return access.table();
    }

    TableCustomization custom() {
        return custom;
    }

    List<RecordColumn> columns() {
        return columns;
    }

    Optional<RecordColumn> column(String name) {
        return columns.stream().filter(column -> column.name().equals(name)).findFirst();
    }

    /** 読める列のすべて。隠した列も含む。行の版（rowVersion）と、手入力の条件で使う */
    List<ColumnMeta> readable() {
        return access.readableColumns();
    }

    /** 名前の順に並べた、読める列。読めない列は抜ける */
    List<ColumnMeta> readable(List<String> names) {
        return names.stream()
                .flatMap(name ->
                        readable().stream().filter(column -> column.name().equals(name)))
                .toList();
    }

    Label labelOf(ColumnMeta column) {
        return customOf(column).label();
    }

    List<SortKey> defaultSort() {
        return custom.defaultSort().stream()
                .filter(key ->
                        readable().stream().anyMatch(column -> column.name().equals(key.column())))
                .toList();
    }

    /** 主キーで行を指せるか */
    boolean hasKey() {
        return access.rowRestriction().isEmpty();
    }

    List<ColumnMeta> primaryKey() {
        return access.table().primaryKey();
    }

    /** 主キーがあることを見せてよいか */
    List<String> visiblePrimaryKey() {
        return access.visiblePrimaryKey();
    }

    /** 必ず値が要るのに、この画面では入れられない列の数 */
    int requiredNotEditable() {
        return (int) access.table().columns().stream()
                .filter(RecordTable::required)
                .filter(column -> column(column.name())
                        .filter(found -> found.insert() == null)
                        .isEmpty())
                .count();
    }

    /** 値を入れなければ追加できない列か */
    static boolean required(ColumnMeta column) {
        return !column.nullable() && column.defaultValue() == null && !column.autoNumber() && !column.computed();
    }

    Restriction createRestriction() {
        return access.createRestriction()
                .or(() -> requiredNotEditable() > 0
                        ? Optional.of(Restriction.REQUIRED_COLUMN_NOT_EDITABLE)
                        : Optional.empty())
                .orElse(null);
    }

    Restriction deleteRestriction() {
        return access.deleteRestriction().orElse(null);
    }

    Restriction rowRestriction() {
        return access.rowRestriction().orElse(null);
    }
}
