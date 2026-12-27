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
package cherry.mastermeister.customization;

import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.common.yaml.YamlReader;
import cherry.mastermeister.common.yaml.YamlReader.Entry;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.SchemaCatalog;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.customization.TableCustomization.ColumnCustomization;
import cherry.mastermeister.customization.TableCustomization.Option;
import cherry.mastermeister.customization.TableCustomization.Reference;
import cherry.mastermeister.customization.TableCustomization.SortKey;
import cherry.mastermeister.customization.TableCustomization.Validation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** カスタマイズの YAML を読み、取り込んだ構造に合うかまで確かめる（REC-050・REC-052）。 */
final class CustomizationParser {

    private static final List<String> WIDGETS =
            Arrays.stream(Widget.values()).map(Enum::name).toList();
    private static final List<String> VALIDATIONS =
            Arrays.stream(Validation.Type.values()).map(Enum::name).toList();

    private final SchemaCatalog catalog;
    private final YamlReader yaml = new YamlReader();

    CustomizationParser(SchemaCatalog catalog) {
        this.catalog = catalog;
    }

    List<TableCustomization> parse(byte[] content) {
        List<TableCustomization> result = new ArrayList<>();
        Entry root = yaml.read(content, "version", "tables");
        if (root != null) {
            String version = root.requiredText("version");
            if (version != null && !version.equals("1")) {
                root.problem("version", FieldError.UNSUPPORTED_VERSION);
            }
            Set<List<String>> seen = new HashSet<>();
            for (Entry entry : root.entries("tables", "schema", "table", "label", "defaultSort", "columns")) {
                TableCustomization table = table(entry, seen);
                if (table != null) {
                    result.add(table);
                }
            }
        }
        yaml.throwIfInvalid();
        result.sort(Comparator.comparing(TableCustomization::schema).thenComparing(TableCustomization::table));
        return result;
    }

    private TableCustomization table(Entry entry, Set<List<String>> seen) {
        String schema = entry.requiredText("schema");
        String name = entry.requiredText("table");
        if (schema == null || name == null) {
            return null;
        }
        Optional<TableMeta> table = catalog.table(schema, name);
        if (table.isEmpty()) {
            // 列の誤りは、テーブルが分からないと調べられない
            entry.problem("table", FieldError.NOT_FOUND);
            return null;
        }
        if (!seen.add(List.of(schema, name))) {
            entry.problem(FieldError.DUPLICATE);
        }
        List<SortKey> sorts = new ArrayList<>();
        for (Entry sort : entry.entries("defaultSort", "column", "direction")) {
            ColumnMeta column = column(sort, "column", table.get());
            String direction = sort.choice("direction", List.of("ASC", "DESC"));
            if (column != null && !column.valueType().isEditable()) {
                sort.problem("column", FieldError.NOT_ALLOWED);
            } else if (column != null) {
                sorts.add(new SortKey(column.name(), "DESC".equals(direction)));
            }
        }
        List<ColumnCustomization> columns = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Entry item : entry.entries(
                "columns",
                "column",
                "label",
                "order",
                "widget",
                "options",
                "reference",
                "validations",
                "readOnly",
                "hidden")) {
            ColumnMeta column = column(item, "column", table.get());
            if (column == null) {
                continue;
            }
            if (!names.add(column.name())) {
                item.problem(FieldError.DUPLICATE);
            }
            columns.add(column(item, column, schema));
        }
        return new TableCustomization(schema, name, label(entry, "label"), sorts, columns);
    }

    private static ColumnMeta column(Entry entry, String key, TableMeta table) {
        String name = entry.requiredText(key);
        if (name == null) {
            return null;
        }
        Optional<ColumnMeta> column = table.column(name);
        if (column.isEmpty()) {
            entry.problem(key, FieldError.NOT_FOUND);
        }
        return column.orElse(null);
    }

    /** 文字1つか、言語ごとの文字 */
    private static Label label(Entry entry, String key) {
        if (!entry.has(key)) {
            return null;
        }
        if (!entry.isEntry(key)) {
            String text = entry.text(key);
            return text == null ? null : new Label(text, text);
        }
        Entry languages = entry.entry(key, "ja", "en");
        String ja = languages.text("ja");
        String en = languages.text("en");
        if (ja == null && en == null) {
            entry.problem(key, FieldError.REQUIRED);
            return null;
        }
        return new Label(ja == null ? en : ja, en == null ? ja : en);
    }

    private ColumnCustomization column(Entry entry, ColumnMeta column, String schema) {
        List<Option> options = options(entry, column);
        String widgetName = entry.choice("widget", WIDGETS);
        Widget widget = widgetName == null ? null : Widget.valueOf(widgetName);
        if (widget != null && !Widget.of(column.valueType()).contains(widget)) {
            entry.problem("widget", FieldError.NOT_ALLOWED);
        } else if (widget != null
                && widget.needsOptions()
                && !entry.has("options")
                && column.valueType() != ValueType.BOOLEAN) {
            entry.problem("options", FieldError.REQUIRED);
        } else if (widget != null && !widget.needsOptions() && entry.has("options")) {
            entry.problem("options", FieldError.NOT_ALLOWED);
        } else if (widget == null && !options.isEmpty()) {
            if (Widget.of(column.valueType()).contains(Widget.SELECT)) {
                widget = Widget.SELECT;
            } else if (column.valueType().isEditable()) {
                // 日付と時刻は、選択肢から選ばせられない
                entry.problem("options", FieldError.NOT_ALLOWED);
            }
        }
        boolean readOnly = Boolean.TRUE.equals(entry.bool("readOnly"));
        boolean hidden = Boolean.TRUE.equals(entry.bool("hidden"));
        return new ColumnCustomization(
                column.name(),
                label(entry, "label"),
                entry.integer("order"),
                widget,
                options,
                reference(entry, column, schema),
                validations(entry, column),
                readOnly,
                hidden);
    }

    private static List<Option> options(Entry entry, ColumnMeta column) {
        List<Option> result = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (Entry item : entry.entries("options", "value", "label")) {
            String text = item.requiredText("value");
            if (text == null) {
                continue;
            }
            ValueParser.Result parsed = ValueParser.parse(column, text);
            if (!parsed.isValid()) {
                item.problem("value", parsed.reason());
            } else if (values.stream().anyMatch(value -> ValueParser.same(value, parsed.value()))) {
                item.problem("value", FieldError.DUPLICATE);
            }
            if (parsed.isValid()) {
                values.add(parsed.value());
            }
            result.add(new Option(text, label(item, "label")));
        }
        if (entry.has("options") && !column.valueType().isEditable()) {
            entry.problem("options", FieldError.NOT_ALLOWED);
        }
        return result;
    }

    private Reference reference(Entry entry, ColumnMeta column, String ownSchema) {
        Entry reference = entry.entry("reference", "schema", "table", "column", "labels");
        if (reference == null) {
            return null;
        }
        String schema = reference.has("schema") ? reference.text("schema") : ownSchema;
        String table = reference.requiredText("table");
        if (schema == null || table == null) {
            return null;
        }
        Optional<TableMeta> target = catalog.table(schema, table);
        if (target.isEmpty()) {
            reference.problem("table", FieldError.NOT_FOUND);
            return null;
        }
        ColumnMeta value = column(reference, "column", target.get());
        if (value != null && value.valueType() != column.valueType()) {
            reference.problem("column", FieldError.NOT_ALLOWED);
        }
        List<String> labels = reference.texts("labels");
        if (labels.stream().anyMatch(name -> target.get().column(name).isEmpty())) {
            reference.problem("labels", FieldError.NOT_FOUND);
        }
        return value == null ? null : new Reference(schema, table, value.name(), labels);
    }

    private static List<Validation> validations(Entry entry, ColumnMeta column) {
        List<Validation> result = new ArrayList<>();
        for (Entry item : entry.entries("validations", "type", "pattern", "min", "max", "message")) {
            String typeName = item.requiredText("type");
            if (typeName != null && !VALIDATIONS.contains(typeName)) {
                item.problem("type", FieldError.INVALID_VALUE);
            }
            if (typeName == null || !VALIDATIONS.contains(typeName)) {
                continue;
            }
            Validation.Type type = Validation.Type.valueOf(typeName);
            checkUnused(item, type);
            String min = item.text("min");
            String max = item.text("max");
            switch (type) {
                case REQUIRED -> {
                    // ほかの指定は要らない
                }
                case PATTERN -> checkPattern(item, column);
                case LENGTH -> checkLength(item, column);
                case RANGE -> checkRange(item, column, min, max);
            }
            result.add(new Validation(type, item.text("pattern"), min, max, label(item, "message")));
        }
        return result;
    }

    /** その種類では使わない指定が書いてあれば、書き間違いとして知らせる。 */
    private static void checkUnused(Entry item, Validation.Type type) {
        boolean limits = type == Validation.Type.LENGTH || type == Validation.Type.RANGE;
        for (String name : List.of("min", "max")) {
            if (!limits && item.has(name)) {
                item.problem(name, FieldError.NOT_ALLOWED);
            }
        }
        if (type != Validation.Type.PATTERN && item.has("pattern")) {
            item.problem("pattern", FieldError.NOT_ALLOWED);
        }
        if (limits && !item.has("min") && !item.has("max")) {
            item.problem("min", FieldError.REQUIRED);
        }
    }

    private static void checkPattern(Entry item, ColumnMeta column) {
        String pattern = item.requiredText("pattern");
        if (column.valueType() != ValueType.STRING) {
            item.problem("type", FieldError.NOT_ALLOWED);
        }
        if (pattern != null) {
            try {
                Pattern.compile(pattern);
            } catch (PatternSyntaxException e) {
                item.problem("pattern", FieldError.INVALID_VALUE);
            }
        }
    }

    private static void checkLength(Entry item, ColumnMeta column) {
        if (column.valueType() != ValueType.STRING) {
            item.problem("type", FieldError.NOT_ALLOWED);
        }
        Integer min = item.integer("min");
        Integer max = item.integer("max");
        if ((min != null && min < 0) || (min != null && max != null && min > max)) {
            item.problem("min", FieldError.OUT_OF_RANGE);
        }
    }

    private static void checkRange(Entry item, ColumnMeta column, String min, String max) {
        switch (column.valueType()) {
            case INTEGER, DECIMAL, DATE, TIME, DATETIME, DATETIME_TZ -> {
                Object low = limit(item, column, "min", min);
                Object high = limit(item, column, "max", max);
                if (low != null && high != null && Values.compare(low, high) > 0) {
                    item.problem("min", FieldError.OUT_OF_RANGE);
                }
            }
            default -> item.problem("type", FieldError.NOT_ALLOWED);
        }
    }

    private static Object limit(Entry item, ColumnMeta column, String name, String text) {
        if (text == null) {
            return null;
        }
        ValueParser.Result parsed = ValueParser.parse(column, text);
        if (!parsed.isValid()) {
            item.problem(name, parsed.reason());
        }
        return parsed.value();
    }
}
