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

import cherry.mastermeister.connection.ValueType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 実行してよいと確かめた SQL。
 *
 * <p>テーブルは、確かめたものだけが使われるよう、スキーマの付いた名前に置き換えて実行する。コメントは空白にする。行の数は変えないため、対象DB
 * が示す行の番号は、元の SQL と合う。
 */
public final class CheckedQuery {

    /**
     * SQL の中のパラメータ。
     *
     * @param type 比べている列から決めた型。分からなければ文字
     * @param multiple {@code IN (:名前)} のように、並びを入れるところか
     */
    public record Parameter(String name, ValueType type, boolean multiple) {}

    /** 字句の置き換え。from から to の手前までの字句を、text にする */
    record Replacement(int from, int to, String text) {}

    private final String sql;
    private final List<Token> tokens;
    private final Map<Integer, Replacement> replacements;
    private final List<Parameter> parameters;

    CheckedQuery(String sql, List<Token> tokens, Map<Integer, Replacement> replacements, List<Parameter> parameters) {
        this.sql = sql;
        this.tokens = tokens;
        this.replacements = replacements;
        this.parameters = List.copyOf(parameters);
    }

    public List<Parameter> parameters() {
        return parameters;
    }

    /**
     * 値を入れて、実行する形にする。
     *
     * @param values パラメータの名前ごとの値。空の並びは渡さないこと
     */
    public BoundQuery bind(Map<String, List<Object>> values) {
        StringBuilder result = new StringBuilder();
        List<Object> bound = new ArrayList<>();
        Map<Integer, Integer> offsets = new LinkedHashMap<>();
        List<Integer> placeholders = new ArrayList<>();
        int written = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            Replacement replacement = replacements.get(i);
            blank(result, written, token.start());
            offsets.put(result.length(), token.start());
            if (replacement != null) {
                result.append(replacement.text());
                i = replacement.to() - 1;
            } else if (token.kind() == Token.Kind.PARAMETER) {
                String separator = "";
                for (Object value : values.get(token.value())) {
                    result.append(separator);
                    if (value == null) {
                        result.append("NULL");
                    } else {
                        placeholders.add(result.length());
                        result.append('?');
                        bound.add(value);
                    }
                    separator = ", ";
                }
            } else {
                result.append(sql, token.start(), token.end());
            }
            written = tokens.get(i).end();
        }
        return new BoundQuery(result.toString(), bound, offsets, placeholders);
    }

    /** 字句の間。改行だけを残し、コメントを空白にする。 */
    private void blank(StringBuilder result, int from, int to) {
        for (int i = from; i < to; i++) {
            result.append(sql.charAt(i) == '\n' ? '\n' : ' ');
        }
    }
}
