# 05 接続とスキーマの取込（`CON`）

## 1. 接続の管理

### CON-001 接続の項目

| 項目 | 決まり |
|---|---|
| 名前 | 1〜100 文字。重複できない。利用者に見える |
| 種類 | `MYSQL`・`MARIADB`・`POSTGRESQL`・`H2`。作った後は変えられない |
| ホスト・ポート | 種類を選ぶと既定のポート（3306・3306・5432・9092）が入る |
| データベース名 | 必須 |
| 取り込むスキーマ | 空なら、見えるスキーマすべて（システムのものを除く）。書けば、そのスキーマだけ |
| 追加のパラメータ | `名前=値` の並び。JDBC のドライバーに渡す |
| 利用者・パスワード | パスワードは暗号化して保存し、どの API の応答にも出さない |
| 状態 | 有効・無効 |

- 追加のパラメータは、下の表のものだけを使えます。ほかは 400 で断ります。ドライバーには、サーバーのファイルの読み書き・クラスの読み込み・SQL の読み方の変更につながるもの（例 `allowLoadLocalInfile`・`socketFactory`・H2 の `INIT` と `MODE`）が多く、版ごとに増えるためです。

| 種類 | 使えるもの |
|---|---|
| PostgreSQL | `sslmode`・`sslrootcert`・`sslcert`・`sslkey`・`sslNegotiation`・`channelBinding`・`gssEncMode`・`tcpKeepAlive`・`socketTimeout`・`loginTimeout`・`prepareThreshold`・`preparedStatementCacheQueries`・`preparedStatementCacheSizeMiB`・`targetServerType` |
| MySQL | `sslMode`・`tlsVersions`・`tlsCiphersuites`・`trustCertificateKeyStoreUrl`・`trustCertificateKeyStoreType`・`fallbackToSystemTrustStore`・`allowPublicKeyRetrieval`・`socketTimeout`・`tcpKeepAlive`・`useCompression`・`cachePrepStmts`・`prepStmtCacheSize`・`useServerPrepStmts` |
| MariaDB | `sslMode`・`serverSslCert`・`enabledSslProtocolSuites`・`allowPublicKeyRetrieval`・`socketTimeout`・`tcpKeepAlive`・`useCompression`・`cachePrepStmts`・`prepStmtCacheSize`・`useServerPrepStmts` |
| H2 | `LOCK_TIMEOUT` |

- H2 は TCP のサーバーへの接続（`jdbc:h2:tcp:`）だけです。アプリの中で動くファイルやメモリの H2 は指定できません（サーバーの側にある `mem:名前` は使えます）。
- 接続は消せません。使わなくなったら無効にします。無効にすると、利用者からは見えなくなり、画面だけでなく API でも使えません。権限・保存クエリ・履歴は残り、有効に戻せば元どおり使えます。

### CON-002 接続を試す `POST /api/admin/connections/test`

- 保存する前の値でも、保存済みの接続でも試せます。編集中にパスワードが空なら、保存済みのものを使います。
- 結果は、成功（製品の名前と版）か、失敗の区分です: `AUTHENTICATION_FAILED`・`HOST_UNREACHABLE`・`DATABASE_NOT_FOUND`・`TIMEOUT`・`OTHER`。5 秒で打ち切ります。ドライバーの文言は出しません。
- 保存には、試して成功することを求めません。対象DB が止まっていても設定を保存できます。

### CON-003 パスワードの暗号化

- AES-256-GCM で暗号化し、`v1:{鍵の番号}:{IV}:{暗号文}` の形で保存します。
- 新しく保存するときは、使用中の鍵（`MM_CREDENTIAL_ACTIVE_KEY`）で暗号化します。読むときは、保存された番号の鍵を使います。
- 管理者は「すべて新しい鍵で暗号化し直す」を実行できます。前の鍵が無くて読めない接続は、名前を知らせてそのままにし、ほかは進めます。接続の一覧に、それぞれが使っている鍵の番号を出します。前の鍵のままの接続があるときは、一覧の上でそのことを知らせます。
- 鍵が無くて読めないときは `CREDENTIAL_UNREADABLE` を返し、パスワードの入れ直しで直せるようにします。

**AC**

| 状況 | 結果 |
|---|---|
| 鍵 1 で保存し、鍵 1 と 2 を設定して起動 | 使える。新しい接続は鍵 2 で保存される |
| 暗号化し直した後、鍵 1 を設定から外す | すべての接続が使える |
| 暗号化し直さずに鍵 1 を外す | その接続だけ 409 `CREDENTIAL_UNREADABLE`。ほかの機能は動く |
| 対象DB が止まっているときに、ポートを直して保存する | 保存できる |

### CON-004 接続のプール

- 接続ごとにプールを持ち、初めて使うときに作ります。設定を変えた・無効にしたときは閉じます。
- 空きが無いときは 5 秒待って 503 `TARGET_DB_UNAVAILABLE` にします。
- 対象DB の接続を借りている間は、内部DB の接続を持ちません。
- 時刻の扱いをそろえるため、対象DB の接続のタイムゾーンは UTC にします。アプリが動くマシンのタイムゾーンによって、読み書きする値が変わらないようにします。

## 2. 利用者に見せる接続

### CON-010 使える接続 `GET /api/connections`

- 有効で、取込が済んでいて、本人が読める列が1つ以上ある接続だけを返します。返すのは ID と名前だけです。ホストなどは返しません。
- スキーマの一覧（`GET /api/connections/{id}/schemas`）も、読める列が1つ以上あるものだけです。

**AC**: 権限が何も無い利用者には、空の一覧が返る。ほかの API に接続の ID を直接渡しても 404。

## 3. スキーマの取込

### CON-020 取込 `POST /api/admin/connections/{id}/import`

- 管理者が実行します。スキーマごとに読み、スキーマごとに確定します。1つのスキーマで失敗しても、ほかは取り込みます。全体で 60 秒までです。途中で時間切れになるか、つながりが切れたら、読み終えたスキーマだけを取り込み、残りは失敗として知らせます。
- 同じ接続の取込は同時に1つだけです。2つ目は 409 `CONFLICT`（`IMPORT_RUNNING`）です。無効な接続の取込は 409 `CONFLICT`（`INACTIVE`）です。
- 結果として、スキーマごとの成否と、増えた・変わった・無くなったテーブルと列を出します。
- 取込が終わったら、権限のキャッシュを捨て（`PRM-013`）、無くなったテーブルと列のカスタマイズ定義を消します。消した件数も結果に出します。
- 無くなったテーブルと列の**権限は残します**（`PRM-022`）。一時的に作り直しただけのテーブルで、設定が消えるのを防ぐためです。

### CON-021 取り込む内容

| 対象 | 内容 |
|---|---|
| テーブル・ビュー | 名前・種類・コメント |
| 列 | 名前・順番・DB の型の名前・型の分類（`CON-022`）・長さ・桁数・小数の桁数・NULL を許すか・既定値・自動採番か・計算で決まる列か・コメント |
| 主キー | 列の並び |
| 一意制約 | 名前と列の並び |
| 外部キー | 名前・列の並び・参照先のスキーマとテーブルと列の並び |

### CON-022 型の分類

列の型を次の分類にそろえます。絞り込みの演算子・入力部品・検証・値の変換は、すべてこの分類で決めます。

| 分類 | 例 | 編集 |
|---|---|---|
| `STRING` | `varchar`・`text`・MySQL の `enum`・PostgreSQL の列挙型 | ○ |
| `INTEGER` | `int`・`bigint`・`smallint`（符号なしを含む） | ○ |
| `DECIMAL` | `decimal`・`numeric`・`float`・`double` | ○ |
| `BOOLEAN` | `boolean`・MySQL の `tinyint(1)`・`bit(1)` | ○ |
| `DATE` | `date` | ○ |
| `TIME` | `time`（時差なし） | ○ |
| `DATETIME` | `timestamp`（PostgreSQL・H2）・`datetime`（MySQL） | ○ |
| `DATETIME_TZ` | `timestamptz`・MySQL の `timestamp` | ○ |
| `UUID` | `uuid` | ○ |
| `BINARY` | `blob`・`bytea`・`varbinary` | ×（値を読まず「バイナリ」と出す） |
| `OTHER` | `json`・配列・空間の型・`interval`・時差つきの時刻 | ×（文字にして表示だけ） |

### CON-023 DB ごとの違い

次の違いは1か所（方言）にまとめ、ほかの部分には書きません: 接続の URL、名前の引用符、システムのスキーマ、スキーマの切替、行の排他、ページ送り、NULL の並び、エラーの区分、型の分類、読み取り専用のトランザクションの始め方。

- スキーマの切替は、PostgreSQL は `search_path`、H2 は `SET SCHEMA`、MySQL と MariaDB は `USE` 文で行います。切り替えるのはクエリの実行だけで、そのたびに選び直します。ほかの処理は、いつも完全な名前（`スキーマ.テーブル`）を使うため、切り替えの影響を受けません。

**AC**（MySQL・MariaDB・PostgreSQL・H2 のそれぞれ）

| 状況 | 結果 |
|---|---|
| 日本語の名前のテーブル・予約語の列（`order`）・大文字まじりの名前 | 取り込め、一覧も編集もできる |
| 複合の外部キー | 1つの外部キーとして、列の並びのまま取り込む |
| 2つのスキーマに同じ名前のテーブル | 別のものとして取り込む |
| 列を1つ消して取り込み直す | 結果に「無くなった列」が出る。その列の権限は残り、カスタマイズ定義は消える |
| MySQL で、接続のデータベースとは別のデータベースを選んでクエリを実行 | 選んだ方のテーブルが読める |

### CON-024 構造の画面 `POST /api/connections/{id}/tables/structure`

- テーブルの列・型・コメント・主キー・一意制約・外部キーを見られます。利用者には、読める列だけを見せます。読めない列を含む制約は、制約ごと見せません。参照先のテーブルか列を読めない外部キーも、見せません。カスタマイズ定義は重ねず、取り込んだとおりに出します。
