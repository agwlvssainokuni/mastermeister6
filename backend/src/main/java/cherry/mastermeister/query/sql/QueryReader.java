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

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.connection.value.ValueReader;
import cherry.mastermeister.query.sql.QueryChecker.Analysis;
import cherry.mastermeister.query.sql.QueryModel.Aggregate;
import cherry.mastermeister.query.sql.QueryModel.ColumnRef;
import cherry.mastermeister.query.sql.QueryModel.Condition;
import cherry.mastermeister.query.sql.QueryModel.Item;
import cherry.mastermeister.query.sql.QueryModel.JoinKind;
import cherry.mastermeister.query.sql.QueryModel.On;
import cherry.mastermeister.query.sql.QueryModel.Operand;
import cherry.mastermeister.query.sql.QueryModel.Operator;
import cherry.mastermeister.query.sql.QueryModel.Order;
import cherry.mastermeister.query.sql.QueryModel.Source;
import cherry.mastermeister.query.sql.QueryModel.Term;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.BooleanValue;
import net.sf.jsqlparser.expression.CastExpression;
import net.sf.jsqlparser.expression.DateTimeLiteralExpression;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.operators.arithmetic.Concat;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.ComparisonOperator;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.LikeExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.expression.operators.relational.MinorThanEquals;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;

/** SQL を、ビルダーで組み立てた内容に戻す（QRY-022）。表せないところが1つでもあれば、全体を断る。 */
public final class QueryReader {

    private final QueryScope scope;
    private final Dialect dialect;
    private final Analysis analysis;
    private final Map<String, TableMeta> tables = new LinkedHashMap<>();
    /** 見出しの名前ごとの列。並びで使える */
    private final Map<String, Term> labels = new LinkedHashMap<>();

    private QueryReader(QueryScope scope, Analysis analysis) {
        this.scope = scope;
        this.dialect = scope.dialect();
        this.analysis = analysis;
    }

    public static QueryModel read(String sql, QueryScope scope) {
        Analysis analysis = QueryChecker.analyze(sql, scope);
        return new QueryReader(scope, analysis).read(analysis.select());
    }

    private QueryModel read(Select select) {
        if (select instanceof SetOperationList list) {
            throw analysis.notBuildable(
                    list, list.getOperations().getFirst().toString().strip());
        }
        if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
            throw analysis.notBuildable(select, "WITH");
        }
        if (!(select instanceof PlainSelect plain)) {
            throw analysis.notBuildable(select);
        }
        checkOnlyKnown(plain);
        List<Source> sources = sources(plain);
        List<Item> items = items(plain);
        List<ColumnRef> groupBy = groupBy(plain.getGroupBy());
        List<Condition> where = new ArrayList<>();
        conditions(plain.getWhere(), false, where);
        List<Condition> having = new ArrayList<>();
        conditions(plain.getHaving(), true, having);
        return new QueryModel(
                sources,
                plain.getDistinct() != null,
                items,
                where,
                groupBy,
                having,
                orderBy(plain.getOrderByElements()),
                limit(plain.getLimit()),
                offset(plain));
    }

    /** 知っている部分だけで組み直し、元と同じになるかを見る。違えば、知らない指定が付いている。 */
    private void checkOnlyKnown(PlainSelect plain) {
        PlainSelect known = new PlainSelect();
        known.setDistinct(plain.getDistinct());
        known.setSelectItems(plain.getSelectItems());
        known.setFromItem(plain.getFromItem());
        known.setJoins(plain.getJoins());
        known.setWhere(plain.getWhere());
        known.setGroupByElement(plain.getGroupBy());
        known.setHaving(plain.getHaving());
        known.setOrderByElements(plain.getOrderByElements());
        known.setLimit(plain.getLimit());
        known.setOffset(plain.getOffset());
        boolean plainDistinct = plain.getDistinct() == null
                || plain.getDistinct().toString().strip().equalsIgnoreCase("DISTINCT");
        if (!known.toString().equals(plain.toString()) || !plainDistinct) {
            throw analysis.notBuildable(plain);
        }
    }

    // ---- テーブル

    private List<Source> sources(PlainSelect plain) {
        List<Source> result = new ArrayList<>();
        if (plain.getFromItem() == null) {
            throw analysis.notBuildable(plain);
        }
        result.add(source(plain.getFromItem(), null, List.of()));
        for (Join join : plain.getJoins() == null ? List.<Join>of() : plain.getJoins()) {
            Join known = new Join();
            known.setInner(join.isInner());
            known.setLeft(join.isLeft());
            known.setRight(join.isRight());
            known.setOuter(join.isOuter());
            known.setFromItem(join.getFromItem());
            known.setOnExpressions(join.getOnExpressions());
            if (!known.toString().equals(join.toString())
                    || join.getOnExpressions().size() != 1) {
                throw analysis.notBuildable(
                        join, join.isSimple() ? "," : join.toString().split(" ")[0]);
            }
            JoinKind kind = join.isLeft() ? JoinKind.LEFT : join.isRight() ? JoinKind.RIGHT : JoinKind.INNER;
            // つなぐ条件の中で、このテーブルの列も使える
            Source joined = source(join.getFromItem(), kind, List.of());
            List<On> on = new ArrayList<>();
            on(join.getOnExpressions().iterator().next(), on);
            result.add(new Source(joined.table(), joined.alias(), kind, on));
        }
        return result;
    }

    private Source source(FromItem item, JoinKind join, List<On> on) {
        if (!(item instanceof Table table)) {
            throw analysis.notBuildable(item);
        }
        TableMeta meta = analysis.table(table);
        boolean plain = meta != null
                && meta.schema().equals(scope.schema())
                && (table.getAlias() == null || table.getAlias().getAliasColumns() == null);
        String alias = !plain
                ? null
                : table.getAlias() == null
                        ? meta.name()
                        : analysis.name(table.getAlias().getName());
        if (alias == null || tables.putIfAbsent(alias, meta) != null) {
            throw analysis.notBuildable(table);
        }
        return new Source(meta.name(), alias, join, on);
    }

    private void on(Expression expression, List<On> result) {
        switch (unwrap(expression)) {
            case AndExpression and
            when !and.isUseOperator() -> {
                on(and.getLeftExpression(), result);
                on(and.getRightExpression(), result);
            }
            case EqualsTo equals
            when equals.getLeftExpression() instanceof Column left
                    && equals.getRightExpression() instanceof Column right ->
                result.add(new On(column(left), column(right)));
            default -> throw unsupported(expression);
        }
    }

    // ---- 列

    private boolean sameName(String a, String b) {
        return dialect.catalogIsSchema() ? a.equalsIgnoreCase(b) : a.equals(b);
    }

    private ColumnRef column(Column column) {
        String name = analysis.name(column.getColumnName());
        String alias = column.getTable() == null || column.getTable().getName() == null
                ? null
                : analysis.name(column.getTable().getName());
        List<ColumnRef> found = new ArrayList<>();
        tables.forEach((key, table) -> {
            if (alias == null || sameName(key, alias)) {
                table.columns().stream()
                        .filter(meta -> sameName(meta.name(), name))
                        .forEach(meta -> found.add(new ColumnRef(key, meta.name())));
            }
        });
        if (found.size() != 1 || (column.getTable() != null && column.getTable().getSchemaName() != null)) {
            throw analysis.notBuildable(column);
        }
        return found.getFirst();
    }

    private ColumnMeta metaOf(ColumnRef ref) {
        return tables.get(ref.alias()).column(ref.column()).orElseThrow();
    }

    private static Expression unwrap(Expression expression) {
        return expression instanceof ParenthesedExpressionList<?> list && list.size() == 1
                ? unwrap(list.getFirst())
                : expression;
    }

    private Term term(Expression expression) {
        return switch (unwrap(expression)) {
            case Column column -> new Term(null, false, column(column));
            case Function function -> aggregate(function);
            default -> throw unsupported(expression);
        };
    }

    private Term aggregate(Function function) {
        Aggregate kind;
        try {
            kind = Aggregate.valueOf(String.valueOf(function.getName()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw analysis.notBuildable(function, String.valueOf(function.getName()));
        }
        ExpressionList<?> parameters = function.getParameters();
        Function known = new Function();
        known.setName(function.getName());
        known.setParameters(parameters);
        known.setDistinct(function.isDistinct());
        if (parameters == null || parameters.size() != 1 || !known.toString().equals(function.toString())) {
            throw analysis.notBuildable(function, function.getName());
        }
        Expression only = parameters.getFirst();
        if (only instanceof AllColumns && kind == Aggregate.COUNT && !function.isDistinct()) {
            return new Term(kind, false, null);
        }
        if (only instanceof Column column) {
            return new Term(kind, function.isDistinct(), column(column));
        }
        throw analysis.notBuildable(function, function.getName());
    }

    private List<Item> items(PlainSelect plain) {
        List<Item> result = new ArrayList<>();
        for (SelectItem<?> item : plain.getSelectItems()) {
            Expression expression = item.getExpression();
            if (expression instanceof AllTableColumns all) {
                if (!all.toString().equals(all.getTable() + ".*")) {
                    throw analysis.notBuildable(all);
                }
                String alias = analysis.name(all.getTable().getName());
                String key = tables.keySet().stream()
                        .filter(name -> sameName(name, alias))
                        .findFirst()
                        .orElseThrow(() -> analysis.notBuildable(all));
                addAll(key, result);
            } else if (expression instanceof AllColumns all) {
                if (!all.toString().equals("*")) {
                    throw analysis.notBuildable(all);
                }
                tables.keySet().forEach(key -> addAll(key, result));
            } else {
                Term term = term(expression);
                String label = item.getAlias() == null ? null : label(item);
                if (label != null) {
                    labels.put(label, term);
                }
                result.add(new Item(term, label));
            }
        }
        return result;
    }

    private String label(SelectItem<?> item) {
        if (item.getAlias().getAliasColumns() != null) {
            throw analysis.notBuildable(item);
        }
        return analysis.name(item.getAlias().getName());
    }

    private void addAll(String alias, List<Item> result) {
        tables.get(alias)
                .columns()
                .forEach(column ->
                        result.add(new Item(new Term(null, false, new ColumnRef(alias, column.name())), null)));
    }

    private List<ColumnRef> groupBy(GroupByElement groupBy) {
        List<ColumnRef> result = new ArrayList<>();
        if (groupBy == null) {
            return result;
        }
        GroupByElement known = new GroupByElement();
        known.setGroupByExpressions(groupBy.getGroupByExpressionList());
        if (!known.toString().equals(groupBy.toString())) {
            throw analysis.notBuildable(groupBy, "GROUP BY");
        }
        for (Object expression : groupBy.getGroupByExpressionList()) {
            if (!(expression instanceof Expression e && unwrap(e) instanceof Column column)) {
                throw unsupported((Expression) expression);
            }
            result.add(column(column));
        }
        return result;
    }

    private List<Order> orderBy(List<OrderByElement> elements) {
        List<Order> result = new ArrayList<>();
        for (OrderByElement element : elements == null ? List.<OrderByElement>of() : elements) {
            if (element.getNullOrdering() != null || element.getWithFill() != null || element.isMysqlWithRollup()) {
                throw analysis.notBuildable(element);
            }
            // 並びでは、見出しの名前が列の名前より優先される
            Term labeled = element.getExpression() instanceof Column column
                            && (column.getTable() == null || column.getTable().getName() == null)
                    ? labels.get(analysis.name(column.getColumnName()))
                    : null;
            result.add(new Order(labeled == null ? term(element.getExpression()) : labeled, !element.isAsc()));
        }
        return result;
    }

    // ---- 条件

    private RuntimeException unsupported(Expression expression) {
        String token = switch (expression) {
            case OrExpression _ -> "OR";
            case AnalyticExpression _ -> "OVER";
            case Select _ -> "SELECT";
            case ParenthesedExpressionList<?> list when list.size() == 1 -> null;
            default -> "";
        };
        if (token == null) {
            return unsupported(((ParenthesedExpressionList<?>) expression).getFirst());
        }
        return token.isEmpty() ? analysis.notBuildable(expression) : analysis.notBuildable(expression, token);
    }

    private void conditions(Expression expression, boolean aggregated, List<Condition> result) {
        if (expression == null) {
            return;
        }
        Expression bare = unwrap(expression);
        if (bare instanceof AndExpression and && !and.isUseOperator()) {
            conditions(and.getLeftExpression(), aggregated, result);
            conditions(and.getRightExpression(), aggregated, result);
            return;
        }
        Condition condition = condition(bare);
        boolean hasFunction = condition.term().function() != null;
        if (hasFunction != aggregated || !QueryBuilder.allows(typeOf(condition.term()), condition.operator())) {
            throw unsupported(bare);
        }
        result.add(condition);
    }

    private ValueType typeOf(Term term) {
        return term.column() == null ? ValueType.INTEGER : QueryBuilder.typeOf(term, metaOf(term.column()));
    }

    private Condition condition(Expression expression) {
        return switch (expression) {
            case IsNullExpression isNull ->
                new Condition(
                        term(isNull.getLeftExpression()),
                        isNull.isNot() || isNull.isUseNotNull() ? Operator.IS_NOT_NULL : Operator.IS_NULL,
                        List.of());
            case Between between
            when !between.isNot() && !between.isUsingSymmetric() && !between.isUsingAsymmetric() -> {
                Term term = term(between.getLeftExpression());
                yield new Condition(
                        term,
                        Operator.BETWEEN,
                        List.of(
                                operand(between.getBetweenExpressionStart(), term),
                                operand(between.getBetweenExpressionEnd(), term)));
            }
            case InExpression in
            when !in.isNot()
                    && !in.isGlobal()
                    && in.getRightExpression() instanceof ParenthesedExpressionList<?> list -> {
                Term term = term(in.getLeftExpression());
                yield new Condition(
                        term,
                        Operator.IN,
                        list.stream().map(value -> operand(value, term)).toList());
            }
            case LikeExpression like
            when like.getLikeKeyWord() == LikeExpression.KeyWord.LIKE && !like.isUseBinary() -> like(like);
            case ComparisonOperator comparison -> {
                Operator operator = switch (comparison) {
                    case EqualsTo _ -> Operator.EQ;
                    case NotEqualsTo _ -> Operator.NE;
                    case MinorThan _ -> Operator.LT;
                    case MinorThanEquals _ -> Operator.LE;
                    case GreaterThan _ -> Operator.GT;
                    case GreaterThanEquals _ -> Operator.GE;
                    default -> throw unsupported(expression);
                };
                Term term = term(comparison.getLeftExpression());
                yield new Condition(term, operator, List.of(operand(comparison.getRightExpression(), term)));
            }
            default -> throw unsupported(expression);
        };
    }

    private Operand operand(Expression expression, Term term) {
        Expression bare = unwrap(expression);
        if (bare instanceof JdbcNamedParameter parameter) {
            return new Operand(true, analysis.parameter(parameter.getName()));
        }
        ValueType type = typeOf(term);
        String text = switch (bare) {
            case LongValue number -> number.getStringValue();
            case DoubleValue number -> number.toString();
            case SignedExpression signed
            when signed.getSign() == '-'
                    && (signed.getExpression() instanceof LongValue || signed.getExpression() instanceof DoubleValue) ->
                "-" + signed.getExpression();
            case BooleanValue bool -> String.valueOf(bool.getValue());
            case StringValue string -> analysis.string(string.toString());
            case DateTimeLiteralExpression literal -> dateTime(literal, type);
            case CastExpression cast
            when cast.getLeftExpression() instanceof StringValue string
                    && cast.getColDataType() != null
                    && Literals.INSTANT_TYPE.equalsIgnoreCase(
                            cast.getColDataType().toString()) -> analysis.string(string.toString());
            default -> throw unsupported(expression);
        };
        boolean quoted =
                !(bare instanceof LongValue || bare instanceof DoubleValue || bare instanceof SignedExpression);
        var parsed = text == null ? null : Literals.parse(type, text);
        // 文字の列を数と比べると、DB が型を変えて比べる。ビルダーの「等しい」とは意味が違う
        boolean number = type == ValueType.INTEGER || type == ValueType.DECIMAL;
        if (parsed == null || parsed.value() == null || (!quoted && !number)) {
            throw unsupported(expression);
        }
        return new Operand(false, ValueReader.format(parsed.value()));
    }

    /** 時点の列と比べる {@code TIMESTAMP '…'} は、MySQL では UTC の日時。ほかの DB では、時差が無いので決まらない。 */
    private String dateTime(DateTimeLiteralExpression literal, ValueType type) {
        String text = analysis.string(literal.getValue());
        if (type != ValueType.DATETIME_TZ) {
            return text;
        }
        return dialect.catalogIsSchema() ? text.replace(' ', 'T') + "Z" : null;
    }

    // ---- LIKE

    private Condition like(LikeExpression like) {
        Term term = term(like.getLeftExpression());
        Expression right = unwrap(like.getRightExpression());
        List<Expression> parts = new ArrayList<>();
        if (right instanceof Function function
                && "CONCAT".equalsIgnoreCase(function.getName())
                && function.getParameters() != null) {
            function.getParameters().forEach(parts::add);
        } else {
            flatten(right, parts);
        }
        boolean before;
        boolean after;
        Operand value;
        if (parts.size() == 1 && right instanceof StringValue string) {
            String escape = like.getEscape() instanceof StringValue text ? analysis.string(text.toString()) : null;
            if (like.getEscape() != null && !"!".equals(escape)) {
                throw analysis.notBuildable(like, "ESCAPE");
            }
            String pattern = analysis.string(string.toString());
            before = pattern.startsWith("%");
            after = endsWithWildcard(pattern, escape != null) && pattern.length() > (before ? 1 : 0);
            String inner = pattern.substring(before ? 1 : 0, pattern.length() - (after ? 1 : 0));
            value = new Operand(false, unescape(like, inner, escape != null));
        } else {
            int middle = parts.size() == 1 ? 0 : isWildcard(parts.getFirst()) ? 1 : 0;
            before = middle == 1;
            after = parts.size() == middle + 2 && isWildcard(parts.getLast());
            if (like.getEscape() != null
                    || parts.size() != 1 + (before ? 1 : 0) + (after ? 1 : 0)
                    || !(parts.get(middle) instanceof JdbcNamedParameter parameter)) {
                throw analysis.notBuildable(like, "LIKE");
            }
            value = new Operand(true, analysis.parameter(parameter.getName()));
        }
        Operator operator = before && after
                ? (like.isNot() ? Operator.NOT_CONTAINS : Operator.CONTAINS)
                : like.isNot() || (!before && !after) ? null : before ? Operator.ENDS_WITH : Operator.STARTS_WITH;
        if (operator == null || value.text().isEmpty()) {
            throw analysis.notBuildable(like, like.isNot() ? "NOT LIKE" : "LIKE");
        }
        return new Condition(term, operator, List.of(value));
    }

    private static void flatten(Expression expression, List<Expression> parts) {
        if (expression instanceof Concat concat) {
            flatten(concat.getLeftExpression(), parts);
            flatten(concat.getRightExpression(), parts);
        } else {
            parts.add(expression);
        }
    }

    private boolean isWildcard(Expression expression) {
        return expression instanceof StringValue string
                && analysis.string(string.toString()).equals("%");
    }

    /** 終わりの {@code %} が、打ち消されていないか */
    private static boolean endsWithWildcard(String pattern, boolean escaped) {
        if (!pattern.endsWith("%")) {
            return false;
        }
        int marks = 0;
        for (int i = pattern.length() - 2; escaped && i >= 0 && pattern.charAt(i) == '!'; i--) {
            marks++;
        }
        return marks % 2 == 0;
    }

    /** 途中に記号としての {@code %}・{@code _} があれば、ビルダーでは表せない。 */
    private String unescape(LikeExpression like, String text, boolean escaped) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped && c == '!' && i + 1 < text.length()) {
                result.append(text.charAt(++i));
            } else if (c == '%' || c == '_' || c == '!' && escaped || c == '\\' && !escaped) {
                throw analysis.notBuildable(like, "LIKE");
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    // ---- 件数

    private Integer number(Expression expression) {
        if (!(expression instanceof LongValue value)) {
            throw unsupported(expression);
        }
        try {
            return Integer.valueOf(value.getStringValue());
        } catch (NumberFormatException e) {
            throw analysis.notBuildable(value);
        }
    }

    private Integer limit(Limit limit) {
        if (limit == null
                || (limit.getRowCount() instanceof LongValue value
                        && value.getStringValue().equals(QueryBuilder.ALL_ROWS))) {
            return null;
        }
        if (limit.getByExpressions() != null || limit.getRowCount() == null) {
            throw analysis.notBuildable(limit, "LIMIT");
        }
        return number(limit.getRowCount());
    }

    private Integer offset(PlainSelect plain) {
        if (plain.getLimit() != null && plain.getLimit().getOffset() != null) {
            return number(plain.getLimit().getOffset());
        }
        if (plain.getOffset() == null) {
            return null;
        }
        if (plain.getOffset().getOffsetParam() != null) {
            throw analysis.notBuildable(plain.getOffset(), "OFFSET");
        }
        return number(plain.getOffset().getOffset());
    }
}
