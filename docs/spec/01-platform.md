# 01 構成と運用（`PLT`）

## 1. 構成

### PLT-001 技術

| 区分 | 使うもの |
|---|---|
| バックエンド | Java 25、Spring Boot 4 系、Gradle（Kotlin DSL） |
| 画面 | React 19、TypeScript、Vite、react-router、i18next |
| UI の部品 | make-you-chic-ui（Git サブモジュール `vendor/make-you-chic-ui`） |
| メールのテンプレート | java-mustache-processor（Git サブモジュール `vendor/java-mustache-processor`） |
| SQL の構文解析 | JSqlParser |
| 内部DB の読み書き | JPA と Flyway |
| 対象DB の読み書き | JDBC を直接使う。DB ごとの違いは方言（`CON-023`）にまとめる |

- 版は、開発の時点で最新の安定版を使い、固定します。
- バックエンドのパッケージは `cherry.mastermeister` で始めます。

### PLT-002 機能ごとの分割

- バックエンドは機能ごとのパッケージに分けます。依存は一方向にし、循環を作りません。

```text
common ← audit ← user ← auth ← account（招待・登録・利用者の管理・自分の設定・再設定）
common ← mail ← account
common ← connection（接続・取込・方言） ← permission（グループ・権限） ← record（表示と編集）
                                      ← customization（カスタマイズ定義） ← record
permission・customization ← query（実行・ビルダー・保存・履歴）
audit ← auditview（監査の画面）、audit ← appearance（外観の設定）
```

- `connection`・`permission`・`customization`・`record`・`query` は、`audit`・`user`・`auth` を使えます。`record` と `query` は互いに使いません。両方が使うもの（値の変換・SQL の解析）は `connection` か `common` に置きます。
- 下の層から上の層へ知らせるとき（取込が終わった、利用者を止めたなど）は、イベントで知らせます。
- 依存の向きと循環が無いことを、自動テスト（ArchUnit）で確かめます。

### PLT-003 成果物

- 画面を同梱した実行可能 WAR を1つ作ります。`./gradlew :backend:bootWar` の1回で、UI の部品・画面・バックエンドの順に作ります。ファイル名は `mastermeister-<版>.war` です。
- WAR は `java -jar` で動きます。`Dockerfile` と `compose.yaml` も用意します。
- 画面だけの開発は `frontend/` で `npm run dev` を使い、`/api` をバックエンドへ中継します。

### PLT-004 画面の URL の直接の表示

- `/api/**`・`/actuator/**` と実在する静的ファイルのほかは、画面の入口（`index.html`）を返します。どの画面の URL も、直接開いても再読み込みしても表示できます。
- `/api/**` の見つからない道は、画面ではなく 404 のエラー応答（`02-common.md`）を返します。

**AC**: ビルドした WAR で `/c/1/data` と `/admin/users` を直接開くと 200 で画面が出る。ログインして `/api/no-such` を呼ぶと 404 で JSON（ログインしていなければ、ほかの API と同じ 401）。

## 2. 設定

### PLT-010 設定の決まり

- 設定は環境変数だけで渡せます。アプリの設定は1つのクラスに集め、起動時に検証します。
- 必須の設定が無い、または値が正しくないときは、起動を止めます。ログには設定の名前と直し方だけを出し、値は出しません。

### PLT-011 設定の一覧

| 環境変数 | 既定 | 意味 |
|---|---|---|
| `MM_DB_URL` | `jdbc:h2:file:./data/mastermeister` | 内部DB の接続先 |
| `MM_DB_USERNAME`・`MM_DB_PASSWORD` | `sa`・空 | 内部DB の利用者とパスワード |
| `MM_JWT_SECRET` | （必須） | アクセストークンの署名鍵。Base64 で 32 バイト以上 |
| `MM_ACCESS_TOKEN_TTL` | `10m` | アクセストークンの有効期間 |
| `MM_REFRESH_TOKEN_TTL` | `24h` | リフレッシュトークンの有効期間 |
| `MM_CREDENTIAL_KEYS` | （必須） | 接続のパスワードの暗号鍵。`番号:Base64の32バイト` をコンマでつなぐ（例 `1:…,2:…`） |
| `MM_CREDENTIAL_ACTIVE_KEY` | 最も大きい番号 | 新しく暗号化するときに使う鍵の番号 |
| `MM_INITIAL_ADMIN_EMAIL`・`MM_INITIAL_ADMIN_PASSWORD` | 空 | 初期管理者 |
| `MM_BASE_URL` | `http://localhost:8080` | メールのリンクに使う URL |
| `MM_INVITATION_VALIDITY` | `24h` | 招待の有効期間（1 分以上） |
| `MM_PASSWORD_RESET_VALIDITY` | `1h` | パスワードの再設定のリンクの有効期間（1 分以上） |
| `MM_PASSWORD_MIN_LENGTH` | `12` | パスワードの最小の文字数（8 以上） |
| `MM_LOGIN_LOCK_THRESHOLD`・`MM_LOGIN_LOCK_DURATION` | `5`・`15m` | ロックまでの連続の失敗回数と、ロックの長さ |
| `MM_SMTP_HOST`・`MM_SMTP_PORT`・`MM_SMTP_USERNAME`・`MM_SMTP_PASSWORD`・`MM_SMTP_STARTTLS` | 空・`25`・空・空・`false` | メールの送信 |
| `MM_MAIL_FROM` | 空 | メールの差出人 |
| `MM_BULK_ACCESS_THRESHOLD` | `100` | 大量取得として監査に残す行数 |
| `MM_RECORDS_MAX_CHANGES` | `1000` | 1回で反映できる変更の数（1〜10,000） |
| `MM_CSV_MAX_EXPORT_ROWS` | `100000` | CSV に出力できる行数。取り込む CSV の行数の上限も兼ねる（1〜10,000,000） |
| `MM_CSV_MAX_IMPORT_SIZE` | `5MB` | 取り込む CSV の大きさ（1KB〜100MB） |
| `MM_TARGET_STATEMENT_TIMEOUT` | `30s` | 対象DB の文1つの待ちの上限 |
| `MM_TARGET_POOL_SIZE` | `5` | 接続1つあたりのプールの大きさ |
| `MM_QUERY_MAX_ROWS` | `10000` | クエリの結果で見られる行数（50〜1,000,000） |
| `MM_QUERY_EXTRA_FUNCTIONS` | 空 | クエリで追加で使える関数の名前（コンマ区切り。例 `my_func,sales.report`） |
| `MM_OTLP_ENDPOINT` | 空 | OpenTelemetry の送り先。空なら送らない |
| `MM_AUTH_REQUESTS_PER_MINUTE` | `20` | ログインなしで使える API の、接続元ごとの1分の回数 |
| `MM_FORWARD_HEADERS_STRATEGY` | `none` | 中継のサーバーが付ける転送元のヘッダーを使うか。使うなら `native` |
| `MM_LOG_FORMAT` | `json` | ログの形。`text` にすると手元で読みやすい形になる |

## 3. 内部DB

### PLT-020 使える種類

- 組み込みの H2（既定）と PostgreSQL を使えます。種類は `MM_DB_URL` だけで決まります。ほかの種類なら起動を止めます。
- 表は起動時に Flyway で作ります。H2 と PostgreSQL の両方で通る標準の SQL を使い、移行のファイルは1組にします。最初の版（0.0.0）の表は `V1__schema.sql` にまとめてあります。出した後の版で表を変えるときは、このファイルを直さず、`V2__…` から足します。
- どちらでも同じ動きになるようにします。片方だけで通る書き方（バイナリ列・生成列・DB 固有の構文）は使いません。

**AC**

| 状況 | 結果 |
|---|---|
| `MM_DB_URL` なしで起動 | H2 のファイルができ、起動する |
| 空の PostgreSQL を指定 | 同じ表ができ、起動する |
| `jdbc:mysql://…` を指定 | 起動しない。ログに `MM_DB_URL` と「H2 か PostgreSQL」が出て、URL は出ない |
| 内部DB を使う自動テスト | H2 と PostgreSQL の両方で同じテストが通る |

### PLT-021 日時

- 内部DB の日時は UTC の時点として保存し、API では UTC の ISO 8601（末尾 `Z`）で返します。

## 4. ログ・監視

### PLT-030 ログ

- 標準出力に1行1件の JSON で出します。要求ごとの追跡の番号（`traceId`）を載せ、エラー応答と監査の記録にも同じ値を載せます。
- 次の値は、ログ・監査・トレースに出しません: パスワード、トークンとそのハッシュ、鍵、対象DB の行の値、SQL のパラメータの値、URL の問い合わせの部分（`?` の後）。
- ログに出すメールアドレスは伏せ字にします（例 `a***@example.com`）。

### PLT-031 ヘルスチェック

- `GET /actuator/health` を公開します。返すのは全体の状態だけです。内部DB に届かないときは `DOWN` です。対象DB の状態は含めません。ほかの actuator の口は閉じます。

### PLT-032 OpenTelemetry

- `MM_OTLP_ENDPOINT` を設定したときだけ、トレースと指標を OTLP で送ります。既定では何も送りません。
- 指標には、API の応答時間、対象DB の接続プールの状態、対象DB の SQL の時間、クエリの実行時間、反映の件数を含めます。
- 値は `http://…:4318` の形（OTLP/HTTP の受け口）で、`/v1/traces` と `/v1/metrics` に送ります。URL でなければ起動を止めます。ログは送りません。
- トレースの SQL は、直接書いてある文字と数を `?` に置き換えます。手入力の条件（`REC-013`）やクエリには、行の値が入っていることがあるためです。対象DB の誤りは、文言ではなく番号（SQLState）だけを載せます。
- 手元で見るための構成（Grafana）を、compose の profile（`observability`）で用意します。

**AC**: 設定なしでは外への通信が無い。設定ありでは、データの一覧の要求1件が、API から対象DB の SQL までの1本のトレースになる。SQL の文にはバインドの値を含めない。

## 5. 開発とテスト

### PLT-040 開発の環境

- `compose.yaml` の profile で、Mailpit・MySQL・MariaDB・PostgreSQL（対象DB の見本）・PostgreSQL（内部DB）を起動できます。
- 対象DB の見本には、外部キー・複合の主キー・日本語の名前のテーブル・予約語の列名・主キーの無いテーブル・ビュー・各種の型・2万行以上のテーブルを含めます。

### PLT-041 テストの種類

| 種類 | 内容 |
|---|---|
| 単体 | 権限の合成・SQL の生成と解析・値の変換・YAML の読み書きは、性質のテスト（jqwik）も行う。どれもサーバーの側にある |
| 結合（内部DB） | アプリ全体を起動し、API から内部DB まで通す。H2 と PostgreSQL の両方 |
| 結合（対象DB） | MySQL・MariaDB・PostgreSQL の本物（Testcontainers）と H2 で、取込・読み取り・書き込み・クエリを通す |
| 画面の部品 | Vitest と Testing Library |
| E2E | ビルドした WAR と Playwright。正常な流れに加え、権限の拒否・編集・画面の切替・英語表示・ダークモードを含める |

- 対象DB の動きを H2 だけで確かめて済ませません。
- クエリの検査（`QRY-003`〜`QRY-005`）は、対象DB 自身にも判定させます（`QueryOracleTest`）。ランダムに組み立てて崩した SQL のうち、検査に通ったものを、使えるテーブルの権限だけを持つ DB の利用者で実行します。対象DB が「権限が無い」と断ったら、すり抜けです。いつもは 4,000 件ずつ、`-Dmm.oracle.count=100000` のように付けると、増やして探せます。検査を変えたときは、増やして流します。
- 失敗の記録（ログインの失敗・監査・ロック）は、モックでなく実際の DB で確かめます。

### PLT-042 検査の入口

- `./gradlew verify` で、書式・型・静的検査・ライセンスヘッダー・秘密情報の検出・脆弱性の検査・すべてのテスト（E2E を除く）を流します。E2E は `./gradlew e2eTest` です。
- 速く確かめる `./gradlew verifyQuick` は、コンテナを使うテストを除きます。

### PLT-043 CI とリリース

- プッシュとプルリクエストで `verify` と `e2eTest` を流します。
- `v<版>` のタグを付けると、版の食い違いを確かめ、`verify` と `e2eTest` を流したうえで WAR を作り、SHA-256 と一緒に GitHub Releases に添付します。食い違うか、検査に失敗したら中断します。
