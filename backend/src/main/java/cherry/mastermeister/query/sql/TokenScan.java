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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;

/** 解析器の木に頼らず、字句の並びだけから分かること。木に現れないものを見落とさないための、2つ目の確かめに使う。 */
final class TokenScan {

    /** 中の {@code FROM} が、テーブルの前の語ではない関数（例 {@code EXTRACT(YEAR FROM x)}） */
    private static final Set<String> FROM_FUNCTIONS =
            Set.of("EXTRACT", "TRIM", "SUBSTRING", "SUBSTR", "MID", "OVERLAY");

    /** テーブルの並びが終わる語。どの DB でも、別名には使えないものだけを入れる */
    private static final Set<String> AFTER_TABLES = Set.of(
            "SELECT", "WHERE", "GROUP", "HAVING", "ORDER", "LIMIT", "UNION", "INTERSECT", "EXCEPT", "WINDOW", "FOR");

    private TokenScan() {}

    private static Token at(List<Token> tokens, int index) {
        return index >= 0 && index < tokens.size() ? tokens.get(index) : null;
    }

    private static boolean word(List<Token> tokens, int index, String word) {
        Token token = at(tokens, index);
        return token != null && token.word(word);
    }

    private static boolean symbol(List<Token> tokens, int index, String symbol) {
        Token token = at(tokens, index);
        return token != null && token.is(symbol);
    }

    /** {@code a.b.c} の終わりの次の番号。index が名前でなければ、index のまま */
    static int chainEnd(List<Token> tokens, int index) {
        if (!tokens.get(index).name()) {
            return index;
        }
        int end = index + 1;
        while (symbol(tokens, end, ".")
                && end + 1 < tokens.size()
                && tokens.get(end + 1).name()) {
            end += 2;
        }
        return end;
    }

    /** 開くかっこに対応する、閉じるかっこの番号。無ければ、字句の数 */
    private static int closing(List<Token> tokens, int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (tokens.get(i).is("(")) {
                depth++;
            } else if (tokens.get(i).is(")") && --depth == 0) {
                return i;
            }
        }
        return tokens.size();
    }

    /** {@code WITH 名前 [(列, …)] AS [[NOT] MATERIALIZED] (…), 名前 …} の、名前の番号 */
    static Set<Integer> withNames(List<Token> tokens) {
        Set<Integer> result = new HashSet<>();
        for (int i = 0; i < tokens.size(); i++) {
            if (!tokens.get(i).word("WITH")) {
                continue;
            }
            int name = word(tokens, i + 1, "RECURSIVE") ? i + 2 : i + 1;
            while (at(tokens, name) != null && tokens.get(name).name()) {
                int next = symbol(tokens, name + 1, "(") ? closing(tokens, name + 1) + 1 : name + 1;
                if (!word(tokens, next, "AS")) {
                    break;
                }
                next++;
                next += word(tokens, next, "NOT") ? 1 : 0;
                next += word(tokens, next, "MATERIALIZED") ? 1 : 0;
                if (!symbol(tokens, next, "(")) {
                    break;
                }
                result.add(name);
                int end = closing(tokens, next);
                if (!symbol(tokens, end + 1, ",")) {
                    break;
                }
                name = end + 2;
            }
        }
        return result;
    }

    /** かっこ1組の中の状態 */
    private static final class Frame {
        /** {@code FROM} がテーブルの前の語でない関数の中か */
        private final boolean function;
        /** テーブルの並びの中か */
        private boolean tables;
        /** 次に、テーブルか、それに代わるものが来るか */
        private boolean expecting;

        private Frame(boolean function, boolean expecting) {
            this.function = function;
            this.tables = expecting;
            this.expecting = expecting;
        }
    }

    /**
     * {@code FROM}・{@code JOIN}・{@code ,} の後ろにある名前のうち、確かめていないものを探す。
     *
     * @param checked 確かめたテーブルの、始まりの番号
     * @return 見つかったものの番号
     */
    static OptionalInt unknownTable(List<Token> tokens, Set<Integer> checked) {
        Deque<Frame> frames = new ArrayDeque<>();
        frames.push(new Frame(false, false));
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            Frame frame = frames.peek();
            if (token.is("(")) {
                // かっこの中がテーブルの並びか、副問い合わせか
                boolean nested = frame.expecting
                        && !word(tokens, i + 1, "SELECT")
                        && !word(tokens, i + 1, "WITH")
                        && !word(tokens, i + 1, "VALUES");
                frame.expecting = false;
                Token before = at(tokens, i - 1);
                boolean function = before != null
                        && before.kind() == Token.Kind.WORD
                        && FROM_FUNCTIONS.contains(before.value().toUpperCase(Locale.ROOT));
                frames.push(new Frame(function, nested));
            } else if (token.is(")")) {
                if (frames.size() > 1) {
                    frames.pop();
                }
            } else if (frame.expecting) {
                if (token.word("LATERAL") || token.word("ONLY")) {
                    continue;
                }
                if (token.word("ROWS") && word(tokens, i + 1, "FROM")) {
                    // ROWS FROM (関数, …)
                    i++;
                    frame.expecting = false;
                    continue;
                }
                int end = chainEnd(tokens, i);
                if (end == i || !(checked.contains(i) || symbol(tokens, end, "("))) {
                    return OptionalInt.of(i);
                }
                frame.expecting = false;
                i = end - 1;
            } else if (token.word("FROM")) {
                boolean distinct =
                        word(tokens, i - 1, "DISTINCT") && (word(tokens, i - 2, "IS") || word(tokens, i - 2, "NOT"));
                if (!frame.function && !distinct) {
                    frame.tables = true;
                    frame.expecting = true;
                }
            } else if (token.word("JOIN") || (token.word("STRAIGHT_JOIN") && frame.tables)) {
                frame.tables = true;
                frame.expecting = true;
            } else if (token.is(",") && frame.tables) {
                frame.expecting = true;
            } else if (token.kind() == Token.Kind.WORD
                    && AFTER_TABLES.contains(token.value().toUpperCase(Locale.ROOT))) {
                frame.tables = false;
            }
        }
        return OptionalInt.empty();
    }
}
