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
import cherry.mastermeister.connection.dialect.Dialect;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** 対象DB の構造を {@link DatabaseMetaData} から読む（CON-021）。 */
final class SchemaReader {

    private static final Set<String> TABLE_TYPES = Set.of("TABLE", "BASE TABLE", "PARTITIONED TABLE", "FOREIGN TABLE");
    private static final Set<String> VIEW_TYPES = Set.of("VIEW", "MATERIALIZED VIEW");

    /** これより長い文字の列は、長さの制限が無いものとして扱う */
    private static final int UNLIMITED_LENGTH = 10_000_000;

    private final Connection connection;
    private final DatabaseMetaData metaData;
    private final Dialect dialect;

    SchemaReader(Connection connection, Dialect dialect) throws SQLException {
        this.connection = connection;
        this.metaData = connection.getMetaData();
        this.dialect = dialect;
    }

    /** 取り込むスキーマの名前。{@code wanted} が空なら、システムのものを除くすべて。 */
    List<String> schemas(List<String> wanted) throws SQLException {
        List<String> result = new ArrayList<>();
        boolean catalog = dialect.catalogIsSchema();
        try (ResultSet rs = catalog ? metaData.getCatalogs() : metaData.getSchemas(connection.getCatalog(), null)) {
            while (rs.next()) {
                String name = rs.getString(catalog ? "TABLE_CAT" : "TABLE_SCHEM");
                if (wanted.isEmpty() ? !dialect.isSystemSchema(name) : wanted.contains(name)) {
                    result.add(name);
                }
            }
        }
        return result;
    }

    List<TableMeta> tables(String schema) throws SQLException {
        Map<String, List<ColumnMeta>> columns = columns(schema);
        List<TableMeta> result = new ArrayList<>();
        try (ResultSet rs = metaData.getTables(catalogOf(schema), patternOf(schema), "%", null)) {
            while (rs.next()) {
                String type = rs.getString("TABLE_TYPE");
                String name = rs.getString("TABLE_NAME");
                boolean view = VIEW_TYPES.contains(type);
                if (!inSchema(rs, schema) || !(view || TABLE_TYPES.contains(type)) || !columns.containsKey(name)) {
                    continue;
                }
                result.add(
                        new TableMeta(schema, name, view, blankToNull(rs.getString("REMARKS")), List.of(), List.of()));
            }
        }
        List<TableMeta> filled = new ArrayList<>();
        for (TableMeta table : result) {
            List<ColumnMeta> own = columns.get(table.name());
            Map<String, Integer> primaryKey = table.view() ? Map.of() : primaryKey(schema, table.name());
            List<ColumnMeta> withKey = own.stream()
                    .map(column -> withPrimaryKey(column, primaryKey.get(column.name())))
                    .toList();
            filled.add(new TableMeta(
                    schema,
                    table.name(),
                    table.view(),
                    table.remarks(),
                    withKey,
                    table.view() ? List.of() : constraints(schema, table.name(), withKey)));
        }
        filled.sort(Comparator.comparing(TableMeta::name));
        return filled;
    }

    private Map<String, List<ColumnMeta>> columns(String schema) throws SQLException {
        record Ordered(int ordinal, ColumnMeta column) {}
        Optional<Set<List<String>>> generated = dialect.generatedColumns(connection, schema);
        Map<String, List<Ordered>> found = new HashMap<>();
        try (ResultSet rs = metaData.getColumns(catalogOf(schema), patternOf(schema), "%", "%")) {
            while (rs.next()) {
                if (inSchema(rs, schema)) {
                    found.computeIfAbsent(rs.getString("TABLE_NAME"), key -> new ArrayList<>())
                            .add(new Ordered(rs.getInt("ORDINAL_POSITION"), column(rs, generated.orElse(null))));
                }
            }
        }
        Map<String, List<ColumnMeta>> result = new HashMap<>();
        found.forEach((table, list) -> result.put(
                table,
                list.stream()
                        .sorted(Comparator.comparingInt(Ordered::ordinal))
                        .map(Ordered::column)
                        .toList()));
        return result;
    }

    /** @param generated 計算で決まる列。null なら、ドライバーの答えを使う */
    private ColumnMeta column(ResultSet rs, Set<List<String>> generated) throws SQLException {
        int jdbcType = rs.getInt("DATA_TYPE");
        String typeName = rs.getString("TYPE_NAME");
        int size = rs.getInt("COLUMN_SIZE");
        int digits = rs.getInt("DECIMAL_DIGITS");
        boolean hasDigits = !rs.wasNull();
        ValueType valueType = dialect.classify(jdbcType, typeName, size);
        boolean exact = jdbcType == Types.DECIMAL || jdbcType == Types.NUMERIC;
        boolean fraction = switch (valueType) {
            case TIME, DATETIME, DATETIME_TZ -> true;
            default -> false;
        };
        Integer precision = exact && size > 0 && size <= 1000 ? size : null;
        return new ColumnMeta(
                rs.getString("COLUMN_NAME"),
                typeName,
                valueType,
                valueType == ValueType.STRING && size > 0 && size < UNLIMITED_LENGTH ? size : null,
                precision,
                hasDigits && (precision != null || fraction) ? digits : null,
                rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                truncate(rs.getString("COLUMN_DEF")),
                "YES".equals(rs.getString("IS_AUTOINCREMENT")),
                generated == null
                        ? "YES".equals(rs.getString("IS_GENERATEDCOLUMN"))
                        : generated.contains(List.of(rs.getString("TABLE_NAME"), rs.getString("COLUMN_NAME"))),
                null,
                blankToNull(rs.getString("REMARKS")));
    }

    private static ColumnMeta withPrimaryKey(ColumnMeta c, Integer ordinal) {
        return new ColumnMeta(
                c.name(),
                c.typeName(),
                c.valueType(),
                c.maxLength(),
                c.precision(),
                c.scale(),
                c.nullable(),
                c.defaultValue(),
                c.autoNumber(),
                c.computed(),
                ordinal,
                c.remarks());
    }

    private Map<String, Integer> primaryKey(String schema, String table) throws SQLException {
        Map<String, Integer> result = new HashMap<>();
        try (ResultSet rs = metaData.getPrimaryKeys(catalogOf(schema), schemaOf(schema), table)) {
            while (rs.next()) {
                result.put(rs.getString("COLUMN_NAME"), rs.getInt("KEY_SEQ"));
            }
        }
        return result;
    }

    private List<ConstraintMeta> constraints(String schema, String table, List<ColumnMeta> columns)
            throws SQLException {
        List<ConstraintMeta> result = new ArrayList<>(uniques(schema, table, columns));
        record Key(
                TreeMap<Integer, String> columns,
                TreeMap<Integer, String> refColumns,
                String refSchema,
                String refTable) {}
        Map<String, Key> keys = new LinkedHashMap<>();
        try (ResultSet rs = metaData.getImportedKeys(catalogOf(schema), schemaOf(schema), table)) {
            while (rs.next()) {
                String refSchema = rs.getString(dialect.catalogIsSchema() ? "PKTABLE_CAT" : "PKTABLE_SCHEM");
                String refTable = rs.getString("PKTABLE_NAME");
                String name = rs.getString("FK_NAME");
                Key key = keys.computeIfAbsent(
                        name == null ? refSchema + "." + refTable : name,
                        any -> new Key(new TreeMap<>(), new TreeMap<>(), refSchema, refTable));
                key.columns().put(rs.getInt("KEY_SEQ"), rs.getString("FKCOLUMN_NAME"));
                key.refColumns().put(rs.getInt("KEY_SEQ"), rs.getString("PKCOLUMN_NAME"));
            }
        }
        keys.forEach((name, key) -> result.add(new ConstraintMeta(
                ConstraintMeta.Kind.FOREIGN_KEY,
                name,
                List.copyOf(key.columns().values()),
                key.refSchema(),
                key.refTable(),
                List.copyOf(key.refColumns().values()))));
        return result;
    }

    private List<ConstraintMeta> uniques(String schema, String table, List<ColumnMeta> columns) throws SQLException {
        Map<String, TreeMap<Integer, String>> indexes = new LinkedHashMap<>();
        Set<String> partial = new java.util.HashSet<>();
        try (ResultSet rs = metaData.getIndexInfo(catalogOf(schema), schemaOf(schema), table, true, true)) {
            while (rs.next()) {
                String name = rs.getString("INDEX_NAME");
                if (rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic || name == null) {
                    continue;
                }
                if (rs.getString("FILTER_CONDITION") != null) {
                    partial.add(name);
                }
                // 列でなく式の索引は、名前が列に当たらないため後で落ちる
                indexes.computeIfAbsent(name, key -> new TreeMap<>())
                        .put(rs.getInt("ORDINAL_POSITION"), String.valueOf(rs.getString("COLUMN_NAME")));
            }
        }
        Set<String> names = columns.stream().map(ColumnMeta::name).collect(java.util.stream.Collectors.toSet());
        Set<String> primaryKey = columns.stream()
                .filter(ColumnMeta::primaryKey)
                .map(ColumnMeta::name)
                .collect(java.util.stream.Collectors.toSet());
        List<ConstraintMeta> result = new ArrayList<>();
        indexes.forEach((name, index) -> {
            List<String> list = List.copyOf(index.values());
            if (!partial.contains(name)
                    && names.containsAll(list)
                    && !Set.copyOf(list).equals(primaryKey)) {
                result.add(new ConstraintMeta(ConstraintMeta.Kind.UNIQUE, name, list, null, null, List.of()));
            }
        });
        return result;
    }

    private String catalogOf(String schema) throws SQLException {
        return dialect.catalogIsSchema() ? schema : connection.getCatalog();
    }

    private String schemaOf(String schema) {
        return dialect.catalogIsSchema() ? null : schema;
    }

    /** 名前の中の _ と % を、どの文字にも当たる記号として扱わせない。 */
    private String patternOf(String schema) throws SQLException {
        if (dialect.catalogIsSchema()) {
            return null;
        }
        String escape = metaData.getSearchStringEscape();
        return schema.replace(escape, escape + escape)
                .replace("_", escape + "_")
                .replace("%", escape + "%");
    }

    private boolean inSchema(ResultSet rs, String schema) throws SQLException {
        return schema.equals(rs.getString(dialect.catalogIsSchema() ? "TABLE_CAT" : "TABLE_SCHEM"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : truncate(value);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 4000 ? value : value.substring(0, 4000);
    }
}
