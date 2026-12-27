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

import cherry.mastermeister.audit.AuditEntry;
import cherry.mastermeister.audit.AuditService;
import cherry.mastermeister.audit.AuditType;
import cherry.mastermeister.audit.BulkReads;
import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.csv.CsvWriter;
import cherry.mastermeister.common.csv.Spool;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import cherry.mastermeister.common.error.FieldError;
import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.permission.AccessService;
import cherry.mastermeister.permission.AccessService.Access;
import cherry.mastermeister.query.QueryParameter.Bound;
import cherry.mastermeister.query.QueryRunner.ResultColumn;
import cherry.mastermeister.query.sql.BoundQuery;
import cherry.mastermeister.query.sql.CheckedQuery;
import cherry.mastermeister.query.sql.QueryChecker;
import cherry.mastermeister.query.sql.QueryScope;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

/** クエリの実行と、その続き（QRY-001〜006）。 */
@Service
class QueryService {

    /** @param savedQueryId 保存クエリをそのまま実行するとき。sql は使わない */
    record RunRequest(String sql, Long savedQueryId, String schema, List<QueryParameter> parameters, Integer size) {}

    /**
     * 結果の1ページ。
     *
     * @param executionId 続きのページと CSV を求めるときの番号（履歴の番号）
     * @param limited 見られる行数の上限に届いたか。続きがあるかもしれないが、見られない
     */
    record Result(
            long executionId,
            List<ResultColumn> columns,
            List<List<String>> rows,
            int page,
            int size,
            boolean hasNext,
            boolean limited,
            long elapsedMillis) {}

    private static final Set<Integer> SIZES = Set.of(50, 100, 200);
    private static final int DEFAULT_SIZE = 100;
    private static final int MAX_CELL = 1_000;

    private final AccessService accessService;
    private final SavedQueryService savedQueries;
    private final QueryHistoryService history;
    private final QueryRunner runner;
    private final AuditService audit;
    private final BulkReads bulkReads;
    private final AppProperties properties;
    private final Clock clock;
    private final MeterRegistry meters;

    QueryService(
            AccessService accessService,
            SavedQueryService savedQueries,
            QueryHistoryService history,
            QueryRunner runner,
            AuditService audit,
            BulkReads bulkReads,
            AppProperties properties,
            Clock clock,
            MeterRegistry meters) {
        this.accessService = accessService;
        this.savedQueries = savedQueries;
        this.history = history;
        this.runner = runner;
        this.audit = audit;
        this.bulkReads = bulkReads;
        this.properties = properties;
        this.clock = clock;
        this.meters = meters;
    }

    private void measure(String result, long elapsedMillis) {
        meters.timer("mm.query.execution", "result", result).record(Duration.ofMillis(elapsedMillis));
    }

    QueryScope scope(Access access, String schema) {
        // 読める列が1つも無いスキーマは、無いものとする
        if (schema == null || !access.tables().schemas().contains(schema)) {
            throw ApiException.notFound();
        }
        return new QueryScope(
                access.connection().getDbType(),
                access.tables(),
                schema,
                properties.query().extraFunctions());
    }

    /** 書いている途中の SQL を調べる。パラメータの名前は、誤りがあっても分かる範囲で返す。 */
    List<CheckedQuery.Parameter> inspect(long userId, long connectionId, String schema, String sql) {
        return QueryChecker.check(sql, scope(accessService.require(userId, connectionId), schema))
                .parameters();
    }

    List<CheckedQuery.Parameter> parameterNames(long userId, long connectionId, String schema, String sql) {
        return QueryChecker.parameterNames(sql, scope(accessService.require(userId, connectionId), schema)).stream()
                .map(name -> new CheckedQuery.Parameter(name, ValueType.STRING, false))
                .toList();
    }

    Result run(long userId, long connectionId, RunRequest request) {
        Access access = accessService.require(userId, connectionId);
        SavedQuery saved =
                request.savedQueryId() == null ? null : savedQueries.requireVisible(userId, request.savedQueryId());
        String sql = saved == null ? request.sql() : saved.getSql();
        if (sql == null || sql.isBlank()) {
            throw ApiException.validation("sql", FieldError.REQUIRED);
        }
        int size = size(request.size());
        QueryScope scope = scope(access, request.schema());
        AuditEntry entry = AuditEntry.of(AuditType.QUERY_EXECUTED, userId)
                .connection(connectionId)
                .target(saved == null ? request.schema() : saved.getName())
                .with("schema", request.schema())
                .with("savedQueryId", request.savedQueryId());
        CheckedQuery checked;
        try {
            checked = QueryChecker.check(sql, scope);
        } catch (ApiException e) {
            audit.failure(
                    entry.with("token", e.details().get("token")),
                    String.valueOf(e.details().get("reason")));
            throw e;
        }
        Bound bound = QueryParameter.bind(checked, request.parameters());
        QueryExecution execution = new QueryExecution(
                userId, connectionId, request.schema(), sql, bound.parameters(), saved, clock.instant());
        long started = System.nanoTime();
        try {
            Result result = read(access, execution, checked, bound, 1, size);
            execution.finish(
                    QueryExecution.SUCCESS,
                    result.rows().size(),
                    result.hasNext() || result.limited(),
                    result.elapsedMillis());
            measure(QueryExecution.SUCCESS, result.elapsedMillis());
            long id = history.add(execution);
            audit.success(entry.with("executionId", id)
                    .with("rows", result.rows().size())
                    .with("elapsedMillis", result.elapsedMillis()));
            bulkReads.check(userId, connectionId, "query:" + id, result.rows().size());
            return new Result(
                    id,
                    result.columns(),
                    result.rows(),
                    1,
                    size,
                    result.hasNext(),
                    result.limited(),
                    result.elapsedMillis());
        } catch (ApiException e) {
            execution.finish(e.code().name(), null, false, millis(started));
            measure(e.code().name(), millis(started));
            audit.failure(
                    entry.with("executionId", history.add(execution)), e.code().name());
            throw e;
        }
    }

    private static long millis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static int size(Integer size) {
        int result = size == null ? DEFAULT_SIZE : size;
        if (!SIZES.contains(result)) {
            throw ApiException.validation("size", FieldError.INVALID_VALUE);
        }
        return result;
    }

    /** 実行したものの、別のページ。元の実行の続きなので、履歴には残さない。 */
    Result page(long userId, long connectionId, long executionId, Integer page, Integer size) {
        Continued continued = resume(userId, connectionId, executionId);
        int number = page == null ? 1 : page;
        int rows = size(size);
        if (number < 1 || (long) (number - 1) * rows >= properties.query().maxRows()) {
            throw ApiException.validation("page", FieldError.OUT_OF_RANGE);
        }
        Result result =
                read(continued.access(), continued.execution(), continued.checked(), continued.bound(), number, rows);
        bulkReads.check(
                userId, connectionId, "query:" + executionId, result.rows().size());
        return result;
    }

    private record Continued(Access access, QueryExecution execution, CheckedQuery checked, Bound bound) {}

    /** 権限は、実行したときではなく、今のもので確かめ直す。 */
    private Continued resume(long userId, long connectionId, long executionId) {
        Access access = accessService.require(userId, connectionId);
        QueryExecution execution = history.requireOwn(userId, connectionId, executionId);
        CheckedQuery checked = QueryChecker.check(execution.getSql(), scope(access, execution.getSchemaName()));
        return new Continued(access, execution, checked, QueryParameter.bind(checked, execution.getParameters()));
    }

    private Result read(
            Access access, QueryExecution execution, CheckedQuery checked, Bound bound, int page, int size) {
        BoundQuery query = checked.bind(bound.values());
        int skip = (page - 1) * size;
        // 上限までは、次があるかを知るために1行多く読む
        int visible = Math.min(size, properties.query().maxRows() - skip);
        List<ResultColumn> columns = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        long started = System.nanoTime();
        runner.run(
                access.connection(),
                execution.getSchemaName(),
                execution.getSql(),
                query,
                skip,
                visible + 1,
                new QueryRunner.Sink() {
                    @Override
                    public void columns(List<ResultColumn> found) {
                        columns.addAll(found);
                    }

                    @Override
                    public void row(List<String> values) {
                        rows.add(values.stream().map(QueryService::shorten).toList());
                    }
                });
        long elapsed = millis(started);
        boolean more = rows.size() > visible;
        boolean atLimit = skip + visible >= properties.query().maxRows();
        return new Result(
                execution.getId() == null ? 0 : execution.getId(),
                columns,
                more ? List.copyOf(rows.subList(0, visible)) : rows,
                page,
                size,
                more && !atLimit,
                more && atLimit,
                elapsed);
    }

    private static String shorten(String value) {
        return value == null || value.length() <= MAX_CELL || value.codePointCount(0, value.length()) <= MAX_CELL
                ? value
                : value.substring(0, value.offsetByCodePoints(0, MAX_CELL)) + "…";
    }

    /** 結果の全件を CSV にする。閉じるのは呼び出し元 */
    Spool export(long userId, long connectionId, long executionId, boolean guardFormulas) throws IOException {
        Continued continued = resume(userId, connectionId, executionId);
        AuditEntry entry = AuditEntry.of(AuditType.RECORDS_EXPORTED, userId)
                .connection(connectionId)
                .target("query:" + executionId);
        int max = properties.csv().maxExportRows();
        Spool spool = new Spool();
        boolean done = false;
        try {
            CsvSink sink = new CsvSink(new CsvWriter(spool.output()), guardFormulas, max);
            runner.run(
                    continued.access().connection(),
                    continued.execution().getSchemaName(),
                    continued.execution().getSql(),
                    continued.checked().bind(continued.bound().values()),
                    0,
                    max + 1,
                    sink);
            sink.csv.flush();
            audit.success(entry.with("rows", sink.rows));
            done = true;
            return spool;
        } catch (ApiException e) {
            audit.failure(entry, e.code().name());
            throw e;
        } finally {
            if (!done) {
                spool.close();
            }
        }
    }

    private static final class CsvSink implements QueryRunner.Sink {

        private final CsvWriter csv;
        private final boolean guard;
        private final int max;
        private List<ResultColumn> columns = List.of();
        private int rows;

        private CsvSink(CsvWriter csv, boolean guard, int max) {
            this.csv = csv;
            this.guard = guard;
            this.max = max;
        }

        @Override
        public void columns(List<ResultColumn> found) throws IOException {
            columns = found;
            csv.row(found.stream()
                    .map(column -> guard ? CsvWriter.guardFormula(column.name()) : column.name())
                    .toList());
        }

        @Override
        public void row(List<String> values) throws IOException {
            if (++rows > max) {
                // 全体の件数は数えていないので、上限だけを示す
                throw new ApiException(
                        ErrorCode.CONFLICT, List.of(), Map.of("reason", "TOO_MANY_ROWS", "max", max), null);
            }
            csv.row(IntStream.range(0, values.size())
                    .mapToObj(i -> cell(values.get(i), columns.get(i).valueType()))
                    .toList());
        }

        private String cell(String value, ValueType type) {
            boolean text = type == ValueType.STRING || type == ValueType.OTHER;
            return guard && text ? CsvWriter.guardFormula(value) : value;
        }
    }
}
