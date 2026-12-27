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

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.List;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.ListIndexBase;

/**
 * 取り込んだテーブルかビューの1件（CON-021）。取り込むたびに作り直し、変えることはない。
 *
 * <p>列と制約は、読むときにテーブルごとに問い合わせず、まとめて読む（{@link FetchMode#SUBSELECT}）。
 */
@Entity
@Table(name = "meta_tables")
class ImportedTable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long connectionId;

    @Column(nullable = false, updatable = false)
    private String schemaName;

    @Column(nullable = false, updatable = false)
    private String tableName;

    @Column(nullable = false, updatable = false)
    private boolean viewTable;

    @Column(updatable = false, length = 4_000)
    private String remarks;

    @ElementCollection
    @CollectionTable(name = "meta_columns", joinColumns = @JoinColumn(name = "table_id"))
    @OrderColumn(name = "ordinal")
    @ListIndexBase(1)
    @Fetch(FetchMode.SUBSELECT)
    private List<ColumnMeta> columns;

    @ElementCollection
    @CollectionTable(name = "meta_constraints", joinColumns = @JoinColumn(name = "table_id"))
    @OrderColumn(name = "ordinal")
    @ListIndexBase(1)
    @Fetch(FetchMode.SUBSELECT)
    private List<ConstraintMeta> constraints;

    protected ImportedTable() {}

    ImportedTable(Long connectionId, TableMeta table) {
        this.connectionId = connectionId;
        this.schemaName = table.schema();
        this.tableName = table.name();
        this.viewTable = table.view();
        this.remarks = table.remarks();
        this.columns = List.copyOf(table.columns());
        this.constraints = List.copyOf(table.constraints());
    }

    TableMeta toMeta() {
        return new TableMeta(schemaName, tableName, viewTable, remarks, List.copyOf(columns), List.copyOf(constraints));
    }
}
