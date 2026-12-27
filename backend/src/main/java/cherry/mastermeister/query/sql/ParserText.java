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

/**
 * 解析器に渡す文字列。コメントを除き、文字・引用符つきの名前・英字でない名前を、番号の印に置き換えてある。
 *
 * <p>解析器には、文字の終わりなどの、字句の判断をさせない。
 */
final class ParserText {

    /** 印の始まり。{@link Lexer} が断る文字なので、利用者が書いたものと混ざらない */
    private static final char MARK = '\u0001';

    private static final String PARAMETER = ":p";

    private final List<Token> tokens;
    private final int[] starts;
    private final String text;

    ParserText(List<Token> tokens) {
        this.tokens = tokens;
        this.starts = new int[tokens.size()];
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (i > 0 && (token.start() > tokens.get(i - 1).end() || looksLikeComment(tokens.get(i - 1), token))) {
                result.append(' ');
            }
            starts[i] = result.length();
            result.append(
                    switch (token.kind()) {
                        case STRING -> "'" + MARK + i + "'";
                        case QUOTED_NAME -> "\"" + MARK + i + "\"";
                        case WORD -> ascii(token.value()) ? token.value() : "\"" + MARK + i + "\"";
                        case PARAMETER -> PARAMETER + i;
                        case NUMBER, SYMBOL -> token.value();
                    });
        }
        text = result.toString();
    }

    /** コメントでないと決めた記号の並び（MySQL の 1--1 など）を、解析器にコメントと読ませない。 */
    private static boolean looksLikeComment(Token before, Token token) {
        return (before.is("-") && token.is("-")) || (before.is("/") && (token.is("*") || token.is("/")));
    }

    private static boolean ascii(String word) {
        return word.chars().allMatch(c -> c < 0x80);
    }

    String text() {
        return text;
    }

    /** 解析器の文字列の中の位置（0 から）にある、字句の番号。無ければ -1 */
    int indexAt(int offset) {
        int found = java.util.Arrays.binarySearch(starts, offset);
        return found >= 0 ? found : -1;
    }

    /** その位置か、その手前にある字句の番号 */
    int indexNear(int offset) {
        int found = java.util.Arrays.binarySearch(starts, offset);
        return found >= 0 ? found : Math.max(0, -found - 2);
    }

    /** 解析器が返した名前や文字が、印なら、元の字句。そうでなければ null */
    Token marked(String value) {
        String bare = value.length() > 2 && "\"'".indexOf(value.charAt(0)) >= 0
                ? value.substring(1, value.length() - 1)
                : value;
        return !bare.isEmpty() && bare.charAt(0) == MARK ? tokens.get(Integer.parseInt(bare.substring(1))) : null;
    }

    /** 解析器が返したパラメータの、元の字句 */
    Token parameter(String name) {
        return tokens.get(Integer.parseInt(name.substring(PARAMETER.length() - 1)));
    }
}
