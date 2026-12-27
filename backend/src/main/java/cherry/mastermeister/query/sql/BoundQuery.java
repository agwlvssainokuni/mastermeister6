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

import java.util.List;
import java.util.Map;

/**
 * 実行する SQL と、バインドする値。
 *
 * @param offsets 実行する SQL の中の位置から、元の SQL の中の位置を引くためのもの。小さい順に並ぶ
 * @param placeholders 実行する SQL の中の、{@code ?} の位置
 */
public record BoundQuery(String sql, List<Object> values, Map<Integer, Integer> offsets, List<Integer> placeholders) {

    /**
     * 対象DB が示した位置を、元の SQL の中の位置に直す。
     *
     * @param position 0 から数えた位置。PostgreSQL は、{@code ?} を {@code $1} に直した SQL で数える
     */
    public int originalPosition(int position) {
        int shifted = position;
        for (int i = 0; i < placeholders.size() && placeholders.get(i) < shifted; i++) {
            shifted -= String.valueOf(i + 1).length();
        }
        int result = 0;
        for (var entry : offsets.entrySet()) {
            if (entry.getKey() > shifted) {
                break;
            }
            result = entry.getValue();
        }
        return result;
    }
}
