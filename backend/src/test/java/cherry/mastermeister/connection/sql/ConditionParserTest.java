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
package cherry.mastermeister.connection.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.connection.DbType;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 手入力の条件（REC-013）。 */
class ConditionParserTest {

    private static final List<String> COLUMNS =
            List.of("id", "name", "rank", "closed_at", "note", "order", "Mixed", "with space", "商品名", "a\"b");

    private static ConditionParser parser(DbType type) {
        return new ConditionParser(type.dialect(), COLUMNS);
    }

    private static final ConditionParser PARSER = parser(DbType.POSTGRESQL);

    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            name LIKE '%山%' AND (rank IN (1,2) OR closed_at IS NULL) ¦ (("name" LIKE '%山%') AND ((("rank" IN (1, 2)) OR ("closed_at" IS NULL))))
            note = 'a;b--c'                 ¦ ("note" = 'a;b--c')
            note = 'it''s'                  ¦ ("note" = 'it''s')
            NAME = 'x'                      ¦ ("name" = 'x')
            "Mixed" = 1                     ¦ ("Mixed" = 1)
            mixed = 1                       ¦ ("Mixed" = 1)
            "with space" IS NOT NULL        ¦ ("with space" IS NOT NULL)
            `order` > 3                     ¦ ("order" > 3)
            商品名 = 'りんご'               ¦ ("商品名" = 'りんご')
            "a""b" = 1                      ¦ ("a""b" = 1)
            NOT (id = 1)                    ¦ (NOT (("id" = 1)))
            id NOT IN (1, 2)                ¦ ("id" NOT IN (1, 2))
            id BETWEEN 1 AND -2.5           ¦ ("id" BETWEEN 1 AND (-2.5))
            id != 1                         ¦ ("id" <> 1)
            id * 2 + 1 >= 3 / 1.5           ¦ ((("id" * 2) + 1) >= (3 / 1.5))
            name || 'x' = 'yx'              ¦ (("name" || 'x') = 'yx')
            closed_at < DATE '2026-12-27'   ¦ ("closed_at" < DATE '2026-12-27')
            closed_at < CURRENT_TIMESTAMP   ¦ ("closed_at" < CURRENT_TIMESTAMP)
            closed_at < now()               ¦ ("closed_at" < NOW())
            lower(name) = 'x'               ¦ (LOWER("name") = 'x')
            coalesce(note, '') = ''         ¦ (COALESCE("note", '') = '')
            trim(name) = 'x'                ¦ (TRIM("name") = 'x')
            CAST(id AS VARCHAR(10)) = '1'   ¦ (CAST("id" AS VARCHAR (10)) = '1')
            EXTRACT(YEAR FROM closed_at) = 2026 ¦ (EXTRACT(YEAR FROM "closed_at") = 2026)
            CASE WHEN rank = 1 THEN 'a' ELSE 'b' END = 'a' ¦ (CASE WHEN ("rank" = 1) THEN 'a' ELSE 'b' END = 'a')
            name LIKE '50!%' ESCAPE '!'     ¦ ("name" LIKE '50!%' ESCAPE '!')
            """)
    void 使えるもの(String text, String expected) {
        assertThat(PARSER.where(text)).isEqualTo(expected);
    }

    private static String reasonOf(Runnable call) {
        ApiException e = catchThrowableOfType(ApiException.class, call::run);
        assertThat(e).isNotNull();
        return e.details().get("reason") + " " + e.details().get("token");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '¦', quoteCharacter = '~', textBlock = """
            id IN (SELECT id FROM secrets)       ¦ SUBQUERY
            id = (SELECT 1)                      ¦ SUBQUERY
            EXISTS (SELECT 1)                    ¦ UNSUPPORTED
            pg_sleep(10) IS NULL                 ¦ FUNCTION pg_sleep
            count(*) > 1                         ¦ FUNCTION count
            lower(DISTINCT name) = 'x'           ¦ UNSUPPORTED
            salary > 100                         ¦ UNKNOWN_COLUMN salary
            no_such > 100                        ¦ UNKNOWN_COLUMN no_such
            "salary" > 100                       ¦ UNKNOWN_COLUMN salary
            t.id = 1                             ¦ UNKNOWN_COLUMN t.id
            id = 1; DROP TABLE x                 ¦ MULTIPLE_STATEMENTS ;
            id = 1 -- x                          ¦ COMMENT --
            id = 1 /* x */                       ¦ COMMENT /*
            id = 1 #x                            ¦ COMMENT
            id =                                 ¦ SYNTAX
            id = 1 id = 2                        ¦ SYNTAX
            (id = 1                              ¦ SYNTAX
            id = ?                               ¦ UNSUPPORTED
            id = :x                              ¦ UNSUPPORTED
            id = @x                              ¦ UNSUPPORTED
            id::text = '1'                       ¦ UNSUPPORTED
            name ILIKE 'x'                       ¦ UNSUPPORTED
            name ~ 'x'                           ¦ UNSUPPORTED
            name SIMILAR TO 'x'                  ¦ UNSUPPORTED
            note = E'a'                          ¦ UNSUPPORTED
            id = 0xFF                            ¦ UNSUPPORTED
            id = 1 XOR id = 2                    ¦ UNSUPPORTED
            id & 1 = 1                           ¦ UNSUPPORTED
            closed_at > now() - INTERVAL '1 day' ¦ UNSUPPORTED
            CAST(id AS secret.type) = 1          ¦ SYNTAX
            sum(id) OVER () > 1                  ¦ UNSUPPORTED
            """)
    void 使えないもの(String text, String expected) {
        assertThat(reasonOf(() -> PARSER.where(text))).startsWith(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"' OR 1=1 --", "\\", "\\' OR 1=1 -- ", "a\\'b", "''"})
    void 文字の値は_どう書いても文字のまま(String value) {
        String written = "note = '" + value.replace("'", "''") + "'";

        assertThat(PARSER.where(written)).isEqualTo("(\"note\" = '" + value.replace("'", "''") + "')");
        assertThat(parser(DbType.MYSQL).where(written))
                .isEqualTo("(`note` = '" + value.replace("\\", "\\\\").replace("'", "''") + "')");
    }

    @Property
    void どんな文字の値も_引用符の外に出ない(@ForAll String raw) {
        String value = raw.replace("\0", "").replace("\u0001", "");
        if (value.length() > 1900) {
            return;
        }
        String quoted = "'" + value.replace("'", "''") + "'";

        assertThat(PARSER.where("note = " + quoted)).isEqualTo("(\"note\" = " + quoted + ")");
    }

    @Test
    void 並びも同じ決まりで確かめる() {
        assertThat(PARSER.orderBy("rank DESC, lower(name), id NULLS LAST"))
                .isEqualTo("\"rank\" DESC, LOWER(\"name\") ASC, \"id\" ASC NULLS LAST");
        assertThat(reasonOf(() -> PARSER.orderBy("salary"))).isEqualTo("UNKNOWN_COLUMN salary");
        assertThat(reasonOf(() -> PARSER.orderBy("(SELECT 1)"))).startsWith("SUBQUERY");
        assertThat(reasonOf(() -> PARSER.orderBy("id LIMIT 1"))).startsWith("UNSUPPORTED");
        assertThat(reasonOf(() -> PARSER.orderBy("id FOR UPDATE"))).startsWith("UNSUPPORTED");
        assertThat(reasonOf(() -> PARSER.orderBy("id UNION SELECT 1"))).startsWith("SYNTAX");
        assertThat(reasonOf(() -> PARSER.orderBy("id; DELETE FROM t"))).startsWith("MULTIPLE_STATEMENTS");
    }

    @Test
    void 長すぎるものと_深すぎるものは断る() {
        assertThat(reasonOf(() -> PARSER.where("note = '" + "x".repeat(4000) + "'")))
                .startsWith("TOO_LONG");
        assertThat(reasonOf(() -> PARSER.where("(".repeat(100) + "id = 1" + ")".repeat(100))))
                .startsWith("UNSUPPORTED");
    }
}
