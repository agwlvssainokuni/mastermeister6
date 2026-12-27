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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.CacheRevision;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.connection.ConnectionService;
import cherry.mastermeister.connection.TargetConnection;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.schema.ImportResult.SchemaResult;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** スキーマの取込（CON-020）。スキーマごとに読み、スキーマごとに確定する。 */
@Service
public class SchemaImportService {

    private static final Logger log = LoggerFactory.getLogger(SchemaImportService.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final ConnectionService connections;
    private final TargetDatabases databases;
    private final SchemaStore store;
    private final CacheRevision cacheRevision;
    private final AuditService audit;
    private final TransactionTemplate transaction;
    private final List<SchemaImportListener> listeners;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    SchemaImportService(
            ConnectionService connections,
            TargetDatabases databases,
            SchemaStore store,
            CacheRevision cacheRevision,
            AuditService audit,
            List<SchemaImportListener> listeners,
            PlatformTransactionManager transactionManager) {
        this.connections = connections;
        this.databases = databases;
        this.store = store;
        this.cacheRevision = cacheRevision;
        this.audit = audit;
        this.listeners = List.copyOf(listeners);
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public ImportResult run(Long connectionId, Long actorUserId) {
        TargetConnection connection = connections.require(connectionId);
        if (!connection.isActive()) {
            throw ApiException.conflict("INACTIVE");
        }
        if (!running.add(connectionId)) {
            throw ApiException.conflict("IMPORT_RUNNING");
        }
        AuditEntry entry = AuditEntry.of(AuditType.SCHEMA_IMPORTED, actorUserId)
                .connection(connectionId)
                .target(connection.getName());
        try {
            Map<String, List<TableMeta>> found = new LinkedHashMap<>();
            Map<String, SchemaResult> results = new LinkedHashMap<>();
            read(connection, found, results);
            ImportResult result = save(connectionId, found, results);
            entry = entry.with("tables", result.tables())
                    .with("columns", result.columns())
                    .with("added", result.added().size())
                    .with("changed", result.changed().size())
                    .with("removed", result.removed().size());
            if (result.hasFailure()) {
                audit.failure(entry, "PARTIAL");
            } else {
                audit.success(entry);
            }
            return result;
        } catch (ApiException e) {
            audit.failure(entry, e.code().name());
            throw e;
        } finally {
            running.remove(connectionId);
        }
    }

    private void read(
            TargetConnection connection, Map<String, List<TableMeta>> found, Map<String, SchemaResult> results) {
        try {
            databases.run(connection, target -> {
                long end = System.nanoTime() + TIMEOUT.toNanos();
                target.setNetworkTimeout(Runnable::run, (int) TIMEOUT.toMillis());
                SchemaReader reader =
                        new SchemaReader(target, connection.getDbType().dialect());
                boolean lost = false;
                for (String schema : reader.schemas(connections.schemasToImport(connection))) {
                    int rest = (int) Duration.ofNanos(end - System.nanoTime()).toMillis();
                    if (lost || rest <= 0) {
                        // つながりが切れたか、時間切れになった後の分。読み終えたものは取り込む
                        results.put(schema, new SchemaResult(schema, "READ_FAILED"));
                        continue;
                    }
                    try {
                        // 上限は、通信1回ごとでなく全体で数える
                        target.setNetworkTimeout(Runnable::run, rest);
                        found.put(schema, reader.tables(schema));
                        results.put(schema, new SchemaResult(schema, null));
                    } catch (SQLException e) {
                        lost = target.isClosed() || !target.isValid(5);
                        if (lost && found.isEmpty()) {
                            throw e;
                        }
                        log.warn("スキーマの取込に失敗しました: 接続 {} SQLState {}", connection.getId(), e.getSQLState());
                        results.put(schema, new SchemaResult(schema, "READ_FAILED"));
                    }
                }
                return null;
            });
        } catch (SQLException e) {
            log.warn("スキーマの取込に失敗しました: 接続 {} SQLState {}", connection.getId(), e.getSQLState());
            throw new ApiException(ErrorCode.TARGET_DB_UNAVAILABLE);
        }
    }

    private ImportResult save(
            Long connectionId, Map<String, List<TableMeta>> found, Map<String, SchemaResult> results) {
        List<TableMeta> before = store.load(connectionId);
        // 前にあって今は無いスキーマは、テーブルが無くなったものとして消す
        for (TableMeta table : before) {
            if (!results.containsKey(table.schema())) {
                found.putIfAbsent(table.schema(), List.of());
            }
        }
        Diff diff = new Diff();
        found.forEach((schema, tables) -> {
            transaction.executeWithoutResult(status -> {
                store.replace(connectionId, schema, tables);
                cacheRevision.advanceAfterCommit();
            });
            diff.compare(before.stream().filter(t -> t.schema().equals(schema)).toList(), tables);
        });
        connections.imported(connectionId);
        SchemaCatalog catalog = new SchemaCatalog(store.load(connectionId));
        int removedCustomizations = listeners.stream()
                .mapToInt(listener -> listener.imported(connectionId, catalog))
                .sum();
        return new ImportResult(
                List.copyOf(results.values()),
                found.values().stream().mapToInt(List::size).sum(),
                found.values().stream()
                        .flatMap(List::stream)
                        .mapToInt(table -> table.columns().size())
                        .sum(),
                List.copyOf(diff.added),
                List.copyOf(diff.changed),
                List.copyOf(diff.removed),
                removedCustomizations);
    }

    private static final class Diff {
        private final Set<String> added = new TreeSet<>();
        private final Set<String> changed = new TreeSet<>();
        private final Set<String> removed = new TreeSet<>();

        void compare(List<TableMeta> before, List<TableMeta> after) {
            Map<String, TableMeta> old = byName(before);
            Map<String, TableMeta> now = byName(after);
            now.forEach((name, table) -> {
                TableMeta previous = old.get(name);
                if (previous == null) {
                    added.add(name);
                    return;
                }
                if (previous.view() != table.view()
                        || !Objects.equals(previous.remarks(), table.remarks())
                        || !Objects.equals(previous.constraints(), table.constraints())) {
                    changed.add(name);
                }
                for (ColumnMeta column : table.columns()) {
                    var same = previous.column(column.name());
                    if (same.isEmpty()) {
                        added.add(name + "." + column.name());
                    } else if (!same.get().equals(column)) {
                        changed.add(name + "." + column.name());
                    }
                }
                new ArrayList<>(previous.columns())
                        .stream()
                                .filter(column -> table.column(column.name()).isEmpty())
                                .forEach(column -> removed.add(name + "." + column.name()));
            });
            old.keySet().stream().filter(name -> !now.containsKey(name)).forEach(removed::add);
        }

        private static Map<String, TableMeta> byName(List<TableMeta> tables) {
            Map<String, TableMeta> result = new LinkedHashMap<>();
            tables.forEach(table -> result.put(table.schema() + "." + table.name(), table));
            return result;
        }
    }
}
