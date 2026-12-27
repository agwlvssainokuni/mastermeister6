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
package cherry.mastermeister.customization;

import static org.assertj.core.api.Assertions.assertThat;

import cherry.mastermeister.connection.ValueType;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueParser;
import cherry.mastermeister.customization.TableCustomization.ColumnCustomization;
import cherry.mastermeister.customization.TableCustomization.Validation;
import java.util.List;
import org.junit.jupiter.api.Test;

/** カスタマイズ定義での検証（REC-050）。 */
class ValuesTest {

    @Test
    void 時点の範囲は_時差の書き方が違っても_同じ時点なら含む() {
        ColumnMeta column = new ColumnMeta(
                "at", "timestamptz", ValueType.DATETIME_TZ, null, null, null, true, null, false, false, null, null);
        ColumnCustomization custom = new ColumnCustomization(
                "at",
                null,
                null,
                null,
                List.of(),
                null,
                List.of(new Validation(
                        Validation.Type.RANGE, null, "2026-12-27T09:00:00+09:00", "2026-12-28T00:00:00Z", null)),
                false,
                false);

        assertThat(check(column, custom, "2026-12-27T00:00:00Z")).isEmpty();
        assertThat(check(column, custom, "2026-12-28T09:00:00+09:00")).isEmpty();
        assertThat(check(column, custom, "2026-12-26T23:59:59Z")).contains("OUT_OF_RANGE");
    }

    private static java.util.Optional<String> check(ColumnMeta column, ColumnCustomization custom, String text) {
        return Values.check(column, custom, ValueParser.parse(column, text).value());
    }
}
