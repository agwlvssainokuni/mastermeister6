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

import cherry.mastermeister.connection.ValueType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 対象DB の種類ごとの違い（CON-023）。違いはここだけに書く。 */
public interface Dialect {

    Pattern DATABASE = Pattern.compile("[^/?&;#@=:\\\\'\"\\s\\p{Cntrl}]+");

    int defaultPort();

    /** データベースの名前に使える文字。URL で意味を持つ記号を入れさせない。 */
    default Pattern databasePattern() {
        return DATABASE;
    }

    /** ドライバーに渡す URL。資格情報は入れない。 */
    String jdbcUrl(String host, int port, String database);

    /** いつも付けるパラメータ。利用者が指定したものより優先する。 */
    Map<String, String> fixedParameters();

    /**
     * 利用者が指定できるパラメータの名前（小文字）。
     *
     * <p>ドライバーには、ファイルを読む・クラスを読み込む・SQL の読み方を変えるものが多く、版ごとに増える。そのため、許すものを並べる。
     */
    Set<String> allowedParameters();

    /** 接続を作ったときに1回だけ流す文。時刻の扱いを UTC にそろえる。 */
    String initialSql();

    /** データベース（カタログ）をスキーマとして扱うか。MySQL と MariaDB。 */
    default boolean catalogIsSchema() {
        return false;
    }

    boolean isSystemSchema(String schema);

    /** 名前を引用符で囲む。 */
    default String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    default String qualified(String schema, String table) {
        return quote(schema) + "." + quote(table);
    }

    /** 並べ替えの句。NULL は昇順で最後、降順で最初にそろえる（REC-003）。 */
    default String orderBy(String column, boolean ascending) {
        return column + (ascending ? " ASC NULLS LAST" : " DESC NULLS FIRST");
    }

    /** 名前にスキーマを付けない SQL の、対象のスキーマを切り替える。 */
    void switchSchema(Connection connection, String schema) throws SQLException;

    /** 時点を表す列（{@code DATETIME_TZ}）を読む。 */
    default OffsetDateTime readInstant(ResultSet rs, int index) throws SQLException {
        return rs.getObject(index, OffsetDateTime.class);
    }

    /** 値をバインドする。value は {@code ValueParser} が返した、NULL でない値。 */
    default void bind(PreparedStatement statement, int index, Object value) throws SQLException {
        switch (value) {
            case String text -> statement.setString(index, text);
            // PostgreSQL では、numeric で渡すと整数の列の索引が使われず、日付に足す数は int でなければならない
            case BigInteger integer
            when integer.bitLength() < Integer.SIZE -> statement.setInt(index, integer.intValue());
            case BigInteger integer
            when integer.bitLength() < Long.SIZE -> statement.setLong(index, integer.longValue());
            case BigInteger integer -> statement.setBigDecimal(index, new BigDecimal(integer));
            case BigDecimal decimal -> statement.setBigDecimal(index, decimal);
            case Boolean bool -> statement.setBoolean(index, bool);
            // 日付と時刻・UUID
            default -> statement.setObject(index, value);
        }
    }

    /** 利用者が書いた SQL を切り分けるための、字句の決まり */
    SqlSyntax syntax();

    /** 引用符で囲まない名前を、対象DB が探すときの名前に直す。 */
    String foldName(String name);

    /** {@code WITH} の名前と同じ名前のテーブルがあるとき、テーブルの方を使うか。標準と違い、H2 はそうする。 */
    default boolean tablesHideWithNames() {
        return false;
    }

    /** {@code 別名.名前} の名前が列に無いとき、関数の呼び出しとして扱うか。PostgreSQL。 */
    default boolean attributesCallFunctions() {
        return false;
    }

    /** 書き込みのできないトランザクションを始める。終わりは、呼び出し元が必ず取り消す。 */
    default void beginReadOnly(Connection connection) throws SQLException {
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
    }

    /**
     * 行を少しずつ受け取る間も、対象DB の側で時間を区切らせる。トランザクションを始めた後に呼ぶ。
     *
     * <p>既定では何もしない。H2 は、結果をすべて作ってから返し始める。
     */
    default void limitTime(Connection connection, Duration limit) throws SQLException {}

    /** 文字の値を SQL に直接書くときの形。利用者が書いた条件（REC-013）だけで使う。 */
    default String stringLiteral(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** {@code LIKE} の左に置く式。文字の型でないもの（PostgreSQL の列挙型など）は、文字に直す。 */
    default String likeOperand(String quotedColumn, String typeName) {
        return quotedColumn;
    }

    /** 文字に直す式。数や UUID の列を、一部の文字で探すときに使う。 */
    default String castToText(String expression) {
        return "CAST(" + expression + " AS VARCHAR)";
    }

    /** 行を少しずつ受け取るための、{@code setFetchSize} の値。全部をメモリに載せないようにする。 */
    default int streamingFetchSize() {
        return 500;
    }

    /** 対象DB の誤りの文言。ドライバーが付け足した部分は除く。自分が書いた SQL の誤りを見せるとき（QRY-012）だけに使う。 */
    default String errorMessage(SQLException e) {
        return String.valueOf(e.getMessage());
    }

    /** 誤りのあった、SQL の中の位置（1 から）。分からなければ 0 */
    default int errorPosition(SQLException e) {
        return 0;
    }

    /** 書き込みを断られた理由。値や構造のせいでなければ空。 */
    default Optional<WriteFailure> classifyWriteFailure(SQLException e) {
        String state = sqlState(e);
        return switch (state) {
            case "23505" -> Optional.of(WriteFailure.DUPLICATE);
            case "23502" -> Optional.of(WriteFailure.NOT_NULL);
            case "42501" -> Optional.of(WriteFailure.DENIED_BY_DATABASE);
            default ->
                state.startsWith("22") || state.startsWith("23") || state.equals("45000")
                        ? Optional.of(WriteFailure.VALUE_REJECTED)
                        : Optional.empty();
        };
    }

    /**
     * 計算で決まる列を、{@code DatabaseMetaData} に頼らずに調べる。
     *
     * @return テーブルと列の名前の組。{@code DatabaseMetaData} が正しければ空
     */
    default Optional<Set<List<String>>> generatedColumns(Connection connection, String schema) throws SQLException {
        return Optional.empty();
    }

    /** 参照先が無いことと、参照されていることが、同じ番号になる DB で、制約を持つテーブルの名前。分からなければ空 */
    default Optional<String> violatedTable(SQLException e) {
        return Optional.empty();
    }

    /** 文字をつなぐ式 */
    default String concat(String left, String right) {
        return "(" + left + " || " + right + ")";
    }

    /** {@code DatabaseMetaData} の型から分類を決める。 */
    default ValueType classify(int jdbcType, String typeName, int size) {
        // H2 は UUID を BINARY として返すため、名前を先に見る
        if (typeName.toLowerCase(Locale.ROOT).equals("uuid")) {
            return ValueType.UUID;
        }
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR ->
                ValueType.STRING;
            case Types.CLOB, Types.NCLOB -> ValueType.STRING;
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> ValueType.INTEGER;
            case Types.DECIMAL, Types.NUMERIC, Types.REAL, Types.FLOAT, Types.DOUBLE -> ValueType.DECIMAL;
            case Types.BOOLEAN -> ValueType.BOOLEAN;
            case Types.BIT -> size <= 1 ? ValueType.BOOLEAN : ValueType.BINARY;
            case Types.DATE -> ValueType.DATE;
            case Types.TIME -> ValueType.TIME;
            case Types.TIMESTAMP -> ValueType.DATETIME;
            case Types.TIMESTAMP_WITH_TIMEZONE -> ValueType.DATETIME_TZ;
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> ValueType.BINARY;
            default -> ValueType.OTHER;
        };
    }

    /** つながらない理由（CON-002）。 */
    default ConnectFailure classifyConnectFailure(SQLException e) {
        String state = sqlState(e);
        if (state.startsWith("28")) {
            return ConnectFailure.AUTHENTICATION_FAILED;
        }
        if (state.equals("3D000")) {
            return ConnectFailure.DATABASE_NOT_FOUND;
        }
        if (hasCause(e, List.of(java.net.SocketTimeoutException.class, java.sql.SQLTimeoutException.class))) {
            return ConnectFailure.TIMEOUT;
        }
        if (state.startsWith("08")
                || hasCause(e, List.of(java.net.ConnectException.class, java.net.UnknownHostException.class))) {
            return ConnectFailure.HOST_UNREACHABLE;
        }
        return ConnectFailure.OTHER;
    }

    static String sqlState(SQLException e) {
        return e.getSQLState() == null ? "" : e.getSQLState();
    }

    static boolean hasCause(Throwable e, List<Class<? extends Throwable>> types) {
        for (Throwable cause = e; cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            for (Class<? extends Throwable> type : types) {
                if (type.isInstance(cause)) {
                    return true;
                }
            }
        }
        return false;
    }
}
