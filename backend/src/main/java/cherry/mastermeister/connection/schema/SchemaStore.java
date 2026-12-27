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

import cherry.mastermeister.connection.ValueType;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** 取り込んだ構造の保存。スキーマごとにまとめて入れ替えるため、JPA でなく JDBC で書く。 */
@Repository
class SchemaStore {

    private static final TypeReference<List<String>> NAMES = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    SchemaStore(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    List<TableMeta> load(Long connectionId) {
        Map<Long, List<ColumnMeta>> columns = new HashMap<>();
        jdbc.query(
                """
                SELECT c.* FROM meta_columns c JOIN meta_tables t ON t.id = c.table_id
                WHERE t.connection_id = ? ORDER BY c.table_id, c.ordinal
                """,
                rs -> {
                    columns.computeIfAbsent(rs.getLong("table_id"), key -> new ArrayList<>())
                            .add(column(rs));
                },
                connectionId);
        Map<Long, List<ConstraintMeta>> constraints = new HashMap<>();
        jdbc.query(
                """
                SELECT c.* FROM meta_constraints c JOIN meta_tables t ON t.id = c.table_id
                WHERE t.connection_id = ? ORDER BY c.id
                """,
                rs -> {
                    constraints
                            .computeIfAbsent(rs.getLong("table_id"), key -> new ArrayList<>())
                            .add(constraint(rs));
                },
                connectionId);
        return jdbc.query(
                "SELECT * FROM meta_tables WHERE connection_id = ? ORDER BY schema_name, table_name",
                (rs, row) -> {
                    long id = rs.getLong("id");
                    return new TableMeta(
                            rs.getString("schema_name"),
                            rs.getString("table_name"),
                            rs.getBoolean("view_table"),
                            rs.getString("remarks"),
                            List.copyOf(columns.getOrDefault(id, List.of())),
                            List.copyOf(constraints.getOrDefault(id, List.of())));
                },
                connectionId);
    }

    void replace(Long connectionId, String schema, List<TableMeta> tables) {
        String ids = "(SELECT id FROM meta_tables WHERE connection_id = ? AND schema_name = ?)";
        jdbc.update("DELETE FROM meta_constraints WHERE table_id IN " + ids, connectionId, schema);
        jdbc.update("DELETE FROM meta_columns WHERE table_id IN " + ids, connectionId, schema);
        jdbc.update("DELETE FROM meta_tables WHERE connection_id = ? AND schema_name = ?", connectionId, schema);
        for (TableMeta table : tables) {
            insert(connectionId, table);
        }
    }

    private void insert(Long connectionId, TableMeta table) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    // 鍵の列は名前で指定する（RETURN_GENERATED_KEYS は PostgreSQL ではすべての列を返す）
                    PreparedStatement statement = connection.prepareStatement(
                            "INSERT INTO meta_tables (connection_id, schema_name, table_name, view_table, remarks)"
                                    + " VALUES (?, ?, ?, ?, ?)",
                            new String[] {"id"});
                    statement.setLong(1, connectionId);
                    statement.setString(2, table.schema());
                    statement.setString(3, table.name());
                    statement.setBoolean(4, table.view());
                    statement.setString(5, table.remarks());
                    return statement;
                },
                key);
        long tableId = key.getKey().longValue();
        List<Object[]> columns = new ArrayList<>();
        for (int i = 0; i < table.columns().size(); i++) {
            ColumnMeta c = table.columns().get(i);
            columns.add(new Object[] {
                tableId,
                c.name(),
                i + 1,
                c.typeName(),
                c.valueType().name(),
                c.maxLength(),
                c.precision(),
                c.scale(),
                c.nullable(),
                c.defaultValue(),
                c.autoNumber(),
                c.computed(),
                c.primaryKeyOrdinal(),
                c.remarks()
            });
        }
        jdbc.batchUpdate("""
                INSERT INTO meta_columns (table_id, column_name, ordinal, type_name, value_type, max_length,
                    numeric_precision, numeric_scale, nullable, default_value, auto_number, computed,
                    primary_key_ordinal, remarks)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, columns);
        jdbc.batchUpdate(
                """
                INSERT INTO meta_constraints (table_id, kind, constraint_name, column_names,
                    ref_schema_name, ref_table_name, ref_column_names)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                table.constraints().stream()
                        .map(c -> new Object[] {
                            tableId,
                            c.kind().name(),
                            c.name(),
                            objectMapper.writeValueAsString(c.columns()),
                            c.refSchema(),
                            c.refTable(),
                            objectMapper.writeValueAsString(c.refColumns())
                        })
                        .toList());
    }

    private static ColumnMeta column(ResultSet rs) throws SQLException {
        return new ColumnMeta(
                rs.getString("column_name"),
                rs.getString("type_name"),
                ValueType.valueOf(rs.getString("value_type")),
                integer(rs, "max_length"),
                integer(rs, "numeric_precision"),
                integer(rs, "numeric_scale"),
                rs.getBoolean("nullable"),
                rs.getString("default_value"),
                rs.getBoolean("auto_number"),
                rs.getBoolean("computed"),
                integer(rs, "primary_key_ordinal"),
                rs.getString("remarks"));
    }

    private ConstraintMeta constraint(ResultSet rs) throws SQLException {
        return new ConstraintMeta(
                ConstraintMeta.Kind.valueOf(rs.getString("kind")),
                rs.getString("constraint_name"),
                objectMapper.readValue(rs.getString("column_names"), NAMES),
                rs.getString("ref_schema_name"),
                rs.getString("ref_table_name"),
                objectMapper.readValue(rs.getString("ref_column_names"), NAMES));
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
