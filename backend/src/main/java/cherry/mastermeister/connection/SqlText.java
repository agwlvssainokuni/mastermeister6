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

import cherry.mastermeister.connection.dialect.SqlSyntax;

/** SQL から、直接書いてある値を除く。利用者が書いた条件やクエリには、行の値が入っていることがある（PLT-030）。 */
final class SqlText {

    private static final int MAX = 2_000;

    private SqlText() {}

    /** 文字と数を {@code ?} に置き換える。文字の終わりは、対象DB と同じ決まりで見つける。 */
    static String withoutValues(String sql, SqlSyntax syntax) {
        StringBuilder result = new StringBuilder();
        int i = 0;
        while (i < sql.length() && result.length() < MAX) {
            char c = sql.charAt(i);
            char before = i == 0 ? ' ' : sql.charAt(i - 1);
            if (c == '\'' || (c == '"' && syntax.doubleQuotedStrings())) {
                boolean escaped = syntax.escapeStrings() && (before == 'E' || before == 'e');
                i = endOf(sql, i, syntax.backslashEscapes() || escaped);
                result.append('?');
            } else if (c == '"' || c == '`') {
                // 名前は残す
                int end = endOf(sql, i, false);
                result.append(sql, i, end);
                i = end;
            } else if (Character.isDigit(c) && !Character.isJavaIdentifierPart(before)) {
                while (i < sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
                    i++;
                }
                result.append('?');
            } else {
                result.append(c);
                i++;
            }
        }
        return i < sql.length() ? result.append('…').toString() : result.toString();
    }

    private static int endOf(String sql, int start, boolean backslash) {
        char quote = sql.charAt(start);
        int i = start + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\\' && backslash) {
                i += 2;
            } else if (c != quote) {
                i++;
            } else if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                i += 2;
            } else {
                return i + 1;
            }
        }
        return sql.length();
    }
}
