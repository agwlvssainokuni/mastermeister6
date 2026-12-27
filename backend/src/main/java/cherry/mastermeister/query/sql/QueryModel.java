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

import java.util.List;

/**
 * ビルダーで組み立てた内容（QRY-020）。{@link QueryBuilder} が SQL にし、{@link QueryReader} が SQL から戻す。
 *
 * @param limit 出す行の数。指定が無ければ null
 */
public record QueryModel(
        List<Source> tables,
        Boolean distinct,
        List<Item> columns,
        List<Condition> where,
        List<ColumnRef> groupBy,
        List<Condition> having,
        List<Order> orderBy,
        Integer limit,
        Integer offset) {

    public enum JoinKind {
        INNER,
        LEFT,
        RIGHT
    }

    public enum Aggregate {
        COUNT,
        SUM,
        AVG,
        MIN,
        MAX
    }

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

    /** @param alias テーブルの別名 */
    public record ColumnRef(String alias, String column) {}

    /** つなぐ条件。左右の列が等しい */
    public record On(ColumnRef left, ColumnRef right) {}

    /** @param join つなぎ方。はじめのテーブルでは null */
    public record Source(String table, String alias, JoinKind join, List<On> on) {

        public Source {
            on = on == null ? List.of() : List.copyOf(on);
        }
    }

    /**
     * 列か、列の集計。
     *
     * @param column 列。{@code COUNT(*)} では null
     */
    public record Term(Aggregate function, Boolean distinct, ColumnRef column) {

        public Term {
            distinct = Boolean.TRUE.equals(distinct);
        }
    }

    /** @param label 見出しの名前。無ければ null */
    public record Item(Term term, String label) {

        public Item {
            label = label == null || label.isBlank() ? null : label;
        }
    }

    /** @param parameter text が、値ではなくパラメータの名前か */
    public record Operand(Boolean parameter, String text) {

        public Operand {
            parameter = Boolean.TRUE.equals(parameter);
        }
    }

    public record Condition(Term term, Operator operator, List<Operand> values) {

        public Condition {
            values = values == null ? List.of() : List.copyOf(values);
        }
    }

    public record Order(Term term, Boolean descending) {

        public Order {
            descending = Boolean.TRUE.equals(descending);
        }
    }

    public QueryModel {
        tables = tables == null ? List.of() : List.copyOf(tables);
        distinct = Boolean.TRUE.equals(distinct);
        columns = columns == null ? List.of() : List.copyOf(columns);
        where = where == null ? List.of() : List.copyOf(where);
        groupBy = groupBy == null ? List.of() : List.copyOf(groupBy);
        having = having == null ? List.of() : List.copyOf(having);
        orderBy = orderBy == null ? List.of() : List.copyOf(orderBy);
    }
}
