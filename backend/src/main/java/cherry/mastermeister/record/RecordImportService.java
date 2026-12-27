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

import cherry.mastermeister.audit.BulkReads;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.csv.CsvReader;
import cherry.mastermeister.common.csv.CsvReader.MalformedCsvException;
import cherry.mastermeister.common.csv.CsvReader.Row;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.TargetDatabases;
import cherry.mastermeister.connection.TargetErrors;
import cherry.mastermeister.record.CsvChanges.Planned;
import cherry.mastermeister.record.CsvChanges.Problem;
import cherry.mastermeister.record.RecordTables.Target;
import java.nio.charset.CharacterCodingException;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** CSV を調べて、未反映の変更として返す（REC-041）。対象DB は変えない。 */
@Service
class RecordImportService {

    /** @param row 今の行 @param values 変える列だけの値 */
    record Changed(RecordRow row, Map<String, String> values) {}

    record Imported(List<Map<String, String>> added, List<Changed> changed, int unchanged) {}

    private static final int MAX_PROBLEMS = 1_000;

    private final RecordTables tables;
    private final TargetDatabases databases;
    private final BulkReads bulkReads;
    private final AppProperties properties;

    RecordImportService(RecordTables tables, TargetDatabases databases, BulkReads bulkReads, AppProperties properties) {
        this.tables = tables;
        this.databases = databases;
        this.bulkReads = bulkReads;
        this.properties = properties;
    }

    Imported read(
            long userId, long connectionId, String schema, String table, String definitionVersion, byte[] content) {
        Target target = tables.require(userId, connectionId, schema, table);
        if (content.length > properties.csv().maxImportSize().toBytes()) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE);
        }
        if (!RecordDefinition.of(target).version().equals(definitionVersion)) {
            throw new ApiException(ErrorCode.REVISION_CHANGED);
        }
        if (target.table().rowRestriction() != null) {
            throw ApiException.conflict("CSV_NEEDS_KEY");
        }
        CsvChanges changes = parse(target, content);
        try {
            databases.run(target.connection(), connection -> {
                changes.compare(connection, properties.target().statementTimeout());
                return null;
            });
        } catch (SQLException e) {
            throw TargetErrors.reading(connectionId, e, false);
        }
        throwIfInvalid(changes.problems());
        int max = properties.records().maxChanges();
        if (changes.planned().size() > max) {
            throw RecordExportService.tooMany(
                    "TOO_MANY_CHANGES", changes.planned().size(), max);
        }
        List<Changed> changed = changes.planned().stream()
                .filter(planned -> planned.base() != null)
                .map(planned ->
                        new Changed(planned.base().shortened(), planned.change().values()))
                .toList();
        bulkReads.check(userId, connectionId, target.name(), changed.size());
        return new Imported(
                changes.planned().stream()
                        .filter(planned -> planned.base() == null)
                        .map((Planned planned) -> planned.change().values())
                        .toList(),
                changed,
                changes.unchanged());
    }

    private CsvChanges parse(Target target, byte[] content) {
        CsvChanges changes = new CsvChanges(target);
        try {
            CsvReader reader = new CsvReader(CsvReader.decode(content));
            Row header = reader.next();
            if (header == null) {
                throw invalid(List.of(new Problem("", 1, FieldError.REQUIRED)));
            }
            changes.header(header);
            // 列の対応が決まらなければ、値の行は読めない
            throwIfInvalid(changes.problems());
            int max = properties.csv().maxExportRows();
            for (Row row = reader.next(); row != null; row = reader.next()) {
                changes.line(row);
                if (changes.lineCount() > max) {
                    throw RecordExportService.tooMany("TOO_MANY_ROWS", changes.lineCount(), max);
                }
            }
            return changes;
        } catch (CharacterCodingException e) {
            throw invalid(List.of(new Problem("", null, FieldError.INVALID_CHARACTER)));
        } catch (MalformedCsvException e) {
            throw invalid(List.of(new Problem("", e.row(), FieldError.MALFORMED)));
        }
    }

    private static void throwIfInvalid(List<Problem> problems) {
        if (!problems.isEmpty()) {
            throw invalid(problems);
        }
    }

    private static ApiException invalid(List<Problem> problems) {
        List<Problem> first = problems.stream()
                .sorted(Comparator.comparing(Problem::line, Comparator.nullsFirst(Comparator.naturalOrder())))
                .limit(MAX_PROBLEMS)
                .toList();
        return new ApiException(
                ErrorCode.VALIDATION_FAILED, List.of(), Map.of("errors", first, "errorCount", problems.size()), null);
    }
}
