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
package cherry.mastermeister.connection.schema;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 取り込んだテーブルかビュー。 */
public record TableMeta(
        String schema,
        String name,
        boolean view,
        String remarks,
        List<ColumnMeta> columns,
        List<ConstraintMeta> constraints) {

    /** 主キーの列（主キーの順） */
    public List<ColumnMeta> primaryKey() {
        return columns.stream()
                .filter(ColumnMeta::primaryKey)
                .sorted(Comparator.comparing(ColumnMeta::primaryKeyOrdinal))
                .toList();
    }

    public Optional<ColumnMeta> column(String columnName) {
        return columns.stream()
                .filter(column -> column.name().equals(columnName))
                .findFirst();
    }
}
