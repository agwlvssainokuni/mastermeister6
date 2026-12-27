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
package cherry.mastermeister.connection.schema;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.support.ApiTest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 取り込んだ構造の保存（CON-020・CON-021）。 */
class SchemaStoreTest extends ApiTest {

    @Autowired
    private SchemaStore store;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long connectionId;

    @BeforeEach
    void setUp() {
        connectionId = connection("a");
    }

    private long connection(String name) {
        jdbc.update(
                "INSERT INTO connections (name, db_type, host, port, database_name, schema_names, parameters, username,"
                        + " password_cipher, active, created_at, updated_at)"
                        + " VALUES (?, 'H2', 'localhost', 1, 'x', '', '', 'sa', 'x', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                name);
        return jdbc.queryForObject("SELECT id FROM connections WHERE name = ?", Long.class, name);
    }

    private static ColumnMeta column(String name, Integer key) {
        return new ColumnMeta(
                name,
                "numeric",
                ValueType.DECIMAL,
                null,
                12,
                2,
                key == null,
                "0",
                key != null,
                false,
                key,
                "説明 " + name);
    }

    private static TableMeta table(String schema, String name, ConstraintMeta... constraints) {
        return new TableMeta(
                schema,
                name,
                false,
                null,
                // 名前の順でも、主キーの順でもない並び
                List.of(column("z", 2), column("id", 1), column("a", null)),
                List.of(constraints));
    }

    private void replace(long connection, String schema, List<TableMeta> tables) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> store.replace(connection, schema, tables));
    }

    @Test
    void 列と制約の並びのまま_保存して読める() {
        TableMeta orders = table(
                "sales",
                "orders",
                new ConstraintMeta(
                        ConstraintMeta.Kind.FOREIGN_KEY, "z_fk", List.of("z", "a"), "hr", "親", List.of("x", "y")),
                new ConstraintMeta(ConstraintMeta.Kind.UNIQUE, "a_uq", List.of("a"), null, null, List.of()),
                new ConstraintMeta(ConstraintMeta.Kind.UNIQUE, null, List.of("z"), null, null, List.of()));
        TableMeta view = new TableMeta("sales", "a_view", true, "ビュー", List.of(column("only", null)), List.of());

        replace(connectionId, "sales", List.of(orders, view));

        assertThat(store.load(connectionId)).containsExactly(view, orders);
    }

    @Test
    void 入れ替えるのは_その接続のそのスキーマだけ() {
        long other = connection("b");
        for (long connection : new long[] {connectionId, other}) {
            replace(connection, "sales", List.of(table("sales", "orders"), table("sales", "old")));
            replace(connection, "hr", List.of(table("hr", "people")));
        }

        replace(connectionId, "sales", List.of(table("sales", "orders"), table("sales", "new")));

        assertThat(store.load(connectionId)).extracting(TableMeta::name).containsExactly("people", "new", "orders");
        assertThat(store.load(other)).extracting(TableMeta::name).containsExactly("people", "old", "orders");
        replace(connectionId, "sales", List.of());
        assertThat(store.load(connectionId)).extracting(TableMeta::name).containsExactly("people");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM meta_columns", Integer.class))
                .isEqualTo(3 * 4);
    }

    @Test
    void 大きなスキーマも_入れ替えて読める() {
        List<TableMeta> tables = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            tables.add(new TableMeta(
                    "sales",
                    "t%03d".formatted(i),
                    false,
                    null,
                    IntStream.range(0, 40)
                            .mapToObj(n -> column("c" + n, n == 0 ? 1 : null))
                            .toList(),
                    List.of(new ConstraintMeta(
                            ConstraintMeta.Kind.UNIQUE, "uq", List.of("c1"), null, null, List.of()))));
        }
        replace(connectionId, "sales", tables);
        replace(connectionId, "sales", tables);
        List<TableMeta> loaded = store.load(connectionId);
        assertThat(loaded).isEqualTo(tables);
    }
}
