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
package cherry.mastermeister.common;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.support.ApiTest;
import cherry.mastermeister.support.TargetDatabase;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** {@code MM_OTLP_ENDPOINT} を設定したときの、トレースと指標（PLT-032）。 */
@Import(TelemetryTest.Recorder.class)
@TestPropertySource(
        properties = {
            "management.otlp.metrics.export.step=1s",
            "management.opentelemetry.tracing.export.schedule-delay=100ms",
        })
// 受け取る側を止めた後も、送り続けさせない
@DirtiesContext
class TelemetryTest extends ApiTest {

    /** 送られてきたもの。道ごとに、最後の本文 */
    private static final Map<String, String> RECEIVED = new ConcurrentHashMap<>();

    private static final HttpServer RECEIVER;

    // 環境変数と同じ道で読ませるため、アプリの設定を読む前に決めておく
    static {
        try {
            RECEIVER = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        RECEIVER.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            RECEIVED.merge(
                    exchange.getRequestURI().getPath(), new String(body, StandardCharsets.ISO_8859_1), String::concat);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        RECEIVER.start();
        System.setProperty(
                "MM_OTLP_ENDPOINT", "http://localhost:" + RECEIVER.getAddress().getPort() + "/");
    }

    @AfterAll
    static void stop() {
        System.clearProperty("MM_OTLP_ENDPOINT");
        RECEIVER.stop(0);
    }

    @TestConfiguration
    static class Recorder {

        static final Queue<SpanData> SPANS = new ConcurrentLinkedQueue<>();

        @Bean
        SpanExporter recordingExporter() {
            return new SpanExporter() {
                @Override
                public CompletableResultCode export(Collection<SpanData> spans) {
                    SPANS.addAll(spans);
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            };
        }
    }

    @Autowired
    private MeterRegistry meters;

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void 一覧の要求1件が_対象DB_の_SQL_までの1本のトレースになり_値は載らない() throws Exception {
        TargetDatabase target = TargetDatabase.of(DbType.H2);
        createUser("admin@example.com", true);
        Long userId = createUser("taro@example.com", false).getId();
        String admin = tokenOf("admin@example.com");
        String user = tokenOf("taro@example.com");
        MvcTestResult created = post("/api/admin/connections", admin, target.settings("販売管理"));
        String connection = value(created, "$.id").toString();
        assertThat(post("/api/admin/connections/" + connection + "/import", admin, null))
                .hasStatusOk();
        Map<String, Object> scope = new HashMap<>(Map.of("schema", "sales"));
        assertThat(put(
                        "/api/admin/connections/" + connection + "/permissions",
                        admin,
                        Map.of(
                                "subject",
                                Map.of("type", "USER", "id", userId),
                                "scopes",
                                List.of(scope),
                                "field",
                                "PRIMARY",
                                "value",
                                "UPDATE")))
                .hasStatus(204);
        Recorder.SPANS.clear();

        String path = "/api/connections/" + connection + "/records/search";
        MvcTestResult result = post(
                path, user, Map.of("schema", "sales", "table", "orders", "where", "note <> '秘密の値' AND amount > 98765"));
        assertThat(result).as(body(result)).hasStatusOk();
        await(() -> Recorder.SPANS.stream().anyMatch(span -> span.getName().contains("/records/search")));

        SpanData root = Recorder.SPANS.stream()
                .filter(span -> span.getName().contains("/records/search"))
                .findFirst()
                .orElseThrow();
        List<SpanData> sql = Recorder.SPANS.stream()
                .filter(span -> span.getTraceId().equals(root.getTraceId())
                        && span.getName().startsWith("SELECT"))
                .toList();
        assertThat(sql)
                .hasSizeGreaterThanOrEqualTo(1)
                .allSatisfy(span -> assertThat(span.getParentSpanId()).isEqualTo(root.getSpanId()));
        assertThat(sql.getFirst().getAttributes().toString())
                .contains("db.query.text", "\"sales\".\"orders\"")
                .doesNotContain("秘密", "98765");

        // 対象DB の誤りは、番号だけを載せる
        MvcTestResult rejected = post(
                "/api/connections/" + connection + "/queries/run",
                user,
                Map.of("schema", "sales", "sql", "SELECT CAST('秘密の値' AS INT)"));
        assertThat(rejected).hasStatus(400);
        await(() -> Recorder.SPANS.stream().anyMatch(span -> span.getName().contains("/queries/run")));
        assertThat(Recorder.SPANS.toString()).contains("SQLState 22").doesNotContain("秘密");

        // 本当に送られている
        await(() -> RECEIVED.getOrDefault("/v1/traces", "").contains("db.query.text"));
        await(() -> RECEIVED.getOrDefault("/v1/metrics", "").contains("mm.query.execution"));
        assertThat(RECEIVED.get("/v1/metrics"))
                .contains("http.server.requests", "hikaricp.connections", "mm.target.sql", "mastermeister");
        assertThat(meters.find("mm.query.execution").tag("result", "SQL_FAILED").timer())
                .isNotNull()
                .satisfies(timer -> assertThat(timer.totalTime(java.util.concurrent.TimeUnit.SECONDS))
                        .isLessThan(Duration.ofMinutes(1).toSeconds()));
    }
}
