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

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.customization.Values;
import cherry.mastermeister.permission.TableAccess.Restriction;
import cherry.mastermeister.record.RecordTable.RecordColumn;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 反映する変更を、対象DB に書く前にすべて確かめる（REC-022）。 */
final class RecordChanges {

    /** 並べた順に行う。先に消して、一意制約の値を空ける */
    enum Operation {
        DELETE,
        UPDATE,
        CREATE
    }

    /** @param values 変える列だけの値。追加では、書いていない列に DB の既定値が入る */
    record Change(Operation operation, Map<String, String> key, String rowVersion, Map<String, String> values) {}

    /**
     * 行の誤り。
     *
     * @param index 変更の番号（0 から）。どの行か分からなければ null
     * @param column 列の名前。行の全体の問題なら null
     * @param current ほかの人が変えていたときの、今の行
     */
    record RowError(Integer index, String column, String reason, RecordRow current) {}

    /** 確かめた変更。値は Java の値で、NULL は null */
    record Prepared(
            int index,
            Operation operation,
            RecordKey key,
            String rowVersion,
            Map<String, Object> values,
            Map<String, Object> generated) {

        /** 追加した行では、入れた値か、採番された値 */
        Map<String, Object> keyForAudit() {
            if (key != null) {
                return key.values();
            }
            return generated;
        }
    }

    private final RecordTable table;
    private final List<RowError> errors = new ArrayList<>();

    private RecordChanges(RecordTable table) {
        this.table = table;
    }

    static List<Prepared> prepare(RecordTable table, List<Change> changes, int maxChanges) {
        if (changes == null || changes.isEmpty()) {
            throw ApiException.validation("changes", FieldError.REQUIRED);
        }
        if (changes.size() > maxChanges) {
            throw ApiException.validation("changes", FieldError.OUT_OF_RANGE);
        }
        Checked checked = check(table, changes);
        if (!checked.errors().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, List.of(), Map.of("rowErrors", checked.errors()), null);
        }
        return checked.changes();
    }

    /** 確かめた結果。誤りがあるときの changes は、使ってはならない */
    record Checked(List<Prepared> changes, List<RowError> errors) {}

    static Checked check(RecordTable table, List<Change> changes) {
        RecordChanges checker = new RecordChanges(table);
        List<Prepared> result = new ArrayList<>();
        Set<List<Object>> keys = new HashSet<>();
        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            if (change == null || change.operation() == null) {
                checker.error(i, null, FieldError.INVALID_VALUE);
                continue;
            }
            Prepared prepared = checker.prepare(i, change);
            if (prepared.key() != null && !keys.add(prepared.key().identity(table))) {
                checker.error(i, null, FieldError.DUPLICATE);
            }
            result.add(prepared);
        }
        return new Checked(result, List.copyOf(checker.errors));
    }

    private void error(int index, String column, String reason) {
        errors.add(new RowError(index, column, reason, null));
    }

    private Prepared prepare(int index, Change change) {
        Restriction restriction = switch (change.operation()) {
            case CREATE -> table.createRestriction();
            case UPDATE -> table.rowRestriction();
            case DELETE -> table.deleteRestriction();
        };
        if (restriction != null) {
            error(index, null, restriction.name());
        }
        RecordKey key = null;
        if (change.operation() != Operation.CREATE && table.hasKey()) {
            List<FieldError> keyErrors = new ArrayList<>();
            key = RecordKey.parse(table, change.key(), keyErrors);
            keyErrors.forEach(e -> error(index, null, e.reason()));
            if (change.rowVersion() == null) {
                error(index, null, FieldError.REQUIRED);
            }
        }
        Map<String, Object> values = change.operation() == Operation.DELETE ? Map.of() : values(index, change);
        if (change.operation() == Operation.CREATE) {
            checkRequired(index, values);
        } else if (change.operation() == Operation.UPDATE && values.isEmpty()) {
            error(index, null, FieldError.REQUIRED);
        }
        Map<String, Object> generated = new LinkedHashMap<>();
        if (change.operation() == Operation.CREATE) {
            table.primaryKey().stream()
                    .filter(column -> values.get(column.name()) != null)
                    .forEach(column -> generated.put(column.name(), values.get(column.name())));
        }
        return new Prepared(index, change.operation(), key, change.rowVersion(), values, generated);
    }

    private Map<String, Object> values(int index, Change change) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, String> texts = change.values() == null ? Map.of() : change.values();
        for (var entry : texts.entrySet()) {
            RecordColumn column = table.column(entry.getKey()).orElse(null);
            boolean create = change.operation() == Operation.CREATE;
            Restriction restriction = column == null ? null : create ? column.insert() : column.update();
            if (column == null || restriction != null) {
                // 見えない列の名前は、送られてきたものでも返さない
                error(index, column == null ? null : column.name(), FieldError.NOT_ALLOWED);
                continue;
            }
            ValueParser.Result parsed = ValueParser.parse(column.meta(), entry.getValue());
            String reason = parsed.reason();
            if (reason == null) {
                reason = checkValue(column, parsed.value(), create);
            }
            if (reason != null) {
                error(index, column.name(), reason);
            }
            if (create && parsed.value() == null && column.meta().autoNumber()) {
                // NULL を渡すと、番号を付けずに断る DB がある。書いていないことにする
                continue;
            }
            result.put(column.name(), parsed.value());
        }
        return result;
    }

    private static String checkValue(RecordColumn column, Object value, boolean create) {
        ColumnMeta meta = column.meta();
        if (value == null && !meta.nullable()) {
            // 自動採番の列は、空のまま追加すると番号が付く
            return create && meta.autoNumber() ? null : FieldError.NOT_NULL;
        }
        return Values.check(meta, column.custom(), value).orElse(null);
    }

    /** 追加する行で、書いていない列。DB の既定値も自動採番も無ければ、値が要る。 */
    private void checkRequired(int index, Map<String, Object> values) {
        for (RecordColumn column : table.columns()) {
            if (values.containsKey(column.name()) || column.insert() != null) {
                continue;
            }
            if (RecordTable.required(column.meta())) {
                error(index, column.name(), FieldError.REQUIRED);
            } else if (column.meta().defaultValue() == null && !column.meta().autoNumber()) {
                Values.check(column.meta(), column.custom(), null)
                        .ifPresent(reason -> error(index, column.name(), reason));
            }
        }
    }
}
