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
package cherry.mastermeister.connection.sql;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.connection.dialect.Dialect;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.BooleanValue;
import net.sf.jsqlparser.expression.CaseExpression;
import net.sf.jsqlparser.expression.CastExpression;
import net.sf.jsqlparser.expression.DateTimeLiteralExpression;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExtractExpression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.NullValue;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.TimeKeyExpression;
import net.sf.jsqlparser.expression.TrimFunction;
import net.sf.jsqlparser.expression.WhenClause;
import net.sf.jsqlparser.expression.operators.arithmetic.Addition;
import net.sf.jsqlparser.expression.operators.arithmetic.Concat;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.expression.operators.arithmetic.Multiplication;
import net.sf.jsqlparser.expression.operators.arithmetic.Subtraction;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.LikeExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.expression.operators.relational.MinorThanEquals;
import net.sf.jsqlparser.expression.operators.relational.NamedExpressionList;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;

/**
 * 利用者が書いた {@code WHERE} と {@code ORDER BY} の中身を確かめる（REC-013）。
 *
 * <p>元の文字列は SQL につながない。解析した木を、許したものだけで組み立て直し、それを使う。知らないものは、あれば必ず断る。
 */
public final class ConditionParser {

    /** 断る理由。token は、どこのことかを示す文字（列や関数の名前など） */
    public enum Reason {
        SYNTAX,
        TOO_LONG,
        COMMENT,
        MULTIPLE_STATEMENTS,
        UNKNOWN_COLUMN,
        FUNCTION,
        SUBQUERY,
        UNSUPPORTED
    }

    private static final int MAX_LENGTH = 4000;
    private static final int MAX_DEPTH = 40;

    private static final Set<String> FUNCTIONS = Set.of(
            "LOWER",
            "UPPER",
            "TRIM",
            "LENGTH",
            "CHAR_LENGTH",
            "SUBSTRING",
            "CONCAT",
            "COALESCE",
            "NULLIF",
            "ABS",
            "ROUND",
            "FLOOR",
            "CEIL",
            "MOD",
            "YEAR",
            "MONTH",
            "DAY",
            "NOW");

    private static final Map<Class<? extends BinaryExpression>, String> OPERATORS = Map.ofEntries(
            Map.entry(AndExpression.class, "AND"),
            Map.entry(OrExpression.class, "OR"),
            Map.entry(EqualsTo.class, "="),
            Map.entry(NotEqualsTo.class, "<>"),
            Map.entry(GreaterThan.class, ">"),
            Map.entry(GreaterThanEquals.class, ">="),
            Map.entry(MinorThan.class, "<"),
            Map.entry(MinorThanEquals.class, "<="),
            Map.entry(Addition.class, "+"),
            Map.entry(Subtraction.class, "-"),
            Map.entry(Multiplication.class, "*"),
            Map.entry(Division.class, "/"));

    private static final Pattern TIME_KEY = Pattern.compile("(?i)CURRENT_(DATE|TIMESTAMP)(\\(\\))?");
    private static final Pattern DATE_LITERAL = Pattern.compile("'[0-9:. TZ+-]{1,40}'");
    private static final Pattern NUMBER =
            Pattern.compile("[0-9]+(\\.[0-9]*)?([eE][+-]?[0-9]{1,3})?|\\.[0-9]+([eE][+-]?[0-9]{1,3})?");
    /** 型の名前と、長さや桁数 */
    private static final Pattern TYPE =
            Pattern.compile("([A-Za-z][A-Za-z0-9 ]{0,40}?)( ?\\( ?[0-9]{1,5}( ?, ?[0-9]{1,5})? ?\\))?");

    /** 型の名前に使える語。PostgreSQL の regclass のような、見えないテーブルがあるかを調べられる型は入れない */
    private static final Set<String> TYPE_WORDS = Set.of(
            "CHAR",
            "CHARACTER",
            "VARYING",
            "VARCHAR",
            "NCHAR",
            "NVARCHAR",
            "TEXT",
            "SMALLINT",
            "INT",
            "INTEGER",
            "BIGINT",
            "TINYINT",
            "SIGNED",
            "UNSIGNED",
            "DECIMAL",
            "NUMERIC",
            "REAL",
            "FLOAT",
            "DOUBLE",
            "PRECISION",
            "BOOLEAN",
            "DATE",
            "TIME",
            "DATETIME",
            "TIMESTAMP",
            "WITH",
            "WITHOUT",
            "ZONE",
            "UUID");

    private static final Pattern FIELD = Pattern.compile("[A-Za-z]{1,20}");

    private final Dialect dialect;
    /** 使える列の名前。見えない列は入れない */
    private final Set<String> columns;

    private int depth;
    /** 切り出した文字の値 */
    private final List<String> literals = new ArrayList<>();

    public ConditionParser(Dialect dialect, Collection<String> columns) {
        this.dialect = dialect;
        this.columns = Set.copyOf(columns);
    }

    private static ApiException reject(Reason reason, String token) {
        // 切り出した値の印は見せない
        String clean = token.replaceAll(MARK + "[0-9]+", "…");
        String shown = clean.length() > 100 ? clean.substring(0, 100) + "…" : clean;
        return new ApiException(
                ErrorCode.SQL_REJECTED, List.of(), Map.of("reason", reason.name(), "token", shown), null);
    }

    /** @return 組み立て直した条件 */
    public String where(String text) {
        String scanned = scan(text);
        try {
            return write(CCJSqlParserUtil.parseCondExpression(scanned, false, parser -> parser.withTimeOut(2000)));
        } catch (JSQLParserException | StackOverflowError e) {
            throw reject(Reason.SYNTAX, "");
        }
    }

    /** @return 組み立て直した並び。{@code ORDER BY} は含まない */
    public String orderBy(String text) {
        String scanned = scan(text);
        List<OrderByElement> elements;
        try {
            Select select = (Select)
                    CCJSqlParserUtil.parse("SELECT 1 FROM t ORDER BY " + scanned, parser -> parser.withTimeOut(2000));
            PlainSelect plain = select.getPlainSelect();
            elements = plain.getOrderByElements();
            // 並びの後ろに、ほかの句（LIMIT など）を書いていないか
            PlainSelect only = (PlainSelect) CCJSqlParserUtil.parse("SELECT 1 FROM t");
            only.setOrderByElements(elements);
            if (!only.toString().equals(plain.toString())) {
                throw reject(Reason.UNSUPPORTED, "");
            }
        } catch (JSQLParserException | ClassCastException | StackOverflowError e) {
            throw reject(Reason.SYNTAX, "");
        }
        List<String> parts = new ArrayList<>();
        for (OrderByElement element : elements) {
            if (element.getWithFill() != null || element.isMysqlWithRollup()) {
                throw reject(Reason.UNSUPPORTED, element.toString());
            }
            String part = write(element.getExpression()) + (element.isAsc() ? " ASC" : " DESC");
            if (element.getNullOrdering() != null) {
                part += element.getNullOrdering() == OrderByElement.NullOrdering.NULLS_FIRST
                        ? " NULLS FIRST"
                        : " NULLS LAST";
            }
            parts.add(part);
        }
        return String.join(", ", parts);
    }

    /** 切り出した文字の値の代わりに置く印。利用者が書いた中にあれば断る */
    private static final char MARK = '\u0001';

    /**
     * 解析の前に、長さ・コメント・文の区切り・かっこの深さを見る。引用符の中は見ない。
     *
     * <p>解析器は、バックスラッシュの後ろに引用符が続く文字を読めない。そのため、バックスラッシュを含む文字の値は、ここで切り出して印に置き換える。
     *
     * @return 解析器に渡す文字列
     */
    private String scan(String text) {
        if (text.length() > MAX_LENGTH) {
            throw reject(Reason.TOO_LONG, "");
        }
        if (text.indexOf('\0') >= 0 || text.indexOf(MARK) >= 0) {
            throw reject(Reason.SYNTAX, "");
        }
        StringBuilder result = new StringBuilder();
        int nesting = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                int end = endOfQuote(text, i);
                String quoted = text.substring(i, end);
                if (c == '\'' && quoted.indexOf('\\') >= 0) {
                    literals.add(quoted.substring(1, quoted.length() - 1).replace("''", "'"));
                    quoted = "'" + MARK + (literals.size() - 1) + "'";
                }
                result.append(quoted);
                i = end;
                continue;
            }
            String two = text.substring(i, Math.min(i + 2, text.length()));
            if (two.equals("--") || two.equals("/*") || c == '#') {
                throw reject(Reason.COMMENT, two);
            }
            if (c == ';') {
                throw reject(Reason.MULTIPLE_STATEMENTS, ";");
            }
            nesting += c == '(' ? 1 : c == ')' ? -1 : 0;
            if (nesting > MAX_DEPTH) {
                throw reject(Reason.UNSUPPORTED, "(");
            }
            result.append(c);
            i++;
        }
        return result.toString();
    }

    /** 引用符で始まる部分の終わり。中の引用符は、2つ続けて書く（標準の SQL） */
    private static int endOfQuote(String text, int start) {
        char quote = text.charAt(start);
        int i = start + 1;
        while (i < text.length()) {
            if (text.charAt(i) != quote) {
                i++;
            } else if (i + 1 < text.length() && text.charAt(i + 1) == quote) {
                i += 2;
            } else {
                return i + 1;
            }
        }
        throw reject(Reason.SYNTAX, "");
    }

    private String write(Expression expression) {
        if (++depth > 500) {
            throw reject(Reason.UNSUPPORTED, "");
        }
        try {
            return switch (expression) {
                case Column column -> column(column);
                case StringValue string -> string(string);
                case LongValue number -> number(number.getStringValue());
                case DoubleValue number -> number(number.toString());
                case BooleanValue bool -> bool.getValue() ? "TRUE" : "FALSE";
                case NullValue _ -> "NULL";
                case DateTimeLiteralExpression literal -> dateTime(literal);
                case TimeKeyExpression key
                when TIME_KEY.matcher(key.getStringValue()).matches() ->
                    key.getStringValue().replace("()", "").toUpperCase(Locale.ROOT);
                case SignedExpression signed
                when signed.getSign() == '-' || signed.getSign() == '+' ->
                    "(" + signed.getSign() + write(signed.getExpression()) + ")";
                case NotExpression not when !not.isExclamationMark() -> "(NOT " + write(not.getExpression()) + ")";
                case LikeExpression like -> like(like);
                case InExpression in -> in(in);
                case Between between
                when !between.isUsingSymmetric() && !between.isUsingAsymmetric() ->
                    "(" + write(between.getLeftExpression()) + (between.isNot() ? " NOT" : "") + " BETWEEN "
                            + write(between.getBetweenExpressionStart()) + " AND "
                            + write(between.getBetweenExpressionEnd()) + ")";
                case IsNullExpression isNull ->
                    "(" + write(isNull.getLeftExpression())
                            + (isNull.isNot() || isNull.isUseNotNull() ? " IS NOT NULL)" : " IS NULL)");
                case CaseExpression caseWhen -> caseWhen(caseWhen);
                case CastExpression cast -> cast(cast);
                case ExtractExpression extract
                when FIELD.matcher(extract.getName()).matches() ->
                    "EXTRACT(" + extract.getName() + " FROM " + write(extract.getExpression()) + ")";
                case TrimFunction trim
                when trim.getTrimSpecification() == null && trim.getFromExpression() == null ->
                    "TRIM(" + write(trim.getExpression()) + ")";
                case Function function -> function(function);
                case ParenthesedSelect select -> throw reject(Reason.SUBQUERY, select.toString());
                case Select select -> throw reject(Reason.SUBQUERY, select.toString());
                case ParenthesedExpressionList<?> list when list.size() == 1 -> "(" + write(list.getFirst()) + ")";
                case Concat concat ->
                    dialect.concat(write(concat.getLeftExpression()), write(concat.getRightExpression()));
                case BinaryExpression binary
                when OPERATORS.containsKey(binary.getClass()) ->
                    "(" + write(binary.getLeftExpression()) + " " + OPERATORS.get(binary.getClass()) + " "
                            + write(binary.getRightExpression()) + ")";
                default -> throw reject(Reason.UNSUPPORTED, expression.toString());
            };
        } finally {
            depth--;
        }
    }

    /** 見えない列と、無い列を区別しない。 */
    private String column(Column column) {
        String written = column.getColumnName();
        if (column.getTable() != null && column.getTable().getName() != null) {
            throw reject(Reason.UNKNOWN_COLUMN, column.toString());
        }
        boolean quoted = written.length() > 2 && "\"`".indexOf(written.charAt(0)) >= 0;
        if (quoted) {
            String quote = written.substring(0, 1);
            String name = written.substring(1, written.length() - 1).replace(quote + quote, quote);
            if (columns.contains(name)) {
                return dialect.quote(name);
            }
            throw reject(Reason.UNKNOWN_COLUMN, name);
        }
        if (columns.contains(written)) {
            return dialect.quote(written);
        }
        List<String> similar =
                columns.stream().filter(name -> name.equalsIgnoreCase(written)).toList();
        if (similar.size() == 1) {
            return dialect.quote(similar.getFirst());
        }
        throw reject(Reason.UNKNOWN_COLUMN, written);
    }

    private String string(StringValue string) {
        if (string.getPrefix() != null || !"'".equals(string.getQuoteStr())) {
            throw reject(Reason.UNSUPPORTED, string.toString());
        }
        String value = string.getValue();
        return dialect.stringLiteral(
                !value.isEmpty() && value.charAt(0) == MARK
                        ? literals.get(Integer.parseInt(value.substring(1)))
                        : value.replace("''", "'"));
    }

    private static String number(String text) {
        if (!NUMBER.matcher(text).matches()) {
            throw reject(Reason.UNSUPPORTED, text);
        }
        return text;
    }

    private static String dateTime(DateTimeLiteralExpression literal) {
        String type = String.valueOf(literal.getType());
        if (!Set.of("DATE", "TIME", "TIMESTAMP").contains(type)
                || !DATE_LITERAL.matcher(literal.getValue()).matches()) {
            throw reject(Reason.UNSUPPORTED, literal.toString());
        }
        return type + " " + literal.getValue();
    }

    private String like(LikeExpression like) {
        if (like.getLikeKeyWord() != LikeExpression.KeyWord.LIKE || like.isUseBinary()) {
            throw reject(Reason.UNSUPPORTED, like.toString());
        }
        return "(" + write(like.getLeftExpression()) + (like.isNot() ? " NOT" : "") + " LIKE "
                + write(like.getRightExpression())
                + (like.getEscape() == null ? "" : " ESCAPE " + write(like.getEscape())) + ")";
    }

    private String in(InExpression in) {
        if (in.getRightExpression() instanceof ParenthesedExpressionList<?> list && !list.isEmpty() && !in.isGlobal()) {
            return "(" + write(in.getLeftExpression()) + (in.isNot() ? " NOT" : "") + " IN ("
                    + list.stream().map(this::write).collect(Collectors.joining(", ")) + "))";
        }
        if (in.getRightExpression() instanceof Select select) {
            throw reject(Reason.SUBQUERY, select.toString());
        }
        throw reject(Reason.UNSUPPORTED, in.toString());
    }

    private String caseWhen(CaseExpression expression) {
        StringBuilder result = new StringBuilder("CASE");
        if (expression.getSwitchExpression() != null) {
            result.append(' ').append(write(expression.getSwitchExpression()));
        }
        for (WhenClause when : expression.getWhenClauses()) {
            result.append(" WHEN ")
                    .append(write(when.getWhenExpression()))
                    .append(" THEN ")
                    .append(write(when.getThenExpression()));
        }
        if (expression.getElseExpression() != null) {
            result.append(" ELSE ").append(write(expression.getElseExpression()));
        }
        return result.append(" END").toString();
    }

    private String cast(CastExpression cast) {
        String type = cast.getColDataType() == null ? "" : cast.getColDataType().toString();
        Matcher name = TYPE.matcher(type);
        if (!name.matches()
                || !TYPE_WORDS.containsAll(
                        List.of(name.group(1).strip().toUpperCase(Locale.ROOT).split(" +")))
                || cast.getFormat() != null
                || cast.isImplicitCast()
                || !"CAST".equalsIgnoreCase(cast.keyword)) {
            throw reject(Reason.UNSUPPORTED, cast.toString());
        }
        return "CAST(" + write(cast.getLeftExpression()) + " AS " + type + ")";
    }

    private String function(Function function) {
        String name = String.valueOf(function.getName()).toUpperCase(Locale.ROOT);
        if (!FUNCTIONS.contains(name)) {
            throw reject(Reason.FUNCTION, String.valueOf(function.getName()));
        }
        ExpressionList<?> parameters = function.getParameters();
        String arguments =
                parameters == null ? "" : parameters.stream().map(this::write).collect(Collectors.joining(", "));
        // 書き直した形と同じにならないもの（DISTINCT・OVER・ORDER BY など）は、知らない指定が付いている
        Function plain = new Function();
        plain.setName(function.getName());
        plain.setParameters(parameters == null ? new ExpressionList<>() : parameters);
        if (parameters instanceof NamedExpressionList<?> || !plain.toString().equals(function.toString())) {
            throw reject(Reason.UNSUPPORTED, function.toString());
        }
        return name + "(" + arguments + ")";
    }
}
