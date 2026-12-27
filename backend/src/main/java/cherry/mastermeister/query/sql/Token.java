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

/**
 * SQL の字句1つ。
 *
 * @param start 元の SQL の中の始まり
 * @param end 元の SQL の中の終わり（この位置は含まない）
 * @param value 名前や文字の中身。引用符と、打ち消しの記号は取り除いてある
 */
record Token(Kind kind, int start, int end, String value) {

    enum Kind {
        /** 引用符で囲まない語。名前かキーワード */
        WORD,
        QUOTED_NAME,
        STRING,
        NUMBER,
        /** {@code :名前} */
        PARAMETER,
        SYMBOL
    }

    boolean is(String symbol) {
        return kind == Kind.SYMBOL && value.equals(symbol);
    }

    boolean word(String word) {
        return kind == Kind.WORD && value.equalsIgnoreCase(word);
    }

    boolean name() {
        return kind == Kind.WORD || kind == Kind.QUOTED_NAME;
    }
}
