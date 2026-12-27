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
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ImportedTableRepository extends JpaRepository<ImportedTable, Long> {

    List<ImportedTable> findByConnectionIdOrderBySchemaNameAscTableNameAsc(Long connectionId);

    /** 列と制約の行も、一緒に消える。 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ImportedTable t where t.connectionId = :connectionId and t.schemaName = :schemaName")
    int deleteSchema(Long connectionId, String schemaName);
}
