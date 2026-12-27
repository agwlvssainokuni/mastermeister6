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

import cherry.mastermeister.common.security.OpaqueTokens;
import cherry.mastermeister.connection.dialect.Dialect;
import cherry.mastermeister.connection.schema.ColumnMeta;
import cherry.mastermeister.connection.value.ValueReader;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 画面に渡す1行（REC-003）。
 *
 * @param key 主キーの値。主キーで行を指せないテーブルでは null
 * @param rowVersion 読める列のすべての値から作ったハッシュ。同時編集の検知に使う。key が無ければ null
 * @param truncated 長いため、先頭だけを入れた列
 */
public record RecordRow(
        Map<String, String> key, String rowVersion, Map<String, String> values, List<String> truncated) {

    /** 一覧で返す文字の長さの上限。全文は1行の詳細で読む */
    private static final int MAX_TEXT = 1000;

    /** 読める列のすべてを並べた、{@code SELECT} の中身 */
    static String select(Dialect dialect, RecordTable table) {
        return String.join(
                ", ",
                table.readable().stream()
                        .map(column -> ValueReader.expression(dialect, column.name(), column.valueType()))
                        .toList());
    }

    static RecordRow read(Dialect dialect, ResultSet rs, RecordTable table) throws SQLException {
        List<ColumnMeta> readable = table.readable();
        Map<String, String> all = new LinkedHashMap<>();
        for (int i = 0; i < readable.size(); i++) {
            ColumnMeta column = readable.get(i);
            all.put(column.name(), ValueReader.read(dialect, rs, i + 1, column.valueType()));
        }
        Map<String, String> key = null;
        String version = null;
        if (table.hasKey()) {
            key = new LinkedHashMap<>();
            for (ColumnMeta column : table.primaryKey()) {
                key.put(column.name(), all.get(column.name()));
            }
            version = version(all);
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (RecordTable.RecordColumn column : table.columns()) {
            values.put(column.name(), all.get(column.name()));
        }
        return new RecordRow(key, version, values, List.of());
    }

    /** 一覧で返すために、長い値を切ったもの */
    RecordRow shortened() {
        List<String> cut = new ArrayList<>();
        Map<String, String> result = new LinkedHashMap<>(values);
        values.forEach((name, value) -> {
            if (value != null && value.length() > MAX_TEXT && value.codePointCount(0, value.length()) > MAX_TEXT) {
                cut.add(name);
                result.put(name, value.substring(0, value.offsetByCodePoints(0, MAX_TEXT)));
            }
        });
        return cut.isEmpty() ? this : new RecordRow(key, rowVersion, result, cut);
    }

    /** 値の区切りで取り違えないよう、長さを付けてつなぐ。 */
    private static String version(Map<String, String> values) {
        StringBuilder text = new StringBuilder();
        values.forEach((name, value) -> {
            text.append(name.length()).append(':').append(name);
            text.append(value == null ? "-" : value.length() + ":" + value);
        });
        return OpaqueTokens.hash(text.toString());
    }
}
