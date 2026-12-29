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
package cherry.mastermeister.query.sql;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.DbType;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.support.TargetDatabase;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 引用符を付けずに書く名前（QRY-021）が、そのまま使えるかを、対象DB 自身に判定させる。
 *
 * <p>予約語は、対象DB の版が上がると増える。対象DB が持つ語の一覧をすべて試して、{@link Names} の一覧からの漏れを見つける。
 */
@Tag("container")
class NamesDbTest {

    @ParameterizedTest
    @EnumSource(names = {"POSTGRESQL", "MYSQL", "MARIADB"})
    void 対象DB_の予約語は_引用符を付けて書く(DbType type) throws SQLException {
        Dialect dialect = type.dialect();
        List<String> rejected = new ArrayList<>();
        try (Connection connection = TargetDatabase.of(type).open();
                Statement statement = connection.createStatement()) {
            List<String> words = words(statement, type);
            assertThat(words).hasSizeGreaterThan(400);
            for (String word : words) {
                String quoted = dialect.quote(word);
                String written = Names.write(dialect, word);
                // ビルダーが名前を書く所のすべて: テーブル・別名・列・見出し
                String sql = "WITH %1$s AS (SELECT 1 AS %1$s) SELECT %2$s.%2$s AS %2$s FROM %2$s %2$s"
                        .formatted(quoted, written);
                try {
                    statement.executeQuery(sql).close();
                } catch (SQLException e) {
                    rejected.add(word);
                }
            }
        }
        assertThat(rejected).isEmpty();
    }

    private static List<String> words(Statement statement, DbType type) throws SQLException {
        String sql = type == DbType.POSTGRESQL
                ? "SELECT word FROM pg_get_keywords()"
                : "SELECT word FROM information_schema.keywords";
        List<String> words = new ArrayList<>();
        try (var rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                words.add(rs.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        return words;
    }
}
