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
package cherry.mastermeister.query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

interface QueryExecutionRepository
        extends JpaRepository<QueryExecution, Long>, JpaSpecificationExecutor<QueryExecution> {

    /** 保存クエリごとの、実行した回数と最後の日時 */
    record Usage(Long savedQueryId, long count, Instant last) {}

    @Query(
            "select new cherry.mastermeister.query.QueryExecutionRepository$Usage(e.savedQueryId, count(e), max(e.executedAt))"
                    + " from QueryExecution e where e.savedQueryId in :ids group by e.savedQueryId")
    List<Usage> usages(Collection<Long> ids);

    @Query("select distinct e.connectionId from QueryExecution e where e.userId = :userId or :all = true")
    List<Long> connectionIds(Long userId, boolean all);

    @Query("select distinct e.schemaName from QueryExecution e where e.userId = :userId or :all = true"
            + " order by e.schemaName")
    List<String> schemas(Long userId, boolean all);

    @Query("select distinct e.userId from QueryExecution e")
    List<Long> userIds();
}
