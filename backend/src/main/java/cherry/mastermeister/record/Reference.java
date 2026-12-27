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

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.permission.ConnectionAccess;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.record.RecordTable.RecordColumn;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 列の値を選べる、参照先（REC-030）。1行を選ぶと、columns のすべてに refColumns の値が入る。
 *
 * @param refColumns 値の列。columns と同じ順
 * @param labels 行を見分けるための、見出しの列
 */
record Reference(RecordTable target, List<String> columns, List<ColumnMeta> refColumns, List<ColumnMeta> labels) {

    private static final int DEFAULT_LABELS = 3;

    /** @return 列の名前ごとの参照先。読めない参照先は、無いものとする */
    static Map<String, Reference> of(
            TableAccess access, RecordTable table, ConnectionAccess tables, Function<TableAccess, RecordTable> open) {
        Map<String, Reference> result = new HashMap<>();
        // 1つの列が複数の外部キーに入っているときは、列の少ない外部キーを使う
        tables.visibleForeignKeys(access).stream()
                .sorted(Comparator.comparing(key -> key.columns().size()))
                .forEach(key -> tables.table(key.refSchema(), key.refTable())
                        .flatMap(target -> create(table, open.apply(target), key.columns(), key.refColumns(), null))
                        .ifPresent(reference -> key.columns().forEach(name -> result.putIfAbsent(name, reference))));
        for (RecordColumn column : table.columns()) {
            var custom = column.custom().reference();
            if (custom != null) {
                tables.table(custom.schema(), custom.table())
                        .flatMap(target -> create(
                                table,
                                open.apply(target),
                                List.of(column.name()),
                                List.of(custom.column()),
                                custom.labels()))
                        .ifPresent(reference -> result.put(column.name(), reference));
            }
        }
        return result;
    }

    private static Optional<Reference> create(
            RecordTable table, RecordTable target, List<String> columns, List<String> refColumns, List<String> labels) {
        List<ColumnMeta> values = target.readable(refColumns).stream()
                .filter(column -> column.valueType().isEditable())
                .toList();
        if (values.size() != refColumns.size()
                || !columns.stream().allMatch(name -> table.column(name).isPresent())) {
            return Optional.empty();
        }
        List<ColumnMeta> shown = labels != null && !labels.isEmpty()
                ? target.readable(labels).stream()
                        .filter(column -> column.valueType() != ValueType.BINARY)
                        .toList()
                : target.columns().stream()
                        .map(RecordColumn::meta)
                        .filter(column -> column.valueType() == ValueType.STRING && !values.contains(column))
                        .limit(DEFAULT_LABELS)
                        .toList();
        return Optional.of(new Reference(target, columns, values, shown));
    }
}
