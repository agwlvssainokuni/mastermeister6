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

import cherry.mastermeister.common.config.CacheRevision;
import cherry.mastermeister.connection.schema.SchemaCatalog;
import cherry.mastermeister.connection.schema.SchemaImportListener;
import cherry.mastermeister.connection.schema.TableMeta;
import cherry.mastermeister.record.customization.TableCustomization.ColumnCustomization;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** カスタマイズ定義の読み書き。 */
@Component
public class Customizations implements SchemaImportListener {

    /** 1つの接続の、すべての定義 */
    public record Loaded(List<TableCustomization> tables) {

        public Optional<TableCustomization> table(String schema, String table) {
            return tables.stream()
                    .filter(found ->
                            found.schema().equals(schema) && found.table().equals(table))
                    .findFirst();
        }
    }

    private final CustomizationRepository repository;
    private final ObjectMapper objectMapper;
    private final CacheRevision cacheRevision;

    Customizations(CustomizationRepository repository, ObjectMapper objectMapper, CacheRevision cacheRevision) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.cacheRevision = cacheRevision;
    }

    @Cacheable(cacheNames = "customization", key = "{#connectionId, @cacheRevision.current()}")
    @Transactional(readOnly = true)
    public Loaded get(Long connectionId) {
        return load(connectionId);
    }

    /** キャッシュを使わずに読む。変える操作の中で使う */
    Loaded load(Long connectionId) {
        return new Loaded(repository.findByConnectionIdOrderBySchemaNameAscTableNameAsc(connectionId).stream()
                .map(this::parse)
                .toList());
    }

    private TableCustomization parse(CustomizationRow row) {
        return objectMapper.readValue(row.getDefinition(), TableCustomization.class);
    }

    /** その接続の定義を、すべて置き換える。 */
    void replace(Long connectionId, List<TableCustomization> tables) {
        Map<List<String>, CustomizationRow> existing = new HashMap<>();
        for (CustomizationRow row : repository.findByConnectionIdOrderBySchemaNameAscTableNameAsc(connectionId)) {
            TableCustomization current = parse(row);
            existing.put(List.of(current.schema(), current.table()), row);
        }
        for (TableCustomization table : tables) {
            String json = objectMapper.writeValueAsString(table);
            CustomizationRow row = existing.remove(List.of(table.schema(), table.table()));
            if (row == null) {
                repository.save(new CustomizationRow(connectionId, table.schema(), table.table(), json));
            } else {
                row.setDefinition(json);
            }
        }
        repository.deleteAll(existing.values());
        cacheRevision.advanceAfterCommit();
    }

    /** 無くなったテーブルと列の定義を消す（CON-020）。 */
    @Override
    @Transactional
    public int imported(Long connectionId, SchemaCatalog catalog) {
        int removed = 0;
        for (CustomizationRow row : repository.findByConnectionIdOrderBySchemaNameAscTableNameAsc(connectionId)) {
            TableCustomization current = parse(row);
            Optional<TableMeta> table = catalog.table(current.schema(), current.table());
            if (table.isEmpty()) {
                repository.delete(row);
                removed++;
                continue;
            }
            List<ColumnCustomization> columns = current.columns().stream()
                    .filter(column -> table.get().column(column.column()).isPresent())
                    .map(column -> withoutLostReference(column, catalog))
                    .toList();
            var sort = current.defaultSort().stream()
                    .filter(key -> table.get().column(key.column()).isPresent())
                    .toList();
            if (!columns.equals(current.columns()) || !sort.equals(current.defaultSort())) {
                row.setDefinition(objectMapper.writeValueAsString(
                        new TableCustomization(current.schema(), current.table(), current.label(), sort, columns)));
                removed += current.columns().size() - columns.size();
            }
        }
        cacheRevision.advanceAfterCommit();
        return removed;
    }

    /** 参照先が無くなった列は、参照の指定だけを外す。 */
    private static ColumnCustomization withoutLostReference(ColumnCustomization column, SchemaCatalog catalog) {
        var reference = column.reference();
        boolean lost = reference != null
                && catalog.table(reference.schema(), reference.table())
                        .filter(table -> table.column(reference.column()).isPresent()
                                && reference.labels().stream()
                                        .allMatch(label -> table.column(label).isPresent()))
                        .isEmpty();
        return !lost
                ? column
                : new ColumnCustomization(
                        column.column(),
                        column.label(),
                        column.order(),
                        column.widget(),
                        column.options(),
                        null,
                        column.validations(),
                        column.readOnly(),
                        column.hidden());
    }
}
