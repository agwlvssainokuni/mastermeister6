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

import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** SQL を実行しない理由（QRY-004）。 */
public enum Rejection {
    SYNTAX,
    TOO_LONG,
    NOT_READ_ONLY,
    MULTIPLE_STATEMENTS,
    TABLE_NOT_AVAILABLE,
    TABLE_PARTIALLY_READABLE,
    FUNCTION_NOT_ALLOWED,
    /** 列が無い。PostgreSQL では、列の無い名前が関数の呼び出しになるため、実行する前に断る */
    COLUMN_NOT_AVAILABLE,
    UNSUPPORTED,
    /** 実行はできるが、ビルダーでは表せない（QRY-022） */
    NOT_BUILDABLE;

    private static final int MAX_TOKEN = 100;

    /**
     * @param token どこのことかを示す文字
     * @param position 元の SQL の中の位置（0 から）。分からなければ負の数
     */
    ApiException at(String sql, String token, int position) {
        Map<String, Object> details = new HashMap<>();
        details.put("reason", name());
        details.put("token", token.length() > MAX_TOKEN ? token.substring(0, MAX_TOKEN) + "…" : token);
        if (position >= 0) {
            details.putAll(lineAndColumn(sql, position));
        }
        return new ApiException(ErrorCode.SQL_REJECTED, List.of(), details, null);
    }

    /** 1 から数えた行と桁 */
    public static Map<String, Integer> lineAndColumn(String sql, int position) {
        int line = 1;
        int start = 0;
        for (int i = 0; i < Math.min(position, sql.length()); i++) {
            if (sql.charAt(i) == '\n') {
                line++;
                start = i + 1;
            }
        }
        return Map.of("line", line, "column", Math.min(position, sql.length()) - start + 1);
    }
}
