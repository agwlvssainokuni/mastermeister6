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

import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 取り込んだ構造の保存。スキーマごとに、まとめて入れ替える。 */
@Repository
class SchemaStore {

    private final ImportedTableRepository repository;

    SchemaStore(ImportedTableRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    List<TableMeta> load(Long connectionId) {
        return repository.findByConnectionIdOrderBySchemaNameAscTableNameAsc(connectionId).stream()
                .map(ImportedTable::toMeta)
                .toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void replace(Long connectionId, String schema, List<TableMeta> tables) {
        repository.deleteSchema(connectionId, schema);
        repository.saveAll(tables.stream()
                .map(table -> new ImportedTable(connectionId, table))
                .toList());
    }
}
