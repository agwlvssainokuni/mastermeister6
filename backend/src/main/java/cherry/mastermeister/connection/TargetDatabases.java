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
package cherry.mastermeister.connection;

import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.pool.HikariPool;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 対象DB への接続のプール（CON-004）。接続ごとに、初めて使うときに作る。 */
@Component
public class TargetDatabases {

    private static final long BORROW_TIMEOUT_MS = 5_000;

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private final Map<Long, HikariDataSource> pools = new ConcurrentHashMap<>();
    private final TargetConnectionRepository repository;
    private final CredentialCipher cipher;
    private final AppProperties.Target properties;
    private final SqlObservations observations;
    private final MeterRegistry meters;

    TargetDatabases(
            TargetConnectionRepository repository,
            CredentialCipher cipher,
            AppProperties properties,
            SqlObservations observations,
            MeterRegistry meters) {
        this.repository = repository;
        this.cipher = cipher;
        this.properties = properties.target();
        this.observations = observations;
        this.meters = meters;
    }

    /**
     * 対象DB の接続を1本借りて処理する。
     *
     * @throws ApiException つながらないとき。SQL の失敗は {@link SQLException} のまま呼び出し元へ渡す
     */
    public <T> T run(TargetConnection connection, Work<T> work) throws SQLException {
        try (Connection borrowed = borrow(connection)) {
            return work.run(observations.observe(borrowed, connection.getDbType()));
        }
    }

    /** トランザクションの始め方 */
    @FunctionalInterface
    public interface Begin {
        void run(Connection connection) throws SQLException;
    }

    /**
     * トランザクションの中で処理し、最後は必ず取り消す。確定するときは、work の中で確定しておく。
     *
     * @param begin 自動の確定を止めるところまでを行う
     */
    public <T> T runInTransaction(TargetConnection connection, Begin begin, Work<T> work) throws SQLException {
        try (Connection borrowed = borrow(connection)) {
            Exception failure = null;
            try {
                begin.run(borrowed);
                return work.run(observations.observe(borrowed, connection.getDbType()));
            } catch (SQLException | RuntimeException e) {
                failure = e;
                throw e;
            } finally {
                finish(connection.getId(), borrowed, failure);
            }
        }
    }

    /** 後始末の失敗で、元の失敗を隠さない。後始末のできなかった接続は、プールに戻さずに捨てる。 */
    private void finish(Long id, Connection connection, Exception failure) throws SQLException {
        try {
            connection.rollback();
            connection.setAutoCommit(true);
            connection.setReadOnly(false);
        } catch (SQLException e) {
            HikariDataSource pool = pools.get(id);
            if (pool != null) {
                pool.evictConnection(connection);
            }
            if (failure == null) {
                throw e;
            }
            failure.addSuppressed(e);
        }
    }

    private Connection borrow(TargetConnection connection) throws SQLException {
        try {
            return pools.computeIfAbsent(connection.getId(), id -> open(id)).getConnection();
        } catch (SQLTransientConnectionException | HikariPool.PoolInitializationException e) {
            throw new ApiException(ErrorCode.TARGET_DB_UNAVAILABLE, e);
        }
    }

    private HikariDataSource open(Long id) {
        TargetConnection connection = repository.findById(id).orElseThrow(ApiException::notFound);
        HikariConfig config =
                config(connection.settings().withPassword(cipher.decrypt(connection.getPasswordCipher())));
        config.setPoolName("target-" + id);
        config.setMaximumPoolSize(properties.poolSize());
        config.setMinimumIdle(0);
        config.setIdleTimeout(60_000);
        config.setConnectionTimeout(BORROW_TIMEOUT_MS);
        // 使っている本数や待ちの数を、指標にする
        config.setMetricRegistry(meters);
        // 作るときにはつながない。つながらないことは、借りるときに分かる
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }

    /** プールを使わない1回だけの接続（CON-002）。 */
    Connection connectOnce(ConnectionSettings settings) throws SQLException {
        HikariConfig config = config(settings);
        java.util.Properties driver = new java.util.Properties();
        driver.putAll(config.getDataSourceProperties());
        driver.setProperty("user", settings.username());
        driver.setProperty("password", settings.password());
        return java.sql.DriverManager.getConnection(config.getJdbcUrl(), driver);
    }

    private static HikariConfig config(ConnectionSettings settings) {
        var dialect = settings.type().dialect();
        HikariConfig config = new HikariConfig();
        StringBuilder url = new StringBuilder(dialect.jdbcUrl(settings.host(), settings.port(), settings.database()));
        if (settings.type() == DbType.H2) {
            // H2 は、知らない名前を接続のプロパティで受け付けない版があるため URL に付ける
            settings.parameters().forEach(parameter -> url.append(';').append(parameter));
            url.append(";IFEXISTS=TRUE");
        } else {
            for (String parameter : settings.parameters()) {
                String[] pair = parameter.split("=", 2);
                config.addDataSourceProperty(pair[0], pair[1]);
            }
            dialect.fixedParameters().forEach(config::addDataSourceProperty);
        }
        config.setJdbcUrl(url.toString());
        config.setUsername(settings.username());
        config.setPassword(settings.password());
        config.setConnectionInitSql(dialect.initialSql());
        return config;
    }

    /**
     * 設定を変えた・無効にしたときに、プールを閉じる。
     *
     * <p>確定の後に閉じる。先に閉じると、その間に来た要求が、変わる前の設定でプールを作り直してしまう。
     */
    void closeAfterCommit(Long id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                close(id);
            }
        });
    }

    private void close(Long id) {
        HikariDataSource pool = pools.remove(id);
        if (pool != null) {
            pool.close();
        }
    }

    @PreDestroy
    void closeAll() {
        pools.keySet().forEach(this::close);
    }

    /** テストと監視のため */
    DataSource dataSource(Long id) {
        return pools.get(id);
    }
}
