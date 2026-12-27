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
package cherry.mastermeister.record.customization;

import java.util.List;
import java.util.Optional;

/** 1つのテーブルの、表示と入力の調整（REC-050）。決めていない項目は null か空。 */
public record TableCustomization(
        String schema, String table, Label label, List<SortKey> defaultSort, List<ColumnCustomization> columns) {

    public record SortKey(String column, boolean descending) {}

    /** @param order 表示の順。小さいほど先で、決めていない列は後ろに DB の順で並ぶ */
    public record ColumnCustomization(
            String column,
            Label label,
            Integer order,
            Widget widget,
            List<Option> options,
            Reference reference,
            List<Validation> validations,
            boolean readOnly,
            boolean hidden) {}

    public record Option(String value, Label label) {}

    /** 参照先。外部キーが無くても、ここで決めれば選べる（REC-030） */
    public record Reference(String schema, String table, String column, List<String> labels) {}

    /**
     * 検証の決まり。
     *
     * @param min RANGE では値、LENGTH では文字数
     * @param message 合わないときに見せる文言。決めていなければ、理由ごとの文言を使う
     */
    public record Validation(Type type, String pattern, String min, String max, Label message) {

        public enum Type {
            REQUIRED,
            LENGTH,
            RANGE,
            PATTERN
        }
    }

    public Optional<ColumnCustomization> column(String name) {
        return columns.stream().filter(column -> column.column().equals(name)).findFirst();
    }
}
