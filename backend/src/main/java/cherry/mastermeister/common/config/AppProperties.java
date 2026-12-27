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
package cherry.mastermeister.common.config;

import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * アプリの設定（PLT-010・PLT-011）。環境変数の名前との対応は application.yaml に書く。
 *
 * <p>値が正しくないときは起動を止める。例外の文言には環境変数の名前と直し方だけを入れ、値は入れない。
 */
@ConfigurationProperties("mm")
public record AppProperties(
        String baseUrl,
        Auth auth,
        Account account,
        Mail mail,
        Credential credential,
        Target target,
        Records records,
        Csv csv,
        Query query,
        Audit audit) {

    public AppProperties {
        require(baseUrl != null && baseUrl.matches("https?://[^\\s?#@]+"), "MM_BASE_URL は http か https の URL にしてください");
        baseUrl = baseUrl.replaceAll("/+$", "");
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }

    private static boolean positive(Duration value) {
        return value != null && value.isPositive();
    }

    private static boolean minutes(Duration value) {
        return value != null && value.toMinutes() >= 1;
    }

    private static byte[] base64(String value, String name) {
        try {
            return Base64.getDecoder().decode(value.strip());
        } catch (IllegalArgumentException e) {
            // 元の例外の文言には値の一部が入ることがあるため、つながない
            throw new IllegalArgumentException(name + " は Base64 にしてください");
        }
    }

    public record Auth(
            String jwtSecret,
            Duration accessTokenTtl,
            Duration refreshTokenTtl,
            int passwordMinLength,
            int lockThreshold,
            Duration lockDuration,
            int requestsPerMinute,
            String initialAdminEmail,
            String initialAdminPassword) {

        public Auth {
            require(
                    jwtSecret != null && !jwtSecret.isBlank(),
                    "MM_JWT_SECRET を設定してください（32 バイト以上を Base64 にした値。例: openssl rand -base64 48）");
            require(base64(jwtSecret, "MM_JWT_SECRET").length >= 32, "MM_JWT_SECRET は 32 バイト以上にしてください");
            require(positive(accessTokenTtl), "MM_ACCESS_TOKEN_TTL は 0 より長くしてください");
            require(positive(refreshTokenTtl), "MM_REFRESH_TOKEN_TTL は 0 より長くしてください");
            require(passwordMinLength >= 8 && passwordMinLength <= 72, "MM_PASSWORD_MIN_LENGTH は 8〜72 にしてください");
            require(lockThreshold >= 1, "MM_LOGIN_LOCK_THRESHOLD は 1 以上にしてください");
            require(positive(lockDuration), "MM_LOGIN_LOCK_DURATION は 0 より長くしてください");
            require(requestsPerMinute >= 1, "MM_AUTH_REQUESTS_PER_MINUTE は 1 以上にしてください");
        }

        public byte[] jwtKey() {
            return base64(jwtSecret, "MM_JWT_SECRET");
        }

        @Override
        public String toString() {
            return "Auth[***]";
        }
    }

    public record Account(Duration invitationValidity, Duration passwordResetValidity) {

        public Account {
            require(minutes(invitationValidity), "MM_INVITATION_VALIDITY は 1 分以上にしてください");
            require(minutes(passwordResetValidity), "MM_PASSWORD_RESET_VALIDITY は 1 分以上にしてください");
        }
    }

    /** メールの送信。host が空なら送れない（招待と再設定の依頼は 503 になる）。 */
    public record Mail(String host, int port, String username, String password, boolean starttls, String from) {

        public Mail {
            if (host != null && !host.isBlank()) {
                require(port >= 1 && port <= 65535, "MM_SMTP_PORT は 1〜65535 にしてください");
                require(
                        from != null && from.matches("[^\\s@<>]+@[^\\s@<>]+"),
                        "MM_SMTP_HOST を設定したときは、MM_MAIL_FROM に差出人のメールアドレスを設定してください");
            }
        }

        public boolean configured() {
            return host != null && !host.isBlank();
        }

        @Override
        public String toString() {
            return "Mail[***]";
        }
    }

    /** 接続のパスワードの暗号鍵（CON-003）。{@code 番号:Base64} をコンマでつないで渡す。 */
    public record Credential(String keys, Integer activeKey) {

        public Credential {
            SortedMap<Integer, byte[]> parsed = parse(keys);
            if (activeKey == null) {
                activeKey = parsed.lastKey();
            }
            require(parsed.containsKey(activeKey), "MM_CREDENTIAL_ACTIVE_KEY の番号の鍵が MM_CREDENTIAL_KEYS にありません");
        }

        public SortedMap<Integer, byte[]> keyMap() {
            return Collections.unmodifiableSortedMap(parse(keys));
        }

        private static SortedMap<Integer, byte[]> parse(String keys) {
            require(keys != null && !keys.isBlank(), "MM_CREDENTIAL_KEYS を設定してください（例: 1:<openssl rand -base64 32 の値>）");
            SortedMap<Integer, byte[]> result = new TreeMap<>();
            for (String item : keys.split(",")) {
                String[] parts = item.strip().split(":", 2);
                require(
                        parts.length == 2 && parts[0].matches("[0-9]{1,6}"),
                        "MM_CREDENTIAL_KEYS は「番号:Base64」の形にしてください");
                byte[] key = base64(parts[1], "MM_CREDENTIAL_KEYS の鍵");
                require(key.length == 32, "MM_CREDENTIAL_KEYS の鍵はちょうど 32 バイトにしてください");
                require(result.put(Integer.valueOf(parts[0]), key) == null, "MM_CREDENTIAL_KEYS に同じ番号が2つあります");
            }
            return result;
        }

        @Override
        public String toString() {
            return "Credential[***]";
        }
    }

    public record Target(Duration statementTimeout, int poolSize) {

        public Target {
            require(
                    statementTimeout != null && statementTimeout.toSeconds() >= 1,
                    "MM_TARGET_STATEMENT_TIMEOUT は 1 秒以上にしてください");
            require(poolSize >= 1, "MM_TARGET_POOL_SIZE は 1 以上にしてください");
        }
    }

    /** @param maxChanges 1回で反映できる変更の数 */
    public record Records(int maxChanges) {

        public Records {
            require(maxChanges >= 1 && maxChanges <= 10_000, "MM_RECORDS_MAX_CHANGES は 1〜10000 にしてください");
        }
    }

    /**
     * CSV の出力と取込（REC-040・REC-041）。
     *
     * @param maxExportRows 出力できる行の数。取り込む CSV の行の数の上限も兼ねる
     */
    public record Csv(int maxExportRows, DataSize maxImportSize) {

        public Csv {
            require(maxExportRows >= 1 && maxExportRows <= 10_000_000, "MM_CSV_MAX_EXPORT_ROWS は 1〜10000000 にしてください");
            require(
                    maxImportSize != null
                            && maxImportSize.toKilobytes() >= 1
                            && maxImportSize.compareTo(DataSize.ofMegabytes(100)) <= 0,
                    "MM_CSV_MAX_IMPORT_SIZE は 1KB〜100MB にしてください");
        }
    }

    /**
     * クエリ（QRY-002・QRY-005）。
     *
     * @param extraFunctions 使ってよい関数に足す名前。小文字にそろえる
     */
    public record Query(int maxRows, Set<String> extraFunctions) {

        public Query {
            require(maxRows >= 50 && maxRows <= 1_000_000, "MM_QUERY_MAX_ROWS は 50〜1000000 にしてください");
            extraFunctions = extraFunctions == null
                    ? Set.of()
                    : extraFunctions.stream()
                            .map(name -> name.strip().toLowerCase(Locale.ROOT))
                            .filter(name -> !name.isEmpty())
                            .collect(Collectors.toUnmodifiableSet());
        }
    }

    public record Audit(int bulkAccessThreshold) {

        public Audit {
            require(bulkAccessThreshold >= 1, "MM_BULK_ACCESS_THRESHOLD は 1 以上にしてください");
        }
    }
}
