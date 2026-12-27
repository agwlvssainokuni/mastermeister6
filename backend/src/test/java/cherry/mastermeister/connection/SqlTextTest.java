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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** トレースに載せる SQL に、値を残さないこと（PLT-030・PLT-032）。 */
class SqlTextTest {

    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            POSTGRESQL ¦ SELECT "a1", b2 FROM t WHERE c = 'it''s' AND d > 12.5 LIMIT ?      ¦ SELECT "a1", b2 FROM t WHERE c = ? AND d > ? LIMIT ?
            POSTGRESQL ¦ SELECT '\\', 'secret' FROM t                                      ¦ SELECT ?, ? FROM t
            POSTGRESQL ¦ SELECT E'\\'', 'secret' FROM t                                    ¦ SELECT E?, ? FROM t
            MYSQL      ¦ SELECT '\\'', "secret", `n'ame`, 1e5 FROM t                       ¦ SELECT ?, ?, `n'ame`, ? FROM t
            H2         ¦ SELECT 'secret                                                    ¦ SELECT ?
            """)
    void 値を除いて_名前は残す(DbType type, String sql, String expected) {
        assertThat(SqlText.withoutValues(sql, type.dialect().syntax())).isEqualTo(expected);
    }
}
