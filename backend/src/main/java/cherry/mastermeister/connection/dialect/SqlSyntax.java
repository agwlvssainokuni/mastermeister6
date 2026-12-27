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
package cherry.mastermeister.connection.dialect;

/**
 * SQL の字句の決まり（QRY-003）。利用者が書いた SQL を、対象DB と同じ切り方で読むために使う。
 *
 * @param backslashEscapes 文字の中の {@code \\} が、次の文字を打ち消すか
 * @param doubleQuotedStrings {@code "…"} が、名前ではなく文字か
 * @param backtickNames {@code `…`} が名前か
 * @param nestedComments {@code /* … *}{@code /} を入れ子にできるか
 * @param hashComments {@code #} から行の終わりまでがコメントか
 * @param slashComments {@code //} から行の終わりまでがコメントか
 * @param spacedDashComments {@code --} の後ろに空白があるときだけコメントか
 * @param escapeStrings {@code E'…'} の形の文字があるか
 */
public record SqlSyntax(
        boolean backslashEscapes,
        boolean doubleQuotedStrings,
        boolean backtickNames,
        boolean nestedComments,
        boolean hashComments,
        boolean slashComments,
        boolean spacedDashComments,
        boolean escapeStrings) {}
