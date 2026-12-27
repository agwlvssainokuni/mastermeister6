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
package cherry.mastermeister.permission;

import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.ConstraintMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 1つのテーブルについて、利用者ができること（PRM-012）。
 *
 * @param levels 列の名前ごとの実効の主権限
 */
public record TableAccess(TableMeta table, Map<String, PrimaryLevel> levels, boolean create, boolean delete) {

    /** できない理由 */
    public enum Restriction {
        VIEW,
        NO_PRIMARY_KEY,
        PRIMARY_KEY_NOT_READABLE,
        /** 既にある行の主キーは変えられない */
        PRIMARY_KEY,
        NO_PERMISSION,
        REQUIRED_COLUMN_NOT_EDITABLE,
        READ_ONLY_BY_CUSTOMIZATION,
        UNSUPPORTED_TYPE
    }

    public boolean canRead(ColumnMeta column) {
        return levels.get(column.name()) != PrimaryLevel.NONE;
    }

    private boolean canWrite(ColumnMeta column) {
        return levels.get(column.name()) == PrimaryLevel.UPDATE;
    }

    /** 見えるテーブルか。読める列が1つ以上あればよい。 */
    public boolean visible() {
        return table.columns().stream().anyMatch(this::canRead);
    }

    /** 全列を読めるか。クエリで使えるのは、これが真のテーブルだけ（QRY-004）。 */
    public boolean fullyReadable() {
        return table.columns().stream().allMatch(this::canRead);
    }

    public List<ColumnMeta> readableColumns() {
        return table.columns().stream().filter(this::canRead).toList();
    }

    private boolean canReadAll(List<String> columns) {
        return columns.stream().allMatch(name -> levels.getOrDefault(name, PrimaryLevel.NONE) != PrimaryLevel.NONE);
    }

    /** 主キーの列の名前。読めない列を含むなら、主キーがあることごと見せない（CON-024）。 */
    public List<String> visiblePrimaryKey() {
        List<String> key = table.primaryKey().stream().map(ColumnMeta::name).toList();
        return canReadAll(key) ? key : List.of();
    }

    /** 見せてよい一意制約。読めない列を含むものは除く。 */
    public List<ConstraintMeta> visibleUniques() {
        return table.constraints().stream()
                .filter(constraint -> constraint.kind() == ConstraintMeta.Kind.UNIQUE)
                .filter(constraint -> canReadAll(constraint.columns()))
                .toList();
    }

    /** 主キーで1行を指せないとき、その理由 */
    public Optional<Restriction> rowRestriction() {
        List<ColumnMeta> key = table.primaryKey();
        if (table.view()) {
            return Optional.of(Restriction.VIEW);
        }
        if (key.isEmpty()) {
            return Optional.of(Restriction.NO_PRIMARY_KEY);
        }
        if (!key.stream().allMatch(this::canRead)) {
            return Optional.of(Restriction.PRIMARY_KEY_NOT_READABLE);
        }
        return key.stream().allMatch(column -> column.valueType().isEditable())
                ? Optional.empty()
                : Optional.of(Restriction.UNSUPPORTED_TYPE);
    }

    /** 既にある行のこの列を変えられないとき、その理由。主キーの列は変えられない。 */
    public Optional<Restriction> updateRestriction(ColumnMeta column) {
        Optional<Restriction> row = rowRestriction();
        if (row.isPresent()) {
            return row;
        }
        return column.primaryKey() ? Optional.of(Restriction.PRIMARY_KEY) : writeRestriction(column);
    }

    /** 追加する行のこの列に値を入れられないとき、その理由 */
    public Optional<Restriction> insertRestriction(ColumnMeta column) {
        Optional<Restriction> row = createRestriction();
        return row.isPresent() ? row : writeRestriction(column);
    }

    private Optional<Restriction> writeRestriction(ColumnMeta column) {
        if (!column.valueType().isEditable() || column.computed()) {
            return Optional.of(Restriction.UNSUPPORTED_TYPE);
        }
        return canWrite(column) ? Optional.empty() : Optional.of(Restriction.NO_PERMISSION);
    }

    /** 行を追加できないとき、その理由 */
    public Optional<Restriction> createRestriction() {
        if (table.view()) {
            return Optional.of(Restriction.VIEW);
        }
        boolean keyWritable = table.primaryKey().stream()
                .allMatch(column -> canWrite(column) || (column.autoNumber() && canRead(column)));
        if (!create || !keyWritable) {
            return Optional.of(Restriction.NO_PERMISSION);
        }
        boolean requiredMissing = table.columns().stream()
                .filter(column -> !column.nullable()
                        && column.defaultValue() == null
                        && !column.autoNumber()
                        && !column.computed())
                .anyMatch(column -> !canWrite(column) || !column.valueType().isEditable());
        return requiredMissing ? Optional.of(Restriction.REQUIRED_COLUMN_NOT_EDITABLE) : Optional.empty();
    }

    /** 行を消せないとき、その理由 */
    public Optional<Restriction> deleteRestriction() {
        Optional<Restriction> row = rowRestriction();
        if (row.isPresent()) {
            return row;
        }
        return delete ? Optional.empty() : Optional.of(Restriction.NO_PERMISSION);
    }
}
