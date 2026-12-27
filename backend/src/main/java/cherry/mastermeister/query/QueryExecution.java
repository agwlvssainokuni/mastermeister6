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

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;

/** 実行の履歴の1件（QRY-040）。書いた後は変えない。 */
@Entity
@Table(name = "query_executions")
class QueryExecution {

    static final String SUCCESS = "SUCCESS";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false)
    private Long connectionId;

    @Column(nullable = false, updatable = false)
    private String schemaName;

    @Column(name = "sql_text", nullable = false, updatable = false, length = 50_000)
    private String sql;

    @Convert(converter = ParametersConverter.class)
    @Column(nullable = false, updatable = false, length = 1_000_000)
    private List<QueryParameter> parameters;

    @Column(updatable = false)
    private Long savedQueryId;

    /** 実行したときの名前 */
    @Column(updatable = false, length = 100)
    private String savedQueryName;

    /** {@link #SUCCESS} か、エラー応答の code */
    @Column(nullable = false, updatable = false, length = 50)
    private String result;

    /** 最初のページの行の数。失敗したら null */
    @Column(updatable = false)
    private Integer rowCount;

    /** 最初のページの後ろにも行があったか */
    @Column(nullable = false, updatable = false)
    private boolean moreRows;

    @Column(nullable = false, updatable = false)
    private long elapsedMillis;

    @Column(nullable = false, updatable = false)
    private Instant executedAt;

    protected QueryExecution() {}

    QueryExecution(
            Long userId,
            Long connectionId,
            String schemaName,
            String sql,
            List<QueryParameter> parameters,
            SavedQuery saved,
            Instant executedAt) {
        this.userId = userId;
        this.connectionId = connectionId;
        this.schemaName = schemaName;
        this.sql = sql;
        this.parameters = parameters;
        this.savedQueryId = saved == null ? null : saved.getId();
        this.savedQueryName = saved == null ? null : saved.getName();
        this.executedAt = executedAt;
    }

    void finish(String newResult, Integer newRowCount, boolean newMoreRows, long newElapsedMillis) {
        this.result = newResult;
        this.rowCount = newRowCount;
        this.moreRows = newMoreRows;
        this.elapsedMillis = newElapsedMillis;
    }

    Long getId() {
        return id;
    }

    Long getUserId() {
        return userId;
    }

    Long getConnectionId() {
        return connectionId;
    }

    String getSchemaName() {
        return schemaName;
    }

    String getSql() {
        return sql;
    }

    List<QueryParameter> getParameters() {
        return parameters;
    }

    Long getSavedQueryId() {
        return savedQueryId;
    }

    String getSavedQueryName() {
        return savedQueryName;
    }

    String getResult() {
        return result;
    }

    Integer getRowCount() {
        return rowCount;
    }

    boolean isMoreRows() {
        return moreRows;
    }

    long getElapsedMillis() {
        return elapsedMillis;
    }

    Instant getExecutedAt() {
        return executedAt;
    }
}
