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
import cherry.mastermeister.connection.dialect.SqlSyntax;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 利用者が書いた SQL を、対象DB と同じ決まりで字句に切る。
 *
 * <p>解析器に任せると、文字の終わりやコメントの範囲が対象DB と食い違い、確かめていないところが実行されることがある。決まりにはっきり当たらない文字は、すべて断る。
 */
final class Lexer {

    private static final String SYMBOLS = "(),.+-*/%<>=!|&^~[]:;";
    /** 前に付けて書ける文字の種類。中身の読み方は変わらない */
    private static final Set<String> PREFIXES = Set.of("N", "X", "B");

    private final String sql;
    private final SqlSyntax syntax;
    private final List<Token> tokens = new ArrayList<>();
    private int position;

    private Lexer(String sql, SqlSyntax syntax) {
        this.sql = sql;
        this.syntax = syntax;
    }

    static List<Token> tokenize(String sql, SqlSyntax syntax) {
        Lexer lexer = new Lexer(sql, syntax);
        while (lexer.position < sql.length()) {
            lexer.next();
        }
        return lexer.tokens;
    }

    private ApiException reject(Rejection reason, String token, int at) {
        return reason.at(sql, token, at);
    }

    private char at(int index) {
        return index < sql.length() ? sql.charAt(index) : '\0';
    }

    private boolean starts(String text) {
        return sql.startsWith(text, position);
    }

    private void add(Token.Kind kind, int start, String value) {
        tokens.add(new Token(kind, start, position, value));
    }

    private void next() {
        char c = at(position);
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
            position++;
        } else if (dashComment() || (c == '#' && syntax.hashComments()) || (starts("//") && syntax.slashComments())) {
            while (position < sql.length() && at(position) != '\n' && at(position) != '\r') {
                position++;
            }
        } else if (starts("/*")) {
            blockComment();
        } else if (c == '\'') {
            string(position, syntax.backslashEscapes());
        } else if (c == '"') {
            if (syntax.doubleQuotedStrings()) {
                string(position, syntax.backslashEscapes());
            } else {
                quotedName();
            }
        } else if (c == '`' && syntax.backtickNames()) {
            quotedName();
        } else if (isDigit(c) || (c == '.' && isDigit(at(position + 1)) && !afterName())) {
            number();
        } else if (isNameStart(codePoint())) {
            word();
        } else if (c == ':' && isNameStart(sql.codePointAt(Math.min(position + 1, sql.length() - 1)))) {
            int start = position++;
            add(Token.Kind.PARAMETER, start, name());
        } else {
            symbol(c);
        }
    }

    private int codePoint() {
        return sql.codePointAt(position);
    }

    private boolean dashComment() {
        if (!starts("--")) {
            return false;
        }
        // MySQL では、空白が続かなければ「引く」が2つ
        return !syntax.spacedDashComments() || position + 2 >= sql.length() || at(position + 2) <= ' ';
    }

    private void blockComment() {
        int start = position;
        char mark = at(position + 2);
        if (mark == '!' || mark == '+' || starts("/*M!")) {
            // MySQL では、コメントの形をしていても実行される
            throw reject(Rejection.UNSUPPORTED, "/*" + mark, start);
        }
        int depth = 0;
        do {
            if (position >= sql.length()) {
                throw reject(Rejection.SYNTAX, "/*", start);
            }
            if (starts("/*") && (depth == 0 || syntax.nestedComments())) {
                depth++;
                position += 2;
            } else if (starts("*/")) {
                depth--;
                position += 2;
            } else {
                position++;
            }
        } while (depth > 0);
    }

    private void string(int start, boolean backslash) {
        char quote = at(position++);
        StringBuilder value = new StringBuilder();
        while (true) {
            if (position >= sql.length()) {
                throw reject(Rejection.SYNTAX, String.valueOf(quote), start);
            }
            char c = at(position++);
            if (c == quote) {
                if (at(position) != quote) {
                    add(Token.Kind.STRING, start, value.toString());
                    return;
                }
                position++;
                value.append(quote);
            } else if (c == '\\' && backslash) {
                if (position >= sql.length()) {
                    throw reject(Rejection.SYNTAX, String.valueOf(quote), start);
                }
                value.append(unescape(at(position++)));
            } else {
                value.append(c);
            }
        }
    }

    private static String unescape(char c) {
        return switch (c) {
            case 'n' -> "\n";
            case 't' -> "\t";
            case 'r' -> "\r";
            case 'b' -> "\b";
            case '0' -> "\0";
            case 'Z' -> "\u001A";
            // LIKE のための記号。\\ ごと残る
            case '%', '_' -> "\\" + c;
            default -> String.valueOf(c);
        };
    }

    private void quotedName() {
        int start = position;
        char quote = at(position++);
        StringBuilder value = new StringBuilder();
        while (true) {
            if (position >= sql.length()) {
                throw reject(Rejection.SYNTAX, String.valueOf(quote), start);
            }
            char c = at(position++);
            if (c != quote) {
                value.append(c);
            } else if (at(position) == quote) {
                position++;
                value.append(quote);
            } else {
                break;
            }
        }
        if (value.isEmpty() || value.indexOf("\0") >= 0) {
            throw reject(Rejection.SYNTAX, String.valueOf(quote), start);
        }
        add(Token.Kind.QUOTED_NAME, start, value.toString());
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isNameStart(int c) {
        return c == '_' || (Character.isUnicodeIdentifierStart(c) && !Character.isIdentifierIgnorable(c));
    }

    private static boolean isNamePart(int c) {
        return c == '$' || (Character.isUnicodeIdentifierPart(c) && !Character.isIdentifierIgnorable(c));
    }

    private boolean afterName() {
        return !tokens.isEmpty()
                && tokens.getLast().end() == position
                && (tokens.getLast().name() || tokens.getLast().is(")"));
    }

    private String name() {
        int start = position;
        while (position < sql.length() && isNamePart(codePoint())) {
            position += Character.charCount(codePoint());
        }
        return sql.substring(start, position);
    }

    private void word() {
        int start = position;
        String word = name();
        if (word.equalsIgnoreCase("U") && at(position) == '&' && "'\"".indexOf(at(position + 1)) >= 0) {
            // U&'…' と U&"…"。文字の番号で書いた名前は、書いたままでは分からない
            throw reject(Rejection.UNSUPPORTED, word + "&", start);
        }
        if (at(position) != '\'') {
            add(Token.Kind.WORD, start, word);
            return;
        }
        String prefix = word.toUpperCase(Locale.ROOT);
        if (syntax.escapeStrings() && prefix.equals("E")) {
            string(start, true);
        } else if (PREFIXES.contains(prefix)) {
            string(start, syntax.backslashEscapes());
        } else if (word.startsWith("_")) {
            // 文字コードなどの指定。中身の読み方が変わる
            throw reject(Rejection.UNSUPPORTED, word + "'", start);
        } else {
            // IN'a' のように、空白を省いて書いたもの
            add(Token.Kind.WORD, start, word);
        }
    }

    private void number() {
        int start = position;
        if (starts("0x") || starts("0X")) {
            position += 2;
            while (Character.digit(at(position), 16) >= 0) {
                position++;
            }
        } else {
            digits();
            if (at(position) == '.' && at(position + 1) != '.') {
                position++;
                digits();
            }
            int sign = at(position + 1) == '+' || at(position + 1) == '-' ? 1 : 0;
            if ((at(position) == 'e' || at(position) == 'E') && isDigit(at(position + 1 + sign))) {
                position += 1 + sign;
                digits();
            }
        }
        if (position < sql.length() && isNamePart(codePoint())) {
            // 数のすぐ後ろの文字を、どこで切るかは DB によって違う
            throw reject(Rejection.SYNTAX, sql.substring(start, position + 1), start);
        }
        add(Token.Kind.NUMBER, start, sql.substring(start, position));
    }

    private void digits() {
        while (isDigit(at(position))) {
            position++;
        }
    }

    private void symbol(char c) {
        int start = position;
        // PostgreSQL の JSON と配列の演算子
        boolean contains = syntax.escapeStrings() && (starts("@>") || starts("<@"));
        if (starts("::") || contains) {
            position += 2;
            add(Token.Kind.SYMBOL, start, sql.substring(start, position));
        } else if (SYMBOLS.indexOf(c) >= 0) {
            position++;
            add(Token.Kind.SYMBOL, start, String.valueOf(c));
        } else {
            String shown = Character.toString(codePoint());
            throw reject(Rejection.UNSUPPORTED, c < ' ' ? "" : shown, start);
        }
    }
}
