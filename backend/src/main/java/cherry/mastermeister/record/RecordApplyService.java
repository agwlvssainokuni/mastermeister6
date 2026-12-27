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
package cherry.mastermeister.record;

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.TargetErrors;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.dialect.WriteFailure;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.schema.ConstraintMeta;
import cherry.mastermeister.record.RecordChanges.Operation;
import cherry.mastermeister.record.RecordChanges.Prepared;
import cherry.mastermeister.record.RecordChanges.RowError;
import cherry.mastermeister.record.RecordTables.Target;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 未反映の変更をまとめて反映する（REC-021〜024）。1件でも失敗したら、全部を取り消す。 */
@Service
class RecordApplyService {

    record ApplyRequest(String schema, String table, String definitionVersion, List<RecordChanges.Change> changes) {}

    record Applied(int created, int updated, int deleted) {}

    /** 監査の1件に入れる行の数。詳細の長さの上限を超えないように分ける */
    private static final int AUDIT_ROWS = 1000;

    /** 1件に入れる長さ。列の多いテーブルでは、行の数より先にこちらで分ける */
    private static final int AUDIT_LENGTH = 900_000;

    private final RecordTables tables;
    private final TargetDatabases databases;
    private final AuditService audit;
    private final AppProperties properties;
    private final MeterRegistry meters;
    private final ObjectMapper objectMapper;

    RecordApplyService(
            RecordTables tables,
            TargetDatabases databases,
            AuditService audit,
            AppProperties properties,
            MeterRegistry meters,
            ObjectMapper objectMapper) {
        this.tables = tables;
        this.databases = databases;
        this.audit = audit;
        this.properties = properties;
        this.meters = meters;
        this.objectMapper = objectMapper;
    }

    Applied apply(long userId, long connectionId, ApplyRequest request) {
        Target target = tables.require(userId, connectionId, request.schema(), request.table());
        AuditEntry entry = AuditEntry.of(AuditType.RECORDS_APPLIED, userId)
                .connection(connectionId)
                .target(target.name());
        try {
            if (!RecordDefinition.of(target).version().equals(request.definitionVersion())) {
                throw new ApiException(ErrorCode.REVISION_CHANGED);
            }
            List<Prepared> changes = RecordChanges.prepare(
                    target.table(), request.changes(), properties.records().maxChanges());
            write(connectionId, target, changes);
            auditRows(entry, changes);
            for (Operation operation : Operation.values()) {
                meters.counter("mm.records.applied", "operation", operation.name())
                        .increment(count(changes, operation));
            }
            return new Applied(
                    count(changes, Operation.CREATE),
                    count(changes, Operation.UPDATE),
                    count(changes, Operation.DELETE));
        } catch (ApiException e) {
            audit.failure(
                    entry.with(
                            "changes",
                            request.changes() == null ? 0 : request.changes().size()),
                    e.code().name());
            throw e;
        }
    }

    private static int count(List<Prepared> changes, Operation operation) {
        return (int) changes.stream()
                .filter(change -> change.operation() == operation)
                .count();
    }

    private void auditRows(AuditEntry entry, List<Prepared> changes) {
        List<List<Map<String, Object>>> parts = new ArrayList<>();
        int length = 0;
        for (Prepared change : changes) {
            Map<String, Object> row = describe(change);
            int added = objectMapper.writeValueAsString(row).length() + 1;
            if (parts.isEmpty() || parts.getLast().size() >= AUDIT_ROWS || length + added > AUDIT_LENGTH) {
                parts.add(new ArrayList<>());
                length = 0;
            }
            parts.getLast().add(row);
            length += added;
        }
        for (int i = 0; i < parts.size(); i++) {
            audit.success(entry.with("created", count(changes, Operation.CREATE))
                    .with("updated", count(changes, Operation.UPDATE))
                    .with("deleted", count(changes, Operation.DELETE))
                    .with("part", parts.size() == 1 ? null : (i + 1) + "/" + parts.size())
                    .with("rows", parts.get(i)));
        }
    }

    /** 監査に残すのは、操作・主キー・列の名前だけ。値は残さない。 */
    private static Map<String, Object> describe(Prepared change) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("operation", change.operation());
        Map<String, String> key = new LinkedHashMap<>();
        change.keyForAudit().forEach((name, value) -> key.put(name, String.valueOf(value)));
        result.put("key", key);
        if (change.operation() != Operation.DELETE) {
            result.put("columns", List.copyOf(change.values().keySet()));
        }
        return result;
    }

    private void write(long connectionId, Target target, List<Prepared> changes) {
        try {
            databases.runInTransaction(
                    target.connection(), connection -> connection.setAutoCommit(false), connection -> {
                        check(connection, target, changes);
                        changes.stream()
                                .sorted(Comparator.comparing(Prepared::operation))
                                .forEachOrdered(change -> writeOne(connectionId, connection, target, change));
                        // 確定した後の取り消しは、何もしない
                        commit(connectionId, connection, target);
                        return null;
                    });
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, false);
        }
    }

    /** 変更と削除の行を排他して読み直し、画面で読んだときのままかを確かめる。 */
    private void check(Connection connection, Target target, List<Prepared> changes) throws SQLException {
        List<RowError> errors = new ArrayList<>();
        // いつも同じ順で排他し、互いに待ち合って止まるのを防ぐ
        List<Prepared> existing = changes.stream()
                .filter(change -> change.operation() != Operation.CREATE)
                .sorted(Comparator.comparing(change -> change.key().values().toString()))
                .toList();
        for (Prepared change : existing) {
            Optional<RecordRow> current = lock(connection, target, change);
            if (current.isEmpty()) {
                errors.add(new RowError(change.index(), null, "ROW_NOT_FOUND", null));
            } else if (!current.get().rowVersion().equals(change.rowVersion())) {
                errors.add(new RowError(change.index(), null, "ROW_CHANGED", current.get()));
            }
        }
        if (!errors.isEmpty()) {
            errors.sort(Comparator.comparing(RowError::index));
            throw rejected(errors);
        }
    }

    private Optional<RecordRow> lock(Connection connection, Target target, Prepared change) throws SQLException {
        try {
            return change.key()
                    .find(connection, target, true, properties.target().statementTimeout());
        } catch (SQLException e) {
            // 書き込みの権限が無ければ、書く前の排他で断られる
            if (target.dialect()
                    .classifyWriteFailure(e)
                    .filter(WriteFailure.DENIED_BY_DATABASE::equals)
                    .isPresent()) {
                throw rejected(
                        List.of(new RowError(change.index(), null, WriteFailure.DENIED_BY_DATABASE.name(), null)));
            }
            throw e;
        }
    }

    private static ApiException rejected(List<RowError> errors) {
        return new ApiException(ErrorCode.CHANGES_REJECTED, List.of(), Map.of("rowErrors", errors), null);
    }

    private void writeOne(long connectionId, Connection connection, Target target, Prepared change) {
        try {
            int affected = switch (change.operation()) {
                case CREATE -> insert(connection, target, change);
                case UPDATE -> update(connection, target, change);
                case DELETE -> delete(connection, target, change);
            };
            if (affected != 1) {
                // トリガーなどで、思ったとおりに書けなかった
                throw rejected(List.of(new RowError(change.index(), null, "ROW_NOT_FOUND", null)));
            }
        } catch (SQLException e) {
            WriteFailure failure = target.dialect()
                    .classifyWriteFailure(e)
                    .map(found -> direction(found, target, change.operation(), e))
                    .orElseThrow(() -> TargetErrors.reading(connectionId, e, false));
            throw rejected(
                    List.of(new RowError(change.index(), columnOf(target, change, failure, e), failure.name(), null)));
        }
    }

    /** 参照のどちらの側の問題か。対象DB の文言は、設定された言語によって変わるため、操作と制約の持ち主で決める。 */
    private static WriteFailure direction(WriteFailure failure, Target target, Operation operation, SQLException e) {
        if (failure != WriteFailure.REFERENCED && failure != WriteFailure.REFERENCE_NOT_FOUND) {
            return failure;
        }
        return switch (operation) {
            case CREATE -> WriteFailure.REFERENCE_NOT_FOUND;
            case DELETE -> WriteFailure.REFERENCED;
            case UPDATE ->
                target.dialect()
                        .violatedTable(e)
                        .map(owner -> owner.equals(target.table().table().name())
                                ? WriteFailure.REFERENCE_NOT_FOUND
                                : WriteFailure.REFERENCED)
                        .orElse(failure);
        };
    }

    /** 確かめを確定のときまで遅らせる制約（DEFERRABLE）は、ここで初めて断られる。どの行かは分からない。 */
    private void commit(long connectionId, Connection connection, Target target) {
        try {
            connection.commit();
        } catch (SQLException e) {
            WriteFailure failure = target.dialect()
                    .classifyWriteFailure(e)
                    .orElseThrow(() -> TargetErrors.reading(connectionId, e, false));
            throw rejected(List.of(new RowError(null, null, failure.name(), null)));
        }
    }

    private static String tableOf(Target target) {
        return target.dialect()
                .qualified(
                        target.table().table().schema(), target.table().table().name());
    }

    private int execute(Connection connection, Dialect dialect, Sql sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql.text())) {
            statement.setQueryTimeout(
                    (int) properties.target().statementTimeout().toSeconds());
            sql.bind(dialect, statement);
            return statement.executeUpdate();
        }
    }

    private int delete(Connection connection, Target target, Prepared change) throws SQLException {
        Dialect dialect = target.dialect();
        return execute(
                connection,
                dialect,
                new Sql()
                        .append("DELETE FROM " + tableOf(target))
                        .append(change.key().where(dialect)));
    }

    private int update(Connection connection, Target target, Prepared change) throws SQLException {
        Dialect dialect = target.dialect();
        Sql sql = new Sql().append("UPDATE " + tableOf(target) + " SET ");
        String separator = "";
        for (var entry : change.values().entrySet()) {
            sql.append(separator + dialect.quote(entry.getKey()) + " = ").value(entry.getValue());
            separator = ", ";
        }
        return execute(connection, dialect, sql.append(change.key().where(dialect)));
    }

    private int insert(Connection connection, Target target, Prepared change) throws SQLException {
        Dialect dialect = target.dialect();
        Sql names = new Sql();
        Sql values = new Sql();
        change.values().forEach((name, value) -> {
            String separator = names.isEmpty() ? "" : ", ";
            names.append(separator + dialect.quote(name));
            values.append(separator).value(value);
        });
        Sql sql = new Sql().append("INSERT INTO " + tableOf(target));
        if (names.isEmpty()) {
            sql.append(dialect.catalogIsSchema() ? " () VALUES ()" : " DEFAULT VALUES");
        } else {
            sql.append(" (").append(names).append(") VALUES (").append(values).append(")");
        }
        Optional<String> generated = target.table().primaryKey().stream()
                .filter(column -> column.autoNumber() && change.values().get(column.name()) == null)
                .map(ColumnMeta::name)
                .findFirst();
        if (generated.isEmpty()) {
            return execute(connection, dialect, sql);
        }
        try (PreparedStatement statement = connection.prepareStatement(sql.text(), new String[] {generated.get()})) {
            statement.setQueryTimeout(
                    (int) properties.target().statementTimeout().toSeconds());
            sql.bind(dialect, statement);
            int affected = statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    change.generated().put(generated.get(), keys.getString(1));
                }
            }
            return affected;
        }
    }

    /**
     * どの列の問題か。対象DB の文言に、列か制約の名前があるかで決める。文言そのものは外に出さない。
     *
     * @return 見せてよい列で、1つに決まるときだけ
     */
    private static String columnOf(Target target, Prepared change, WriteFailure failure, SQLException e) {
        RecordTable table = target.table();
        // H2 の文言には SQL の全文が付いていて、変えた列の名前がすべて入っている
        String message = target.dialect().errorMessage(e);
        List<String> candidates = new ArrayList<>();
        for (ConstraintMeta constraint : table.table().constraints()) {
            boolean related = (failure == WriteFailure.DUPLICATE && constraint.kind() == ConstraintMeta.Kind.UNIQUE)
                    || (failure == WriteFailure.REFERENCE_NOT_FOUND
                            && constraint.kind() == ConstraintMeta.Kind.FOREIGN_KEY);
            if (related && mentions(message, constraint.name())) {
                candidates.addAll(constraint.columns());
            }
        }
        if (candidates.isEmpty() && failure != WriteFailure.REFERENCED) {
            change.values().keySet().stream()
                    .filter(name -> mentions(message, name))
                    .forEach(candidates::add);
        }
        return candidates.stream()
                .filter(name -> table.column(name).isPresent())
                .findFirst()
                .orElse(null);
    }

    /** 名前が、ほかの名前の一部でなく、1つの語として出てくるか */
    private static boolean mentions(String message, String name) {
        return Pattern.compile(
                        "(?<![\\p{L}\\p{N}_])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}_])", Pattern.CASE_INSENSITIVE)
                .matcher(message)
                .find();
    }
}
