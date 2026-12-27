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
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.sql.ConditionParser;
import cherry.mastermeister.connection.value.ValueParser;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 絞り込みと並び（REC-010〜013）。
 *
 * @param where 手入力の条件。無ければ null か空
 * @param orderBy 手入力の並び。あれば sort より優先する
 */
public record RecordQuery(List<Condition> conditions, String where, List<Sort> sort, String orderBy) {

    public enum Operator {
        EQ,
        NE,
        LT,
        LE,
        GT,
        GE,
        BETWEEN,
        IN,
        CONTAINS,
        NOT_CONTAINS,
        STARTS_WITH,
        ENDS_WITH,
        IS_NULL,
        IS_NOT_NULL
    }

    /** @param values 演算子が要る数だけの値。{@code IN} は1つ以上 */
    public record Condition(String column, Operator operator, List<String> values) {}

    public record Sort(String column, boolean descending) {}

    private static final int MAX_CONDITIONS = 50;
    private static final int MAX_IN = 500;

    private static final Set<Operator> NULLS = EnumSet.of(Operator.IS_NULL, Operator.IS_NOT_NULL);
    private static final Set<Operator> TEXT =
            EnumSet.of(Operator.CONTAINS, Operator.NOT_CONTAINS, Operator.STARTS_WITH, Operator.ENDS_WITH);
    private static final Set<Operator> ORDERED =
            EnumSet.of(Operator.LT, Operator.LE, Operator.GT, Operator.GE, Operator.BETWEEN);

    public RecordQuery {
        conditions = conditions == null ? List.of() : conditions;
        sort = sort == null ? List.of() : sort;
    }

    /** 手入力の SQL を使っているか。対象DB の誤りを、書いた人に返すかを決める */
    boolean handwritten() {
        return isWritten(where) || isWritten(orderBy);
    }

    private static boolean isWritten(String text) {
        return text != null && !text.isBlank();
    }

    private static Set<Operator> operatorsOf(ValueType type) {
        EnumSet<Operator> result = EnumSet.copyOf(NULLS);
        switch (type) {
            case STRING -> {
                result.addAll(TEXT);
                result.addAll(Set.of(Operator.EQ, Operator.NE, Operator.IN));
            }
            case INTEGER, DECIMAL, DATE, TIME, DATETIME, DATETIME_TZ -> {
                result.addAll(ORDERED);
                result.addAll(Set.of(Operator.EQ, Operator.NE, Operator.IN));
            }
            case BOOLEAN -> result.add(Operator.EQ);
            case UUID -> result.addAll(Set.of(Operator.EQ, Operator.NE, Operator.IN));
            case BINARY, OTHER -> {
                // NULL かどうかだけ
            }
        }
        return result;
    }

    /** @return {@code WHERE} から始まる句。条件が無ければ空 */
    Sql whereClause(Dialect dialect, RecordTable table) {
        List<Sql> parts = new ArrayList<>();
        List<FieldError> errors = new ArrayList<>();
        if (conditions.size() > MAX_CONDITIONS) {
            throw ApiException.validation("conditions", FieldError.OUT_OF_RANGE);
        }
        for (int i = 0; i < conditions.size(); i++) {
            condition(dialect, table, conditions.get(i), "conditions[" + i + "]", errors)
                    .ifPresent(parts::add);
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        if (isWritten(where)) {
            parts.add(new Sql().append("(" + parser(dialect, table).where(where) + ")"));
        }
        Sql result = new Sql();
        for (Sql part : parts) {
            result.append(result.isEmpty() ? " WHERE " : " AND ").append(part);
        }
        return result;
    }

    private static ConditionParser parser(Dialect dialect, RecordTable table) {
        return new ConditionParser(
                dialect, table.readable().stream().map(ColumnMeta::name).toList());
    }

    private static Optional<Sql> condition(
            Dialect dialect, RecordTable table, Condition condition, String path, List<FieldError> errors) {
        Optional<ColumnMeta> found = condition == null
                ? Optional.empty()
                : table.columns().stream()
                        .map(RecordTable.RecordColumn::meta)
                        .filter(column -> column.name().equals(condition.column()))
                        .findFirst();
        if (found.isEmpty()) {
            errors.add(new FieldError(path + ".column", FieldError.NOT_ALLOWED));
            return Optional.empty();
        }
        ColumnMeta column = found.get();
        Operator operator = condition.operator();
        if (operator == null || !operatorsOf(column.valueType()).contains(operator)) {
            errors.add(new FieldError(path + ".operator", FieldError.NOT_ALLOWED));
            return Optional.empty();
        }
        List<Object> values = new ArrayList<>();
        List<String> texts = condition.values() == null ? List.of() : condition.values();
        String reason = checkCount(operator, texts.size());
        for (String text : NULLS.contains(operator) ? List.<String>of() : texts) {
            ValueParser.Result parsed = parse(column, text);
            if (parsed.value() == null) {
                reason = parsed.reason() == null ? FieldError.REQUIRED : parsed.reason();
            }
            values.add(parsed.value());
        }
        if (reason != null) {
            errors.add(new FieldError(path + ".values", reason));
            return Optional.empty();
        }
        return Optional.of(sql(dialect, column, operator, values));
    }

    /** 文字の長さは、列の上限を超えていても探してよい（当たらないだけ）。 */
    private static ValueParser.Result parse(ColumnMeta column, String text) {
        return column.valueType() == ValueType.STRING && text != null
                ? new ValueParser.Result(text, text.indexOf('\0') >= 0 ? FieldError.INVALID_CHARACTER : null)
                : ValueParser.parse(column, text);
    }

    private static String checkCount(Operator operator, int count) {
        return switch (operator) {
            case IS_NULL, IS_NOT_NULL -> null;
            case BETWEEN -> count == 2 ? null : FieldError.REQUIRED;
            case IN -> count == 0 ? FieldError.REQUIRED : count > MAX_IN ? FieldError.OUT_OF_RANGE : null;
            default -> count == 1 ? null : FieldError.REQUIRED;
        };
    }

    private static Sql sql(Dialect dialect, ColumnMeta meta, Operator operator, List<Object> values) {
        // 列挙型の列は文字として比べる。候補に無い値は、誤りでなく、当たらないだけになる
        String column = meta.valueType() == ValueType.STRING
                ? dialect.likeOperand(dialect.quote(meta.name()), meta.typeName())
                : dialect.quote(meta.name());
        Sql sql = new Sql();
        return switch (operator) {
            case IS_NULL -> sql.append(column + " IS NULL");
            case IS_NOT_NULL -> sql.append(column + " IS NOT NULL");
            case EQ -> sql.append(column + " = ").value(values.getFirst());
            // SQL の <> は NULL の行を除くが、「等しくない」を選んだ人は、空の行も出ると思っている
            case NE ->
                sql.append("(" + column + " <> ").value(values.getFirst()).append(" OR " + column + " IS NULL)");
            case LT -> sql.append(column + " < ").value(values.getFirst());
            case LE -> sql.append(column + " <= ").value(values.getFirst());
            case GT -> sql.append(column + " > ").value(values.getFirst());
            case GE -> sql.append(column + " >= ").value(values.getFirst());
            case BETWEEN ->
                sql.append(column + " BETWEEN ")
                        .value(values.get(0))
                        .append(" AND ")
                        .value(values.get(1));
            case IN -> {
                sql.append(column + " IN (");
                for (int i = 0; i < values.size(); i++) {
                    sql.append(i == 0 ? "" : ", ").value(values.get(i));
                }
                yield sql.append(")");
            }
            case CONTAINS -> like(sql, dialect, meta, "%", values.getFirst(), "%");
            case STARTS_WITH -> like(sql, dialect, meta, "", values.getFirst(), "%");
            case ENDS_WITH -> like(sql, dialect, meta, "%", values.getFirst(), "");
            case NOT_CONTAINS ->
                like(sql.append("(NOT "), dialect, meta, "%", values.getFirst(), "%")
                        .append(" OR " + column + " IS NULL)");
        };
    }

    private static Sql like(Sql sql, Dialect dialect, ColumnMeta meta, String before, Object value, String after) {
        String text = ((String) value).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return sql.append(dialect.likeOperand(dialect.quote(meta.name()), meta.typeName()) + " LIKE ")
                .value(before + text + after)
                .append(" ESCAPE '!'");
    }

    /** 指定した並びの後ろに主キーを足し、同じ値の行の順が変わらないようにする。 */
    String orderByClause(Dialect dialect, RecordTable table) {
        List<String> parts = new ArrayList<>();
        Map<String, Boolean> keys = new LinkedHashMap<>();
        if (isWritten(orderBy)) {
            parts.add(parser(dialect, table).orderBy(orderBy));
        } else if (!sort.isEmpty()) {
            for (Sort key : sort) {
                table.column(key.column())
                        .filter(column -> column.meta().valueType().isEditable())
                        .orElseThrow(() -> ApiException.validation("sort", FieldError.NOT_ALLOWED));
                keys.putIfAbsent(key.column(), !key.descending());
            }
        } else {
            table.defaultSort().forEach(key -> keys.putIfAbsent(key.column(), !key.descending()));
        }
        table.primaryKey().stream()
                .filter(column -> column.valueType().isEditable())
                .forEach(column -> keys.putIfAbsent(column.name(), true));
        keys.forEach((name, ascending) -> parts.add(dialect.orderBy(dialect.quote(name), ascending)));
        return parts.isEmpty() ? "" : " ORDER BY " + String.join(", ", parts);
    }
}
