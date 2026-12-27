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
package cherry.mastermeister.record.customization;

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.security.OpaqueTokens;
import cherry.mastermeister.common.yaml.YamlWriter;
import cherry.mastermeister.connection.ConnectionService;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.SchemaCatalogs;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.record.customization.TableCustomization.ColumnCustomization;
import cherry.mastermeister.record.customization.TableCustomization.Validation;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** カスタマイズの YAML の出力・ひな形・取込（REC-052）。進め方は、権限の YAML と同じ。 */
@Service
class CustomizationYamlService {

    enum Kind {
        ADDED,
        CHANGED,
        REMOVED
    }

    /** @param columns 変わる列。テーブルだけの変更（名前・並び）なら空 */
    record Change(Kind kind, String table, List<String> columns) {}

    record Preview(String revision, int added, int changed, int removed, int unchanged, List<Change> changes) {}

    /** 定義のあるテーブル1つ */
    record TableView(String schema, String table, Label label, int columns) {}

    record TableName(String schema, String table) {}

    private final Customizations customizations;
    private final ConnectionService connections;
    private final SchemaCatalogs catalogs;
    private final AuditService audit;

    CustomizationYamlService(
            Customizations customizations, ConnectionService connections, SchemaCatalogs catalogs, AuditService audit) {
        this.customizations = customizations;
        this.connections = connections;
        this.catalogs = catalogs;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    List<TableView> list(Long connectionId) {
        connections.require(connectionId);
        return customizations.load(connectionId).tables().stream()
                .map(table -> new TableView(
                        table.schema(),
                        table.table(),
                        table.label(),
                        table.columns().size()))
                .toList();
    }

    /** ひな形を作れるテーブル */
    @Transactional(readOnly = true)
    List<TableName> tables(Long connectionId) {
        connections.require(connectionId);
        return catalogs.get(connectionId).tables().stream()
                .map(table -> new TableName(table.schema(), table.name()))
                .toList();
    }

    // ---- 出力

    @Transactional(readOnly = true)
    String export(Long connectionId, Long actorUserId) {
        String name = connections.require(connectionId).getName();
        List<TableCustomization> tables = customizations.load(connectionId).tables();
        audit.success(AuditEntry.of(AuditType.CUSTOMIZATION_EXPORTED, actorUserId)
                .connection(connectionId)
                .target(name)
                .with("tables", tables.size()));
        return write(tables);
    }

    /** 選んだテーブルの全列を並べたひな形。今の定義があれば、それを元にする。 */
    @Transactional(readOnly = true)
    String template(Long connectionId, List<TableName> names) {
        connections.require(connectionId);
        var loaded = customizations.load(connectionId);
        List<TableCustomization> result = new ArrayList<>();
        for (TableName name : names) {
            TableMeta table = catalogs.get(connectionId)
                    .table(name.schema(), name.table())
                    .orElseThrow(ApiException::notFound);
            TableCustomization current =
                    loaded.table(name.schema(), name.table()).orElse(null);
            List<ColumnCustomization> columns = new ArrayList<>();
            for (int i = 0; i < table.columns().size(); i++) {
                columns.add(templateColumn(table.columns().get(i), i + 1, current));
            }
            String remarks = table.remarks() == null ? table.name() : table.remarks();
            result.add(new TableCustomization(
                    table.schema(),
                    table.name(),
                    current != null && current.label() != null ? current.label() : new Label(remarks, table.name()),
                    current == null ? List.of() : current.defaultSort(),
                    columns));
        }
        return write(result);
    }

    private static ColumnCustomization templateColumn(ColumnMeta column, int order, TableCustomization current) {
        ColumnCustomization custom =
                current == null ? null : current.column(column.name()).orElse(null);
        String remarks = column.remarks() == null ? column.name() : column.remarks();
        return new ColumnCustomization(
                column.name(),
                custom != null && custom.label() != null ? custom.label() : new Label(remarks, column.name()),
                custom != null && custom.order() != null ? custom.order() : Integer.valueOf(order),
                custom != null && custom.widget() != null ? custom.widget() : Widget.defaultOf(column),
                custom == null ? List.of() : custom.options(),
                custom == null ? null : custom.reference(),
                custom == null ? List.of() : custom.validations(),
                custom != null && custom.readOnly(),
                custom != null && custom.hidden());
    }

    private static String write(List<TableCustomization> tables) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("version", 1);
        document.put(
                "tables", tables.stream().map(CustomizationYamlService::table).toList());
        return YamlWriter.write(document);
    }

    /** 決めていない項目は書かない。 */
    private static Map<String, Object> compact(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            Object value = pairs[i + 1];
            if (value != null && !(value instanceof List<?> list && list.isEmpty()) && !Boolean.FALSE.equals(value)) {
                result.put((String) pairs[i], value);
            }
        }
        return result;
    }

    private static Object label(Label label) {
        if (label == null) {
            return null;
        }
        return label.ja().equals(label.en())
                ? label.ja()
                : new YamlWriter.Inline(compact("ja", label.ja(), "en", label.en()));
    }

    private static Map<String, Object> table(TableCustomization table) {
        return compact(
                "schema", table.schema(),
                "table", table.table(),
                "label", label(table.label()),
                "defaultSort",
                        table.defaultSort().stream()
                                .map(sort -> new YamlWriter.Inline(compact(
                                        "column", sort.column(), "direction", sort.descending() ? "DESC" : "ASC")))
                                .toList(),
                "columns",
                        table.columns().stream()
                                .map(CustomizationYamlService::column)
                                .toList());
    }

    private static Map<String, Object> column(ColumnCustomization column) {
        var reference = column.reference();
        return compact(
                "column", column.column(),
                "label", label(column.label()),
                "order", column.order(),
                "widget", column.widget() == null ? null : column.widget().name(),
                "options",
                        column.options().stream()
                                .map(option -> new YamlWriter.Inline(
                                        compact("value", option.value(), "label", label(option.label()))))
                                .toList(),
                "reference",
                        reference == null
                                ? null
                                : new YamlWriter.Inline(compact(
                                        "schema", reference.schema(),
                                        "table", reference.table(),
                                        "column", reference.column(),
                                        "labels", reference.labels())),
                "validations",
                        column.validations().stream()
                                .map(CustomizationYamlService::validation)
                                .toList(),
                "readOnly", column.readOnly(),
                "hidden", column.hidden());
    }

    private static YamlWriter.Inline validation(Validation validation) {
        return new YamlWriter.Inline(compact(
                "type", validation.type().name(),
                "pattern", validation.pattern(),
                "min", number(validation.min()),
                "max", number(validation.max()),
                "message", label(validation.message())));
    }

    /** 整数は、引用符を付けずに書く。 */
    private static Object number(String text) {
        return text != null && text.matches("0|-?[1-9][0-9]{0,17}") ? (Object) Long.valueOf(text) : text;
    }

    // ---- 取込

    @Transactional(readOnly = true)
    Preview preview(Long connectionId, byte[] content) {
        connections.require(connectionId);
        return compare(
                content,
                parse(connectionId, content),
                customizations.load(connectionId).tables());
    }

    @Transactional
    Preview replace(Long connectionId, byte[] content, String revision, Long actorUserId) {
        AuditEntry entry = AuditEntry.of(AuditType.CUSTOMIZATION_IMPORTED, actorUserId)
                .connection(connectionId)
                .target(connections.lock(connectionId).getName());
        try {
            List<TableCustomization> tables = parse(connectionId, content);
            Preview preview =
                    compare(content, tables, customizations.load(connectionId).tables());
            if (!preview.revision().equals(revision)) {
                throw new ApiException(ErrorCode.REVISION_CHANGED);
            }
            customizations.replace(connectionId, tables);
            audit.success(entry.with("added", preview.added())
                    .with("changed", preview.changed())
                    .with("removed", preview.removed())
                    .with("changes", preview.changes()));
            return preview;
        } catch (ApiException e) {
            audit.failure(entry, e.code().name());
            throw e;
        }
    }

    private List<TableCustomization> parse(Long connectionId, byte[] content) {
        return new CustomizationParser(catalogs.get(connectionId)).parse(content);
    }

    private static String nameOf(TableCustomization table) {
        return table.schema() + "." + table.table();
    }

    private static Preview compare(byte[] content, List<TableCustomization> next, List<TableCustomization> current) {
        Map<List<String>, TableCustomization> before = current.stream()
                .collect(Collectors.toMap(table -> List.of(table.schema(), table.table()), Function.identity()));
        List<Change> changes = new ArrayList<>();
        int unchanged = 0;
        for (TableCustomization table : next) {
            TableCustomization previous = before.remove(List.of(table.schema(), table.table()));
            if (previous == null) {
                changes.add(new Change(Kind.ADDED, nameOf(table), changedColumns(table, null)));
            } else if (!previous.equals(table)) {
                changes.add(new Change(Kind.CHANGED, nameOf(table), changedColumns(table, previous)));
            } else {
                unchanged++;
            }
        }
        before.values()
                .forEach(table -> changes.add(new Change(Kind.REMOVED, nameOf(table), changedColumns(null, table))));
        changes.sort(Comparator.comparing(Change::table));
        String revision =
                OpaqueTokens.hash(OpaqueTokens.hash(new String(content, StandardCharsets.UTF_8)) + "\n" + current);
        return new Preview(
                revision,
                count(changes, Kind.ADDED),
                count(changes, Kind.CHANGED),
                count(changes, Kind.REMOVED),
                unchanged,
                changes);
    }

    private static List<String> changedColumns(TableCustomization a, TableCustomization b) {
        Map<String, ColumnCustomization> left = columnsOf(a);
        Map<String, ColumnCustomization> right = columnsOf(b);
        Map<String, ColumnCustomization> all = new TreeMap<>(left);
        all.putAll(right);
        return all.keySet().stream()
                .filter(name -> !Objects.equals(left.get(name), right.get(name)))
                .toList();
    }

    private static Map<String, ColumnCustomization> columnsOf(TableCustomization table) {
        return table == null
                ? Map.of()
                : table.columns().stream().collect(Collectors.toMap(ColumnCustomization::column, Function.identity()));
    }

    private static int count(List<Change> changes, Kind kind) {
        return (int) changes.stream().filter(change -> change.kind() == kind).count();
    }
}
