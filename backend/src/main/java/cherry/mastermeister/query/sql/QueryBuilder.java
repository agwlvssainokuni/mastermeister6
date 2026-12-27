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
package cherry.mastermeister.query.sql;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.query.sql.QueryModel.Aggregate;
import cherry.mastermeister.query.sql.QueryModel.ColumnRef;
import cherry.mastermeister.query.sql.QueryModel.Condition;
import cherry.mastermeister.query.sql.QueryModel.Item;
import cherry.mastermeister.query.sql.QueryModel.On;
import cherry.mastermeister.query.sql.QueryModel.Operand;
import cherry.mastermeister.query.sql.QueryModel.Order;
import cherry.mastermeister.query.sql.QueryModel.Source;
import cherry.mastermeister.query.sql.QueryModel.Term;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** ビルダーで組み立てた内容から SQL を作る（QRY-021）。足りないところと誤りは、場所を付けてすべて返す。 */
public final class QueryBuilder {

    /** MySQL では、{@code OFFSET} だけを書けない。仕様書が「すべて」の意味で使っている数 */
    static final String ALL_ROWS = "18446744073709551615";

    private static final int MAX_NAME = 100;
    private static final Pattern PARAMETER = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

    private final QueryScope scope;
    private final Dialect dialect;
    private final Map<String, TableMeta> tables = new LinkedHashMap<>();
    private final List<FieldError> errors = new ArrayList<>();

    private QueryBuilder(QueryScope scope) {
        this.scope = scope;
        this.dialect = scope.dialect();
    }

    public static String build(QueryModel model, QueryScope scope) {
        QueryBuilder builder = new QueryBuilder(scope);
        String sql = builder.build(model);
        if (!builder.errors.isEmpty()) {
            throw ApiException.validation(builder.errors);
        }
        return sql;
    }

    private void error(String path, String reason) {
        errors.add(new FieldError(path, reason));
    }

    private String name(String name) {
        return Names.write(dialect, name);
    }

    private String build(QueryModel model) {
        if (model.tables().isEmpty()) {
            error("tables", FieldError.REQUIRED);
        }
        if (model.columns().isEmpty()) {
            error("columns", FieldError.REQUIRED);
        }
        for (int i = 0; i < model.tables().size(); i++) {
            source(model.tables().get(i), "tables[" + i + "]");
        }
        List<String> lines = new ArrayList<>();
        lines.add(model.distinct() ? "SELECT DISTINCT" : "SELECT");
        List<String> items = new ArrayList<>();
        for (int i = 0; i < model.columns().size(); i++) {
            items.add("  " + item(model.columns().get(i), "columns[" + i + "]"));
        }
        lines.add(String.join(",\n", items));
        for (int i = 0; i < model.tables().size(); i++) {
            lines.add(from(model.tables(), i, "tables[" + i + "]"));
        }
        conditions(lines, "WHERE", "where", model.where(), false);
        List<String> groups = new ArrayList<>();
        for (int i = 0; i < model.groupBy().size(); i++) {
            groups.add(column(model.groupBy().get(i), "groupBy[" + i + "]"));
        }
        if (!groups.isEmpty()) {
            lines.add("GROUP BY " + String.join(", ", groups));
        }
        conditions(lines, "HAVING", "having", model.having(), true);
        List<String> orders = new ArrayList<>();
        for (int i = 0; i < model.orderBy().size(); i++) {
            Order order = model.orderBy().get(i);
            orders.add(term(order.term(), "orderBy[" + i + "]") + (order.descending() ? " DESC" : " ASC"));
        }
        if (!orders.isEmpty()) {
            lines.add("ORDER BY " + String.join(", ", orders));
        }
        limit(lines, model);
        return String.join("\n", lines);
    }

    private void source(Source source, String path) {
        if (source.table() == null || source.table().isEmpty()) {
            error(path + ".table", FieldError.REQUIRED);
            return;
        }
        TableAccess access = scope.tables()
                .table(scope.schema(), source.table())
                .filter(TableAccess::fullyReadable)
                .orElse(null);
        if (access == null) {
            error(path + ".table", FieldError.NOT_ALLOWED);
            return;
        }
        String alias = source.alias();
        if (alias == null || alias.isBlank()) {
            error(path + ".alias", FieldError.REQUIRED);
        } else if (!isName(alias)) {
            error(path + ".alias", FieldError.INVALID_VALUE);
        } else if (tables.keySet().stream().anyMatch(alias::equalsIgnoreCase)) {
            error(path + ".alias", FieldError.DUPLICATE);
        } else {
            tables.put(alias, access.table());
        }
    }

    private static boolean isName(String name) {
        return name.length() <= MAX_NAME
                && name.equals(name.strip())
                && name.chars().allMatch(c -> c >= ' ');
    }

    private String from(List<Source> sources, int index, String path) {
        Source source = sources.get(index);
        String table = source.table() == null ? "" : name(source.table());
        String named = source.alias() == null || source.alias().equals(source.table())
                ? table
                : table + " " + name(source.alias());
        if (index == 0) {
            return "FROM " + named;
        }
        if (source.join() == null) {
            error(path + ".join", FieldError.REQUIRED);
        }
        if (source.on().isEmpty()) {
            error(path + ".on", FieldError.REQUIRED);
        }
        List<String> on = new ArrayList<>();
        for (int i = 0; i < source.on().size(); i++) {
            On condition = source.on().get(i);
            String at = path + ".on[" + i + "]";
            // 条件に書けるのは、そこまでに並んでいるテーブルの列だけ
            List<Source> later = sources.subList(index + 1, sources.size());
            on.add(joined(condition.left(), at + ".left", later) + " = "
                    + joined(condition.right(), at + ".right", later));
        }
        return source.join() + " JOIN " + named + " ON " + String.join(" AND ", on);
    }

    private String joined(ColumnRef ref, String path, List<Source> later) {
        if (ref != null
                && ref.alias() != null
                && later.stream().anyMatch(source -> ref.alias().equals(source.alias()))) {
            error(path + ".column", FieldError.NOT_JOINED_YET);
            return "";
        }
        return column(ref, path);
    }

    private ColumnMeta find(ColumnRef ref) {
        TableMeta table = ref == null || ref.alias() == null ? null : tables.get(ref.alias());
        return table == null || ref.column() == null
                ? null
                : table.column(ref.column()).orElse(null);
    }

    private String column(ColumnRef ref, String path) {
        if (ref == null || ref.column() == null || ref.column().isEmpty()) {
            error(path + ".column", FieldError.REQUIRED);
            return "";
        }
        if (find(ref) == null) {
            error(path + ".column", FieldError.NOT_FOUND);
            return "";
        }
        return name(ref.alias()) + "." + name(ref.column());
    }

    private String term(Term term, String path) {
        if (term == null) {
            error(path + ".column", FieldError.REQUIRED);
            return "";
        }
        if (term.function() == null) {
            return column(term.column(), path);
        }
        if (term.column() == null) {
            if (term.function() != Aggregate.COUNT || term.distinct()) {
                error(path + ".column", FieldError.REQUIRED);
            }
            return "COUNT(*)";
        }
        return term.function() + "(" + (term.distinct() ? "DISTINCT " : "") + column(term.column(), path) + ")";
    }

    private String item(Item item, String path) {
        String text = term(item.term(), path);
        if (item.label() == null) {
            return text;
        }
        if (!isName(item.label())) {
            error(path + ".label", item.label().length() > MAX_NAME ? FieldError.TOO_LONG : FieldError.INVALID_VALUE);
        }
        return text + " AS " + name(item.label());
    }

    // ---- 条件

    private void conditions(
            List<String> lines, String keyword, String path, List<Condition> conditions, boolean aggregated) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < conditions.size(); i++) {
            Condition condition = conditions.get(i);
            String at = path + "[" + i + "]";
            boolean hasFunction = condition.term() != null && condition.term().function() != null;
            if (hasFunction != aggregated) {
                error(at + ".function", aggregated ? FieldError.REQUIRED : FieldError.NOT_ALLOWED);
            }
            parts.add(condition(condition, at));
        }
        if (!parts.isEmpty()) {
            lines.add(keyword + " " + String.join("\n  AND ", parts));
        }
    }

    /** 集計の結果の型 */
    static ValueType typeOf(Term term, ColumnMeta column) {
        if (term.function() == null) {
            return column.valueType();
        }
        return switch (term.function()) {
            case COUNT -> ValueType.INTEGER;
            case SUM, AVG -> ValueType.DECIMAL;
            case MIN, MAX -> column.valueType();
        };
    }

    static boolean allows(ValueType type, QueryModel.Operator operator) {
        return switch (operator) {
            case IS_NULL, IS_NOT_NULL -> true;
            case EQ -> type.isEditable();
            case NE, IN -> type.isEditable() && type != ValueType.BOOLEAN;
            case LT, LE, GT, GE, BETWEEN ->
                switch (type) {
                    case INTEGER, DECIMAL, DATE, TIME, DATETIME, DATETIME_TZ -> true;
                    default -> false;
                };
            case CONTAINS, NOT_CONTAINS, STARTS_WITH, ENDS_WITH -> type == ValueType.STRING;
        };
    }

    private String condition(Condition condition, String path) {
        String left = term(condition.term(), path);
        ColumnMeta column =
                condition.term() == null ? null : find(condition.term().column());
        boolean countAll = condition.term() != null
                && condition.term().function() == Aggregate.COUNT
                && condition.term().column() == null;
        if (condition.operator() == null) {
            error(path + ".operator", FieldError.REQUIRED);
            return left;
        }
        if (column == null && !countAll) {
            return left;
        }
        ValueType type = countAll ? ValueType.INTEGER : typeOf(condition.term(), column);
        if (!allows(type, condition.operator())) {
            error(path + ".operator", FieldError.NOT_ALLOWED);
            return left;
        }
        int wanted = switch (condition.operator()) {
            case IS_NULL, IS_NOT_NULL -> 0;
            case BETWEEN -> 2;
            case IN -> Math.max(1, condition.values().size());
            default -> 1;
        };
        List<String> values = new ArrayList<>();
        for (int i = 0; i < wanted; i++) {
            Operand operand = i < condition.values().size() ? condition.values().get(i) : new Operand(false, null);
            String at = path + ".values[" + i + "]";
            values.add(
                    switch (condition.operator()) {
                        case CONTAINS, NOT_CONTAINS -> pattern(operand, true, true, at);
                        case STARTS_WITH -> pattern(operand, false, true, at);
                        case ENDS_WITH -> pattern(operand, true, false, at);
                        default -> operand(operand, type, at);
                    });
        }
        return switch (condition.operator()) {
            case EQ -> left + " = " + values.getFirst();
            case NE -> left + " <> " + values.getFirst();
            case LT -> left + " < " + values.getFirst();
            case LE -> left + " <= " + values.getFirst();
            case GT -> left + " > " + values.getFirst();
            case GE -> left + " >= " + values.getFirst();
            case BETWEEN -> left + " BETWEEN " + values.get(0) + " AND " + values.get(1);
            case IN -> left + " IN (" + String.join(", ", values) + ")";
            case CONTAINS, STARTS_WITH, ENDS_WITH -> left + " LIKE " + values.getFirst();
            case NOT_CONTAINS -> left + " NOT LIKE " + values.getFirst();
            case IS_NULL -> left + " IS NULL";
            case IS_NOT_NULL -> left + " IS NOT NULL";
        };
    }

    private boolean missing(Operand operand, String path) {
        if (operand.text() == null || operand.text().isEmpty()) {
            error(path, FieldError.REQUIRED);
            return true;
        }
        if (operand.parameter() && !PARAMETER.matcher(operand.text()).matches()) {
            error(path, FieldError.INVALID_VALUE);
            return true;
        }
        return false;
    }

    private String operand(Operand operand, ValueType type, String path) {
        // 空の文字と比べることはできる
        boolean emptyText = type == ValueType.STRING && !operand.parameter() && "".equals(operand.text());
        if (!emptyText && missing(operand, path)) {
            return "";
        }
        if (operand.parameter()) {
            return ":" + operand.text();
        }
        ValueParser.Result value = Literals.parse(type, operand.text());
        if (!value.isValid()) {
            error(path, value.reason());
            return "";
        }
        return Literals.write(dialect, value.value());
    }

    /** 一部の文字で探す形。値の中の記号は、そのままの文字として探す。 */
    private String pattern(Operand operand, boolean before, boolean after, String path) {
        if (missing(operand, path)) {
            return "";
        }
        if (!operand.parameter()) {
            ValueParser.Result value = Literals.parse(ValueType.STRING, operand.text());
            if (!value.isValid()) {
                error(path, value.reason());
                return "";
            }
            String text = operand.text();
            boolean escape = text.chars().anyMatch(c -> "%_!\\".indexOf(c) >= 0);
            String escaped = escape ? text.replace("!", "!!").replace("%", "!%").replace("_", "!_") : text;
            return dialect.stringLiteral((before ? "%" : "") + escaped + (after ? "%" : ""))
                    + (escape ? " ESCAPE '!'" : "");
        }
        List<String> parts = new ArrayList<>();
        if (before) {
            parts.add("'%'");
        }
        parts.add(":" + operand.text());
        if (after) {
            parts.add("'%'");
        }
        // PostgreSQL の CONCAT は、型の分からないパラメータを受け取れない。MySQL の || は「または」
        return dialect.catalogIsSchema()
                ? parts.stream().collect(Collectors.joining(", ", "CONCAT(", ")"))
                : String.join(" || ", parts);
    }

    private void limit(List<String> lines, QueryModel model) {
        if (model.limit() != null && model.limit() < 0) {
            error("limit", FieldError.OUT_OF_RANGE);
        }
        if (model.offset() != null && model.offset() < 0) {
            error("offset", FieldError.OUT_OF_RANGE);
        }
        if (model.limit() != null) {
            lines.add("LIMIT " + model.limit());
        } else if (model.offset() != null && dialect.catalogIsSchema()) {
            lines.add("LIMIT " + ALL_ROWS);
        }
        if (model.offset() != null) {
            lines.add("OFFSET " + model.offset());
        }
    }
}
