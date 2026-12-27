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

import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.TableMeta;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.CastExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.TableFunction;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.select.WithItem;

/**
 * SQL の中の別名ごとに、使える列の名前を集める。
 *
 * <p>確かに分かるものだけを入れる。同じ別名が2か所以上にあるときは、どちらにもある列だけを使えるとみなす。
 */
final class OutputColumns {

    /** PostgreSQL の、どのテーブルにもある列 */
    private static final Set<String> SYSTEM = Set.of("ctid", "oid", "tableoid", "xmin", "xmax", "cmin", "cmax");

    private static final int MAX_VALUES = 100;

    private final UnaryOperator<String> resolve;
    private final List<FromItem> items = new ArrayList<>();
    private final Map<Table, TableMeta> tables = new IdentityHashMap<>();
    private final Map<String, Set<String>> withs = new HashMap<>();
    private Map<String, Set<String>> byAlias;

    /** @param resolve 解析器が返した名前を、対象DB が探すときの名前に直す */
    OutputColumns(UnaryOperator<String> resolve) {
        this.resolve = resolve;
    }

    void add(FromItem item) {
        items.add(item);
    }

    void addTable(Table table, TableMeta meta) {
        tables.put(table, meta);
    }

    void addWith(String name, WithItem<?> item) {
        Set<String> columns = new HashSet<>();
        if (item.getWithItemList() != null && !item.getWithItemList().isEmpty()) {
            for (SelectItem<?> column : item.getWithItemList()) {
                columns.addAll(name(column));
            }
        } else if (item.getSelect() != null) {
            columns.addAll(of(item.getSelect()));
        }
        withs.merge(name, columns, OutputColumns::both);
    }

    static Set<String> of(TableMeta table) {
        Set<String> result = table.columns().stream().map(ColumnMeta::name).collect(Collectors.toSet());
        result.addAll(SYSTEM);
        return result;
    }

    boolean has(String alias, String column) {
        if (byAlias == null) {
            byAlias = new HashMap<>();
            for (FromItem item : items) {
                String name = nameOf(item);
                if (name != null) {
                    byAlias.merge(name, of(item), OutputColumns::both);
                }
            }
        }
        return byAlias.getOrDefault(alias, Set.of()).contains(column);
    }

    private static Set<String> both(Set<String> a, Set<String> b) {
        Set<String> result = new HashSet<>(a);
        result.retainAll(b);
        return result;
    }

    private String nameOf(FromItem item) {
        if (item.getAlias() != null && item.getAlias().getName() != null) {
            return resolve.apply(item.getAlias().getName());
        }
        if (item instanceof Table table) {
            return resolve.apply(table.getName());
        }
        return item instanceof TableFunction function && function.getFunction() != null
                ? lastName(function.getFunction())
                : null;
    }

    private Set<String> of(FromItem item) {
        Alias alias = item.getAlias();
        if (alias != null
                && alias.getAliasColumns() != null
                && !alias.getAliasColumns().isEmpty()) {
            return alias.getAliasColumns().stream()
                    .map(column -> resolve.apply(column.name))
                    .collect(Collectors.toSet());
        }
        return switch (item) {
            case Table table -> {
                TableMeta meta = tables.get(table);
                yield meta != null ? of(meta) : withs.getOrDefault(resolve.apply(table.getName()), Set.of());
            }
            case TableFunction function -> {
                // 1列だけを返す関数の列は、別名か関数の名前になる
                Set<String> result = new HashSet<>(Set.of("ordinality"));
                String name = nameOf(function);
                if (name != null) {
                    result.add(name);
                }
                if (function.getFunction() != null
                        && lastName(function.getFunction()).contains("_each")) {
                    result.addAll(Set.of("key", "value"));
                }
                yield result;
            }
            case ParenthesedFromItem group -> joined(group.getFromItem(), group.getJoins());
            case Select select -> of(select);
            default -> Set.of();
        };
    }

    private Set<String> joined(FromItem first, List<Join> joins) {
        Set<String> result = new HashSet<>();
        if (first != null) {
            result.addAll(of(first));
        }
        if (joins != null) {
            joins.forEach(join -> result.addAll(of(join.getFromItem())));
        }
        return result;
    }

    private Set<String> of(Select select) {
        return switch (select) {
            case ParenthesedSelect inner -> of(inner.getSelect());
            // 列の名前は、1つ目の SELECT で決まる
            case SetOperationList list -> of(list.getSelects().getFirst());
            case Values _ ->
                java.util.stream.IntStream.rangeClosed(1, MAX_VALUES)
                        .mapToObj(i -> "column" + i)
                        .collect(Collectors.toSet());
            case PlainSelect plain -> {
                Set<String> result = new HashSet<>();
                for (SelectItem<?> item : plain.getSelectItems()) {
                    switch (item.getExpression()) {
                        case AllTableColumns all ->
                            result.addAll(
                                    starOf(plain, resolve.apply(all.getTable().getName())));
                        case AllColumns _ -> result.addAll(joined(plain.getFromItem(), plain.getJoins()));
                        default -> result.addAll(name(item));
                    }
                }
                yield result;
            }
            default -> Set.of();
        };
    }

    private Set<String> starOf(PlainSelect select, String alias) {
        List<FromItem> from = new ArrayList<>();
        if (select.getFromItem() != null) {
            from.add(select.getFromItem());
        }
        if (select.getJoins() != null) {
            select.getJoins().forEach(join -> from.add(join.getFromItem()));
        }
        return from.stream()
                .filter(item -> alias.equals(nameOf(item)))
                .findFirst()
                .map(this::of)
                .orElse(Set.of());
    }

    /** 結果の列の名前。分からなければ空 */
    private Set<String> name(SelectItem<?> item) {
        if (item.getAlias() != null) {
            return Set.of(resolve.apply(item.getAlias().getName()));
        }
        Expression expression = item.getExpression();
        while (expression instanceof CastExpression cast) {
            expression = cast.getLeftExpression();
        }
        return switch (expression) {
            case Column column -> Set.of(resolve.apply(column.getColumnName()));
            case Function function when function.getMultipartName() != null -> Set.of(lastName(function));
            case null, default -> Set.of();
        };
    }

    private String lastName(Function function) {
        List<String> names = function.getMultipartName();
        return names == null || names.isEmpty() ? "" : resolve.apply(names.getLast());
    }
}
