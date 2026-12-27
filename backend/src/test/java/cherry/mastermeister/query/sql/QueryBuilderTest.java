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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.permission.ConnectionAccess;
import cherry.mastermeister.permission.PrimaryLevel;
import cherry.mastermeister.permission.TableAccess;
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
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** ビルダーの内容と SQL の行き来（QRY-021・QRY-022）。 */
class QueryBuilderTest {

    private static final List<ValueType> TYPES = List.of(
            ValueType.INTEGER,
            ValueType.STRING,
            ValueType.DECIMAL,
            ValueType.BOOLEAN,
            ValueType.DATE,
            ValueType.TIME,
            ValueType.DATETIME,
            ValueType.DATETIME_TZ,
            ValueType.UUID);

    /** 引用符の要る名前を混ぜる: 予約語・日本語・大文字と小文字・空白・引用符 */
    private static final List<String> COLUMN_NAMES =
            List.of("id", "名前", "order", "Mixed", "with space", "a\"b`c", "UPPER", "count", "user");

    private static final List<String> TABLE_NAMES = List.of("orders", "ORDERS2", "商品 マスタ", "select");

    private static TableAccess table(String name) {
        List<ColumnMeta> columns = IntStream.range(0, TYPES.size())
                .mapToObj(i -> new ColumnMeta(
                        COLUMN_NAMES.get(i), "x", TYPES.get(i), null, null, null, true, null, false, false, null, null))
                .toList();
        return new TableAccess(
                new TableMeta("sales", name, false, null, columns, List.of()),
                columns.stream().collect(Collectors.toMap(ColumnMeta::name, column -> PrimaryLevel.READ)),
                false,
                false);
    }

    private static QueryScope scope(DbType type) {
        return new QueryScope(
                type,
                new ConnectionAccess(
                        1, TABLE_NAMES.stream().map(QueryBuilderTest::table).toList()),
                "sales",
                Set.of());
    }

    // ---- どんな内容でも、SQL にして戻せる

    private static Arbitrary<String> names() {
        return Arbitraries.of("a", "b2", "件数", "Total", "group", "it's", "x y", "q\"q", "t`t", "_z", "limit");
    }

    private static ValueType typeOf(ColumnRef column) {
        return TYPES.get(COLUMN_NAMES.indexOf(column.column()));
    }

    private static Arbitrary<Operand> operand(ValueType type, boolean pattern) {
        Arbitrary<String> text = switch (type) {
            case INTEGER -> Arbitraries.longs().map(String::valueOf);
            case DECIMAL -> Arbitraries.bigDecimals().ofScale(3).map(value -> value.toPlainString());
            case BOOLEAN -> Arbitraries.of("true", "false");
            case DATE -> Arbitraries.of("2026-12-27", "0001-01-01");
            case TIME -> Arbitraries.of("09:30:00", "23:59:59.123456");
            case DATETIME -> Arbitraries.of("2026-12-27T09:30:00", "2026-12-27T09:30:00.5");
            case DATETIME_TZ -> Arbitraries.of("2026-12-27T00:30:00Z", "2026-12-27T00:30:00.123Z");
            case UUID -> Arbitraries.of("0b0c0d0e-0000-4000-8000-0000000000ff");
            default ->
                Arbitraries.strings()
                        .withChars('a', '%', '_', '!', '\\', '\'', '"', '`', ' ', 'あ', ';', '-', '\n', ':')
                        .ofMinLength(pattern ? 1 : 0)
                        .ofMaxLength(6);
        };
        Arbitrary<Operand> literal = text.map(value -> new Operand(false, value));
        Arbitrary<Operand> parameter = Arbitraries.of("p", "from", "名前", "x1").map(name -> new Operand(true, name));
        return Arbitraries.frequencyOf(net.jqwik.api.Tuple.of(3, literal), net.jqwik.api.Tuple.of(1, parameter));
    }

    private static Arbitrary<Condition> condition(Arbitrary<Term> terms) {
        return terms.flatMap(term -> {
            ValueType type = term.column() == null
                    ? ValueType.INTEGER
                    : term.function() == Aggregate.COUNT
                            ? ValueType.INTEGER
                            : term.function() == Aggregate.SUM || term.function() == Aggregate.AVG
                                    ? ValueType.DECIMAL
                                    : typeOf(term.column());
            return Arbitraries.of(Arrays.stream(Operator.values())
                            .filter(operator -> QueryBuilder.allows(type, operator))
                            .toList())
                    .flatMap(operator -> {
                        boolean pattern = Set.of(
                                        Operator.CONTAINS,
                                        Operator.NOT_CONTAINS,
                                        Operator.STARTS_WITH,
                                        Operator.ENDS_WITH)
                                .contains(operator);
                        Arbitrary<Operand> one = operand(type, pattern);
                        Arbitrary<List<Operand>> values = switch (operator) {
                            case IS_NULL, IS_NOT_NULL -> Arbitraries.just(List.of());
                            case BETWEEN -> one.list().ofSize(2);
                            case IN -> one.list().ofMinSize(1).ofMaxSize(3);
                            default -> one.list().ofSize(1);
                        };
                        return values.map(found -> new Condition(term, operator, found));
                    });
        });
    }

    @Provide
    Arbitrary<QueryModel> models() {
        return Arbitraries.integers()
                .between(1, 3)
                .flatMap(count -> names().list()
                        .ofSize(count)
                        .uniqueElements(name -> name.toLowerCase(java.util.Locale.ROOT))
                        .flatMap(aliases -> {
                            Arbitrary<ColumnRef> column = Combinators.combine(
                                            Arbitraries.of(aliases), Arbitraries.of(COLUMN_NAMES))
                                    .as(ColumnRef::new);
                            Arbitrary<Term> plain = column.map(ref -> new Term(null, false, ref));
                            Arbitrary<Term> aggregate = Arbitraries.oneOf(
                                    Arbitraries.just(new Term(Aggregate.COUNT, false, null)),
                                    Combinators.combine(
                                                    Arbitraries.of(Aggregate.class),
                                                    Arbitraries.of(true, false),
                                                    column)
                                            .as(Term::new));
                            Arbitrary<Term> any = Arbitraries.oneOf(plain, aggregate);
                            Arbitrary<List<Source>> sources = Combinators.combine(
                                            Arbitraries.of(TABLE_NAMES).list().ofSize(count),
                                            Arbitraries.of(JoinKind.class)
                                                    .list()
                                                    .ofSize(count),
                                            Combinators.combine(column, column)
                                                    .as(On::new)
                                                    .list()
                                                    .ofMinSize(1)
                                                    .ofMaxSize(2))
                                    .as((tables, kinds, on) -> {
                                        List<Source> result = new ArrayList<>();
                                        for (int i = 0; i < count; i++) {
                                            // つなぐ条件で使えるのは、そこまでに出たテーブルだけ
                                            int known = i;
                                            List<On> usable = on.stream()
                                                    .map(each -> new On(
                                                            new ColumnRef(
                                                                    aliases.get(0),
                                                                    each.left().column()),
                                                            new ColumnRef(
                                                                    aliases.get(known),
                                                                    each.right().column())))
                                                    .toList();
                                            result.add(new Source(
                                                    tables.get(i),
                                                    aliases.get(i),
                                                    i == 0 ? null : kinds.get(i),
                                                    i == 0 ? List.of() : usable));
                                        }
                                        return result;
                                    });
                            // 並びの中の名前は見出しを先に探すため、見出しは列の名前と重ならないものにする
                            Arbitrary<Item> item = Combinators.combine(any, names().injectNull(0.5))
                                    .as(Item::new);
                            return Combinators.combine(
                                            sources,
                                            Arbitraries.of(true, false),
                                            item.list().ofMinSize(1).ofMaxSize(4),
                                            condition(plain).list().ofMaxSize(3),
                                            column.list().ofMaxSize(3),
                                            condition(aggregate).list().ofMaxSize(2),
                                            Combinators.combine(any, Arbitraries.of(true, false))
                                                    .as(Order::new)
                                                    .list()
                                                    .ofMaxSize(2),
                                            Combinators.combine(
                                                            Arbitraries.integers()
                                                                    .between(0, 1000)
                                                                    .injectNull(0.5),
                                                            Arbitraries.integers()
                                                                    .between(0, 1000)
                                                                    .injectNull(0.5))
                                                    .as((limit, offset) -> Arrays.asList(limit, offset)))
                                    .as((from, distinct, columns, where, groupBy, having, orderBy, rows) ->
                                            new QueryModel(
                                                    from,
                                                    distinct,
                                                    columns,
                                                    where,
                                                    groupBy,
                                                    having,
                                                    orderBy,
                                                    rows.get(0),
                                                    rows.get(1)));
                        }));
    }

    @Property(tries = 1500)
    void 組み立てた内容は_SQL_にして戻すと同じになる(@ForAll("models") QueryModel model, @ForAll DbType type) {
        String sql = QueryBuilder.build(model, scope(type));

        assertThat(QueryReader.read(sql, scope(type))).as(sql).isEqualTo(model);
    }

    // ---- 形

    private static Term col(String alias, String column) {
        return new Term(null, false, new ColumnRef(alias, column));
    }

    private static final QueryModel SAMPLE = new QueryModel(
            List.of(
                    new Source("orders", "o", null, List.of()),
                    new Source(
                            "商品 マスタ",
                            "p",
                            JoinKind.LEFT,
                            List.of(new On(new ColumnRef("o", "id"), new ColumnRef("p", "id"))))),
            false,
            List.of(new Item(col("p", "名前"), null), new Item(new Term(Aggregate.COUNT, false, null), "件数")),
            List.of(
                    new Condition(col("o", "名前"), Operator.CONTAINS, List.of(new Operand(false, "10%"))),
                    new Condition(col("o", "with space"), Operator.GE, List.of(new Operand(true, "from")))),
            List.of(new ColumnRef("p", "名前")),
            List.of(new Condition(
                    new Term(Aggregate.COUNT, false, null), Operator.GT, List.of(new Operand(false, "1")))),
            List.of(new Order(new Term(Aggregate.COUNT, false, null), true)),
            null,
            20);

    @Test
    void 読みやすい_SQL_になり_引用符は要るときだけ付く() {
        assertThat(QueryBuilder.build(SAMPLE, scope(DbType.POSTGRESQL))).isEqualTo("""
                SELECT
                  p."名前",
                  COUNT(*) AS "件数"
                FROM orders o
                LEFT JOIN "商品 マスタ" p ON o.id = p.id
                WHERE o."名前" LIKE '%10!%%' ESCAPE '!'
                  AND o."with space" >= :from
                GROUP BY p."名前"
                HAVING COUNT(*) > 1
                ORDER BY COUNT(*) DESC
                OFFSET 20""");
        assertThat(QueryBuilder.build(SAMPLE, scope(DbType.MYSQL)))
                .contains("FROM orders o\nLEFT JOIN `商品 マスタ` p", "LIMIT 18446744073709551615\nOFFSET 20");
        assertThat(QueryBuilder.build(SAMPLE, scope(DbType.H2))).contains("FROM \"orders\" \"o\"");
    }

    @Test
    void 足りないところは_場所を付けてすべて返す() {
        QueryModel model = new QueryModel(
                List.of(
                        new Source("orders", "o", null, null),
                        new Source(
                                "secrets",
                                "s",
                                JoinKind.INNER,
                                List.of(new On(new ColumnRef("O", "id"), new ColumnRef("o", "id")))),
                        new Source("orders", "O", JoinKind.INNER, List.of(new On(new ColumnRef("o", "id"), null)))),
                null,
                List.of(new Item(col("x", "id"), null)),
                List.of(
                        new Condition(col("o", "id"), Operator.CONTAINS, null),
                        new Condition(col("o", "id"), Operator.EQ, List.of(new Operand(false, "x"))),
                        new Condition(col("o", "id"), Operator.BETWEEN, List.of(new Operand(false, "1"))),
                        new Condition(new Term(Aggregate.SUM, false, null), Operator.EQ, null)),
                null,
                null,
                null,
                -1,
                null);

        ApiException e =
                catchThrowableOfType(ApiException.class, () -> QueryBuilder.build(model, scope(DbType.POSTGRESQL)));

        assertThat(e.fieldErrors().stream().map(error -> error.field() + " " + error.reason()))
                .contains(
                        "tables[1].table NOT_ALLOWED",
                        "tables[2].alias DUPLICATE",
                        "tables[2].on[0].right.column REQUIRED",
                        "columns[0].column NOT_FOUND",
                        "tables[1].on[0].left.column NOT_JOINED_YET",
                        "where[0].operator NOT_ALLOWED",
                        "where[1].values[0] INVALID_VALUE",
                        "where[2].values[1] REQUIRED",
                        "where[3].function NOT_ALLOWED",
                        "limit OUT_OF_RANGE");
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    void 手で書いた_SQL_も開ける(DbType type) {
        String quote = type.dialect().catalogIsSchema() ? "`" : "\"";
        String sql = "select o.*, Count(*) cnt from [orders] o inner join [select] on o.[id]=[select].[id]"
                + " where (o.[id] > 5 and o.[名前] != 'x') and o.[Mixed] = true order by cnt desc limit 10";
        QueryModel model = QueryReader.read(sql.replace("[", quote).replace("]", quote), scope(type));

        assertThat(model.columns()).hasSize(COLUMN_NAMES.size() + 1);
        assertThat(model.tables().getLast().alias()).isEqualTo("select");
        assertThat(model.where())
                .extracting(Condition::operator)
                .containsExactly(Operator.GT, Operator.NE, Operator.EQ);
        assertThat(model.orderBy()).containsExactly(new Order(new Term(Aggregate.COUNT, false, null), true));
        assertThat(model.limit()).isEqualTo(10);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            SELECT o.id FROM orders o WHERE o.id = 1 OR o.id = 2                      ¦ OR
            SELECT o.id FROM orders o WHERE o.id > 0 AND (o.id = 1 OR o.id = 2)       ¦ OR
            SELECT id FROM orders UNION SELECT id FROM orders                          ¦ UNION
            WITH d AS (SELECT 1) SELECT id FROM orders                                 ¦ WITH
            SELECT CASE WHEN id = 1 THEN 1 END FROM orders                             ¦ CASE
            SELECT ROW_NUMBER() OVER (ORDER BY id) FROM orders                         ¦ OVER
            SELECT LOWER("名前") FROM orders                                           ¦ LOWER
            SELECT id + 1 FROM orders                                                  ¦ id
            SELECT id FROM orders WHERE id = (SELECT 1)                                ¦ SELECT
            SELECT id FROM orders WHERE id = id                                        ¦ id
            SELECT id FROM orders WHERE "名前" LIKE 'a%b'                              ¦ LIKE
            SELECT id FROM orders WHERE "名前" = 5                                     ¦ 5
            SELECT id FROM orders WHERE NOT id = 1                                     ¦ NOT
            SELECT id FROM orders WHERE id NOT IN (1)                                  ¦ id
            SELECT id FROM orders, "select"                                            ¦ ,
            SELECT o.id FROM orders o FULL JOIN "select" s ON o.id = s.id              ¦ FULL
            SELECT o.id FROM orders o JOIN "select" s ON o.id = s.id + 1               ¦ o
            SELECT o.id FROM orders o JOIN "select" s USING (id)                       ¦ JOIN
            SELECT id FROM (SELECT id FROM orders) x                                   ¦ (
            SELECT id FROM orders ORDER BY id NULLS FIRST                              ¦ id
            SELECT id FROM orders ORDER BY 1                                           ¦ 1
            SELECT DISTINCT ON (id) id FROM orders                                     ¦ SELECT
            SELECT id FROM orders GROUP BY ROLLUP (id)                                 ¦ ROLLUP
            SELECT id FROM orders FETCH FIRST 5 ROWS ONLY                              ¦ SELECT
            SELECT COUNT(id) FILTER (WHERE id > 1) FROM orders                         ¦ OVER
            SELECT 1                                                                   ¦ SELECT
            """)
    void 表せない_SQL_は_どこかを示して断る(String sql, String token) {
        ApiException e =
                catchThrowableOfType(ApiException.class, () -> QueryReader.read(sql, scope(DbType.POSTGRESQL)));
        assertThat(e).as(sql).isNotNull();
        assertThat(e.details()).as(sql).containsEntry("reason", "NOT_BUILDABLE").containsEntry("token", token);
    }
}
