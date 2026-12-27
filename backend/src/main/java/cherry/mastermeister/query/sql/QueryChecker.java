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
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.TableAccess;
import cherry.mastermeister.query.sql.CheckedQuery.Parameter;
import cherry.mastermeister.query.sql.CheckedQuery.Replacement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.parser.CCJSqlParserConstants;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.ParseException;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.create.table.ColDataType;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.TableStatement;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.select.WithItem;

/**
 * 利用者が書いた SQL が、読み取りだけで、使ってよいテーブルと関数だけを使っているかを確かめる（QRY-003〜005）。
 *
 * <p>知らないものは、必ず断る。木の要素はすべてたどり、知っている種類の一覧に無いものがあれば止める。
 */
public final class QueryChecker {

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final int MAX_LENGTH = 50_000;
    private static final int MAX_NESTING = 100;
    private static final int PARSE_TIMEOUT_MS = 5_000;

    /** 確かめ方を知っている要素（パッケージを除いた名前）。文や、名前だけでは中身が分からないものは入れない */
    private static final Set<String> KNOWN =
            new HashSet<>(Arrays.asList("""
            Alias Alias$AliasColumn
            AnalyticExpression FilterOverImpl WindowDefinition WindowElement WindowOffset WindowRange PartitionByClause
            OrderByClause
            AnyComparisonExpression ArrayConstructor ArrayExpression BooleanValue CaseExpression WhenClause
            CastExpression ColDataType CollateExpression DateTimeLiteralExpression DateUnitExpression DoubleValue
            ExtractExpression Function HexValue IntervalExpression IntervalQualifier JdbcNamedParameter LongValue
            MySQLGroupConcat NotExpression NullValue Parenthesis RangeExpression RowConstructor
            SignedExpression StringValue TimeKeyExpression TimezoneExpression TranscodingFunction TrimFunction
            JsonExpression JsonFunction JsonFunctionExpression JsonAggregateFunction JsonKeyValuePair JsonOperator
            Addition BitwiseAnd BitwiseLeftShift BitwiseOr BitwiseRightShift BitwiseXor Concat Division IntegerDivision
            Modulo Multiplication Subtraction
            AndExpression OrExpression XorExpression
            Between ContainedBy Contains DoubleAnd EqualsTo ExistsExpression ExpressionList GreaterThan
            GreaterThanEquals InExpression IsBooleanExpression IsDistinctExpression IsNullExpression
            IsUnknownExpression LikeExpression Matches MinorThan MinorThanEquals NamedExpressionList NotEqualsTo
            ParenthesedExpressionList Plus RegExpMatchOperator SimilarToExpression
            Column Table Database
            AllColumns AllTableColumns Distinct ExceptOp Fetch FunctionAllColumns GroupByElement IntersectOp Join
            LateralSubSelect Limit MinusOp Offset OrderByElement ParenthesedFromItem ParenthesedSelect PlainSelect
            SelectItem SetOperationList TableFunction UnionOp Values WithItem
            """.strip().split("\\s+")));

    /** 書き込みの文と、行を排他する指定 */
    private static final Set<String> WRITES = Set.of(
            "Insert",
            "Update",
            "Delete",
            "Upsert",
            "Merge",
            "ParenthesedInsert",
            "ParenthesedUpdate",
            "ParenthesedDelete",
            "MySqlSelectIntoClause",
            "ForUpdateClause");

    /** {@code FOR} の後ろにあれば、行の排他 */
    private static final Set<String> LOCKS = Set.of("UPDATE", "SHARE", "NO", "KEY", "READ", "BROWSE");

    /** 後ろに文字を書ける、関数の中の語など */
    private static final Set<String> BEFORE_STRING =
            Set.of("LEADING", "TRAILING", "BOTH", "FOR", "PLACING", "KEY", "VALUE", "MOD");

    private final String sql;
    private final QueryScope scope;
    private final List<Token> tokens;
    private final ParserText parserText;
    private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Integer, Replacement> replacements = new HashMap<>();
    /** {@code WITH} で名前を付けているところの字句 */
    private final Set<Integer> withNames;

    private int withItems;
    /** テーブルか {@code WITH} の名前として確かめた、{@code FROM} の後ろの字句 */
    private final Set<Integer> references = new HashSet<>();

    private final OutputColumns outputs = new OutputColumns(this::resolved);

    private final Map<String, TableMeta> aliases = new HashMap<>();
    private final Map<Table, TableMeta> found = new IdentityHashMap<>();
    private final List<TableMeta> tables = new ArrayList<>();
    private final Map<String, Column> compared = new HashMap<>();
    private final Set<String> multiple = new HashSet<>();

    private QueryChecker(String sql, QueryScope scope) {
        this.sql = sql;
        this.scope = scope;
        if (sql.length() > MAX_LENGTH) {
            throw Rejection.TOO_LONG.at(sql, "", -1);
        }
        if (sql.indexOf('\0') >= 0) {
            throw Rejection.UNSUPPORTED.at(sql, "", sql.indexOf('\0'));
        }
        this.tokens = withoutTerminator(Lexer.tokenize(sql, scope.dialect().syntax()));
        this.parserText = new ParserText(tokens);
        this.withNames = TokenScan.withNames(tokens);
    }

    /** SQL に出てくるパラメータの名前。書きかけの SQL でも分かる範囲で返す。 */
    public static List<String> parameterNames(String sql, QueryScope scope) {
        try {
            return names(Lexer.tokenize(sql, scope.dialect().syntax()));
        } catch (ApiException e) {
            return List.of();
        }
    }

    private static List<String> names(List<Token> tokens) {
        return tokens.stream()
                .filter(token -> token.kind() == Token.Kind.PARAMETER)
                .map(Token::value)
                .distinct()
                .toList();
    }

    public static CheckedQuery check(String sql, QueryScope scope) {
        QueryChecker checker = new QueryChecker(sql, scope);
        checker.run(checker.parse());
        return new CheckedQuery(sql, checker.tokens, checker.replacements, checker.parameters());
    }

    /** 確かめた木と、その読み方。ビルダーで開くときに使う（QRY-022） */
    record Analysis(QueryChecker checker, Select select) {

        /** 名前の字句。解析器の印を、元に戻したもの */
        String name(String parsed) {
            return checker.resolved(parsed);
        }

        TableMeta table(Table table) {
            return checker.found.get(table);
        }

        /** 解析器の印を、文字の中身に戻す。 */
        String string(String parsed) {
            Token token = checker.parserText.marked(parsed);
            return token == null ? parsed : token.value();
        }

        String parameter(String parsed) {
            return checker.parserText.parameter(parsed).value();
        }

        /** 要素か、その子のうち、位置の分かるもの。式には、自分の位置を持たないものがある */
        private int firstIndex(Object node) {
            int index = checker.indexOf(node);
            if (index >= 0) {
                return index;
            }
            List<Integer> children = new ArrayList<>();
            SqlTree.children(node, child -> children.add(firstIndex(child)));
            return children.stream()
                    .filter(child -> child >= 0)
                    .min(Integer::compare)
                    .orElse(-1);
        }

        ApiException notBuildable(Object node, String token) {
            int index = firstIndex(node);
            return Rejection.NOT_BUILDABLE.at(
                    checker.sql,
                    token,
                    index < 0 ? -1 : checker.tokens.get(index).start());
        }

        /** 要素の始まりのところに書いてある字句を、どこのことかとして示す。 */
        ApiException notBuildable(Object node) {
            int index = firstIndex(node);
            return index < 0
                    ? notBuildable(node, "")
                    : checker.reject(Rejection.NOT_BUILDABLE, checker.tokens.get(index));
        }
    }

    static Analysis analyze(String sql, QueryScope scope) {
        QueryChecker checker = new QueryChecker(sql, scope);
        Select select = checker.parse();
        checker.run(select);
        return new Analysis(checker, select);
    }

    private ApiException reject(Rejection reason, Token token) {
        return reason.at(sql, sql.substring(token.start(), token.end()), token.start());
    }

    private ApiException reject(Rejection reason, Object node) {
        int index = indexOf(node);
        String shown = node.getClass().getSimpleName();
        return index < 0 ? reason.at(sql, shown, -1) : reject(reason, tokens.get(index));
    }

    /** 要素の始まりの字句の番号。分からなければ -1 */
    private int indexOf(Object node) {
        return node instanceof net.sf.jsqlparser.parser.ASTNodeAccess access && access.getASTNode() != null
                ? parserText.indexAt(access.getASTNode().jjtGetFirstToken().absoluteBegin - 1)
                : -1;
    }

    private List<Token> withoutTerminator(List<Token> all) {
        List<Token> result = !all.isEmpty() && all.getLast().is(";") ? all.subList(0, all.size() - 1) : all;
        for (Token token : result) {
            if (token.is(";")) {
                throw reject(Rejection.MULTIPLE_STATEMENTS, token);
            }
        }
        if (result.isEmpty()) {
            throw Rejection.SYNTAX.at(sql, "", 0);
        }
        return result;
    }

    /** 解析器に渡す前に、字句の並びだけで分かることを確かめる。 */
    private void checkTokens() {
        Token first = tokens.getFirst();
        if (!first.word("SELECT") && !first.word("WITH") && !first.is("(")) {
            throw reject(first.kind() == Token.Kind.WORD ? Rejection.NOT_READ_ONLY : Rejection.SYNTAX, first);
        }
        int nesting = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            if (token.is("(")) {
                nesting++;
            } else if (token.is(")")) {
                nesting--;
            }
            if (nesting > MAX_NESTING) {
                throw reject(Rejection.UNSUPPORTED, token);
            }
            boolean locks = token.word("FOR")
                    && next != null
                    && next.kind() == Token.Kind.WORD
                    && LOCKS.contains(next.value().toUpperCase(Locale.ROOT));
            if (token.word("INTO") || locks || (token.word("LOCK") && next != null && next.word("IN"))) {
                throw reject(Rejection.NOT_READ_ONLY, token);
            }
            Token before = i == 0 ? null : tokens.get(i - 1);
            boolean rejected = next != null && next.kind() == Token.Kind.STRING && !beforeString(token)
                    // (値).名前 と 値[1].名前。PostgreSQL では、関数の呼び出しになる
                    || token.is(".") && (before == null || !before.name())
                    || token.word("TABLE") && next != null && next.name();
            if (rejected) {
                throw reject(Rejection.UNSUPPORTED, token);
            }
            if (token.is("::") && next != null && (next.kind() != Token.Kind.WORD || !Functions.isType(next.value()))) {
                throw reject(Rejection.UNSUPPORTED, next);
            }
        }
    }

    /** 文字の前に書いてよいものか。型の名前（{@code regclass 'x'}）や文字コードの指定（{@code _gbk 'x'}）になるものを断る。 */
    private boolean beforeString(Token token) {
        return switch (token.kind()) {
            // 続けて書いた文字のつなぎ方と、2つ目の中の \\ の意味は、DB によって違う
            case STRING -> false;
            // MySQL では、列の後ろの文字は別名になる
            case QUOTED_NAME -> scope.dialect().syntax().doubleQuotedStrings();
            case WORD ->
                scope.dialect().syntax().doubleQuotedStrings()
                        ? !token.value().startsWith("_")
                        : Functions.isKeyword(token.value())
                                || Functions.isType(token.value())
                                || BEFORE_STRING.contains(token.value().toUpperCase(Locale.ROOT));
            default -> true;
        };
    }

    private Select parse() {
        checkTokens();
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(
                    parserText.text(),
                    parser -> parser.withTimeOut(PARSE_TIMEOUT_MS).withAllowComplexParsing(true));
        } catch (JSQLParserException | StackOverflowError e) {
            throw syntaxError(e);
        }
        if (statement instanceof Values || statement instanceof TableStatement) {
            throw Rejection.UNSUPPORTED.at(
                    sql, tokens.getFirst().value(), tokens.getFirst().start());
        }
        if (statement instanceof Select select) {
            return select;
        }
        throw reject(Rejection.NOT_READ_ONLY, tokens.getFirst());
    }

    private ApiException syntaxError(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof TimeoutException) {
                return Rejection.UNSUPPORTED.at(sql, "", -1);
            }
            if (cause instanceof ParseException parse && parse.currentToken != null) {
                var found = parse.currentToken.next == null ? parse.currentToken : parse.currentToken.next;
                return found.kind == CCJSqlParserConstants.EOF
                        ? Rejection.SYNTAX.at(sql, "", tokens.getLast().end())
                        : reject(Rejection.SYNTAX, tokens.get(parserText.indexNear(found.absoluteBegin - 1)));
            }
        }
        return Rejection.SYNTAX.at(sql, "", -1);
    }

    private void run(Select select) {
        try {
            walk(select, Set.of());
        } catch (StackOverflowError e) {
            throw Rejection.UNSUPPORTED.at(sql, "", -1);
        }
        if (withItems != withNames.size()) {
            throw Rejection.UNSUPPORTED.at(sql, "WITH", -1);
        }
        checkFunctions();
        TokenScan.unknownTable(tokens, references).ifPresent(index -> {
            throw reject(Rejection.UNSUPPORTED, tokens.get(index));
        });
        if (scope.dialect().attributesCallFunctions()) {
            checkColumns();
        }
        if (scope.dialect().tablesHideWithNames()) {
            // 同じ名前のテーブルが使われないよう、テーブルに無い名前に変える
            withNames.forEach(index ->
                    replacements.put(index, new Replacement(index, index + 1, withName(resolved(tokens.get(index))))));
        }
    }

    private String withName(String name) {
        return scope.dialect().quote("mm with " + name);
    }

    // ---- 木をたどる

    private void walk(Object node, Set<String> withs) {
        if (!seen.add(node)) {
            return;
        }
        String kind = node.getClass().getName();
        kind = kind.substring(kind.lastIndexOf('.') + 1);
        if (WRITES.contains(kind)) {
            throw reject(Rejection.NOT_READ_ONLY, node);
        }
        if (!KNOWN.contains(kind)) {
            throw reject(Rejection.UNSUPPORTED, node);
        }
        switch (node) {
            case Table table -> table(table, withs);
            case Column column -> column(column);
            // o.* の o は、テーブルの名前ではなく別名
            case AllTableColumns all -> seen.add(all.getTable());
            case ColDataType type -> type(type);
            case Function function -> function(function);
            default -> {
                // 確かめることは無い。子だけをたどる
            }
        }
        if (node instanceof FromItem item) {
            outputs.add(item);
        }
        if (node instanceof BinaryExpression || node instanceof Between || node instanceof InExpression) {
            comparison((Expression) node);
        }
        Set<String> visible = node instanceof Select select ? withItems(select, withs) : withs;
        SqlTree.children(node, child -> walk(child, visible));
    }

    /** {@code WITH} の名前は、書いたところより後ろでだけ使える。それより前や外で同じ名前を使うと、テーブルを指す。 */
    private Set<String> withItems(Select select, Set<String> outer) {
        List<WithItem<?>> items = select.getWithItemsList();
        if (items == null || items.isEmpty()) {
            return outer;
        }
        boolean recursive = items.stream().anyMatch(WithItem::isRecursive);
        Set<String> visible = new HashSet<>(outer);
        for (WithItem<?> item : items) {
            String name = resolved(item.getAlias().getName());
            withItems++;
            Set<String> inside = new HashSet<>(visible);
            if (recursive) {
                inside.add(name);
            }
            walk(item, inside);
            outputs.addWith(name, item);
            visible.add(name);
        }
        return visible;
    }

    /** 対象DB が探すときの名前。引用符で囲んでいなければ、DB の決まりで大文字か小文字にそろえる。 */
    private String resolved(String parsed) {
        Token token = parserText.marked(parsed);
        if (token == null) {
            return scope.dialect().foldName(parsed);
        }
        return resolved(token);
    }

    private String resolved(Token token) {
        return token.kind() == Token.Kind.QUOTED_NAME
                ? token.value()
                : scope.dialect().foldName(token.value());
    }

    private void table(Table table, Set<String> withs) {
        int first = indexOf(table);
        if (first < 0 || !tokens.get(first).name()) {
            throw reject(Rejection.UNSUPPORTED, table);
        }
        List<Token> parts = new ArrayList<>(List.of(tokens.get(first)));
        int end = first + 1;
        while (end + 1 < tokens.size()
                && tokens.get(end).is(".")
                && tokens.get(end + 1).name()) {
            parts.add(tokens.get(end + 1));
            end += 2;
        }
        Token last = parts.getLast();
        references.add(first);
        if (parts.size() == 1 && withs.contains(resolved(last))) {
            if (scope.dialect().tablesHideWithNames()) {
                String name = resolved(last);
                String alias =
                        table.getAlias() == null ? " AS " + scope.dialect().quote(name) : "";
                replacements.put(first, new Replacement(first, end, withName(name) + alias));
            }
            return;
        }
        // MySQL と MariaDB では、テーブルが無いことを表す語。ほかでは、ただの名前
        boolean dual = parts.size() == 1
                && last.word("DUAL")
                && scope.dialect().syntax().doubleQuotedStrings();
        String schema = parts.size() == 1 ? scope.schema() : resolved(parts.getFirst());
        TableAccess access = parts.size() > 2
                ? null
                : find(schema, resolved(last), last.kind() == Token.Kind.WORD).orElse(null);
        if (access == null) {
            if (dual) {
                return;
            }
            throw reject(Rejection.TABLE_NOT_AVAILABLE, parts, end);
        }
        if (!access.fullyReadable()) {
            throw reject(Rejection.TABLE_PARTIALLY_READABLE, parts, end);
        }
        TableMeta meta = access.table();
        found.put(table, meta);
        outputs.addTable(table, meta);
        // 確かめたテーブルだけが使われるよう、完全な名前にする
        replacements.put(first, new Replacement(first, end, scope.dialect().qualified(meta.schema(), meta.name())));
        tables.add(meta);
        aliases.putIfAbsent(
                table.getAlias() == null
                        ? resolved(last)
                        : resolved(table.getAlias().getName()),
                meta);
    }

    private ApiException reject(Rejection reason, List<Token> parts, int end) {
        int start = parts.getFirst().start();
        return reason.at(sql, sql.substring(start, tokens.get(end - 1).end()), start);
    }

    /** MySQL では、名前の大文字と小文字を区別しないサーバーもある。1つに決まるときだけ、それを使う。 */
    private Optional<TableAccess> find(String schema, String name, boolean unquoted) {
        Optional<TableAccess> exact = scope.tables().table(schema, name);
        if (exact.isPresent() || !scope.dialect().catalogIsSchema()) {
            return exact;
        }
        List<TableAccess> similar = scope.tables().tables().stream()
                .filter(access -> access.table().schema().equalsIgnoreCase(schema)
                        && access.table().name().equalsIgnoreCase(name))
                .toList();
        return similar.size() == 1 ? Optional.of(similar.getFirst()) : Optional.empty();
    }

    private void column(Column column) {
        // 順序の値を進める、H2 の書き方
        if (column.getTable() != null
                && Set.of("NEXTVAL", "CURRVAL").contains(column.getColumnName().toUpperCase(Locale.ROOT))) {
            throw reject(Rejection.UNSUPPORTED, column);
        }
        if (column.getTable() != null) {
            // o.id の o は、テーブルの名前ではなく別名
            seen.add(column.getTable());
        }
    }

    private void type(ColDataType type) {
        for (String word : type.getDataType().split("[^\\p{L}\\p{N}_\\u0001\"]+")) {
            if (!word.isEmpty() && !DIGITS.matcher(word).matches() && !Functions.isType(word)) {
                Token marked = parserText.marked(word);
                throw marked == null ? Rejection.UNSUPPORTED.at(sql, word, -1) : reject(Rejection.UNSUPPORTED, marked);
            }
        }
    }

    // ---- 関数

    private boolean allowed(String name) {
        return Functions.isAllowed(scope.type(), name)
                || scope.extraFunctions().contains(name.toLowerCase(Locale.ROOT));
    }

    private void function(Function function) {
        if (function.getMultipartName() == null) {
            // FROM に書いた関数の、外側の要素。名前は中の要素が持つ
            return;
        }
        List<String> names = function.getMultipartName().stream()
                .map(part -> {
                    Token token = parserText.marked(part);
                    return token == null ? part : token.value();
                })
                .toList();
        if (!allowed(String.join(".", names))) {
            int index = indexOf(function);
            throw Rejection.FUNCTION_NOT_ALLOWED.at(
                    sql,
                    String.join(".", names),
                    index < 0 ? -1 : tokens.get(index).start());
        }
    }

    /** 木に頼らず、「名前（」の形をすべて見る。解析器が関数と気づかなかったものも、ここで見つかる。 */
    private void checkFunctions() {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (!token.name() || !tokens.get(i + 1).is("(")) {
                continue;
            }
            Token before = i == 0 ? null : tokens.get(i - 1);
            if (withNames.contains(i) || (before != null && before.word("AS"))) {
                // 列の名前の並びが付いた別名と、型の変換の型（型は木で確かめてある）
                continue;
            }
            boolean qualified = before != null && before.is(".");
            if (!qualified
                    && token.kind() == Token.Kind.WORD
                    && (Functions.isKeyword(token.value()) || Functions.isType(token.value()))) {
                continue;
            }
            String name = token.value();
            int start = token.start();
            for (int k = i - 1;
                    k >= 1 && tokens.get(k).is(".") && tokens.get(k - 1).name();
                    k -= 2) {
                name = tokens.get(k - 1).value() + "." + name;
                start = tokens.get(k - 1).start();
            }
            if (!allowed(name)) {
                throw Rejection.FUNCTION_NOT_ALLOWED.at(sql, name, start);
            }
        }
    }

    /** {@code 別名.名前} の名前が、その別名の列にあることを確かめる。無ければ、許していない関数の呼び出しになりうる。 */
    private void checkColumns() {
        for (int i = 0; i < tokens.size(); i++) {
            int end = TokenScan.chainEnd(tokens, i);
            if (end == i) {
                continue;
            }
            int start = i;
            i = end - 1;
            boolean call = end < tokens.size() && tokens.get(end).is("(");
            if (end == start + 1 || references.contains(start) || call) {
                continue;
            }
            List<Token> parts = IntStream.iterate(start, k -> k < end, k -> k + 2)
                    .mapToObj(tokens::get)
                    .toList();
            String name = resolved(parts.getLast());
            boolean known = switch (parts.size()) {
                case 2 -> outputs.has(resolved(parts.getFirst()), name) || allowed(name);
                case 3 ->
                    tables.stream()
                            .anyMatch(table -> table.schema().equals(resolved(parts.getFirst()))
                                    && table.name().equals(resolved(parts.get(1)))
                                    && OutputColumns.of(table).contains(name));
                default -> false;
            };
            if (!known) {
                throw reject(Rejection.COLUMN_NOT_AVAILABLE, parts, end);
            }
        }
    }

    // ---- パラメータの型

    private void comparison(Expression node) {
        switch (node) {
            case Between between -> {
                pair(between.getLeftExpression(), between.getBetweenExpressionStart());
                pair(between.getLeftExpression(), between.getBetweenExpressionEnd());
            }
            case InExpression in -> {
                if (in.getRightExpression() instanceof ExpressionList<?> list) {
                    list.forEach(item -> pair(in.getLeftExpression(), item));
                    if (list.size() == 1 && list.getFirst() instanceof JdbcNamedParameter parameter) {
                        multiple.add(parserText.parameter(parameter.getName()).value());
                    }
                }
            }
            case BinaryExpression binary -> {
                pair(binary.getLeftExpression(), binary.getRightExpression());
                pair(binary.getRightExpression(), binary.getLeftExpression());
            }
            default -> throw new IllegalStateException();
        }
    }

    private void pair(Expression column, Expression parameter) {
        if (column instanceof Column found && parameter instanceof JdbcNamedParameter named) {
            compared.putIfAbsent(parserText.parameter(named.getName()).value(), found);
        }
    }

    private List<Parameter> parameters() {
        Map<String, Parameter> result = new LinkedHashMap<>();
        for (String name : names(tokens)) {
            result.put(name, new Parameter(name, typeOf(compared.get(name)), multiple.contains(name)));
        }
        return List.copyOf(result.values());
    }

    /** 列の型。どのテーブルの列か1つに決まらなければ、文字とする。 */
    private ValueType typeOf(Column column) {
        if (column == null) {
            return ValueType.STRING;
        }
        String name = resolved(column.getColumnName());
        List<TableMeta> candidates;
        if (column.getTable() != null && column.getTable().getName() != null) {
            TableMeta table = aliases.get(resolved(column.getTable().getName()));
            candidates = table == null ? List.of() : List.of(table);
        } else {
            candidates = tables;
        }
        List<ValueType> types = candidates.stream()
                .flatMap(table -> table.columns().stream())
                .filter(found -> scope.dialect().catalogIsSchema()
                        ? found.name().equalsIgnoreCase(name)
                        : found.name().equals(name))
                .map(ColumnMeta::valueType)
                .distinct()
                .toList();
        boolean usable = types.size() == 1 && types.getFirst().isEditable() && types.getFirst() != ValueType.UUID;
        return usable ? types.getFirst() : ValueType.STRING;
    }
}
