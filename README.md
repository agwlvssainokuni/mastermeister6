# MasterMeister

RDB のマスタデータを、ブラウザから見て、探して、直すための Web アプリです。対象の DB は MySQL・MariaDB・PostgreSQL・H2 です。利用者とグループごとに、どのテーブルのどの列を見られるか、変えられるかを決められます。

開発の途中です。今できることと、これから作るものは `docs/worklog/plan.md` に、仕様は `docs/spec/` にあります。

## 動かす

要るもの: JDK 25、Node.js 26

```sh
git submodule update --init
./gradlew :backend:bootWar          # 画面も一緒に作る
cp .env.example .env                # 鍵と、初期管理者のパスワードを書く
set -a; . ./.env; set +a
java -jar backend/build/libs/mastermeister-0.0.0.war
```

`http://localhost:8080` を開き、`.env` に書いた管理者でログインします。内部DB は、`data/` の中に H2 のファイルとしてできます。PostgreSQL を使うときは `MM_DB_URL` を指定します。

### 対象DB の見本

Docker があれば、見本のデータの入った DB を起動できます。

```sh
docker compose --profile targets up -d
```

| 種類 | ホスト | ポート | データベース名 | 利用者 / パスワード |
|---|---|---|---|---|
| PostgreSQL | `localhost` | 16432 | `app` | `app` / `app` |
| MySQL | `localhost` | 16306 | `app` | `app` / `app`（追加のパラメータに `allowPublicKeyRetrieval=true`） |
| MariaDB | `localhost` | 16307 | `app` | `app` / `app` |

「接続」の画面で登録して取り込み、「権限」の画面で自分に権限を付けると、「データ」に出てきます。

### メール

利用者の招待と、パスワードの再設定にはメールが要ります。手元では Mailpit で受け取れます。

```sh
docker compose --profile mail up -d     # 届いたメールは http://localhost:16080 で見る
```

`.env.example` の `MM_SMTP_HOST` などは、この Mailpit に合わせてあります。

## 開発

```sh
./gradlew :backend:bootRun          # バックエンド（.env を読む）
npm --prefix frontend run dev       # 画面（http://localhost:5173。/api はバックエンドへ中継する）
```

| 検査 | 内容 |
|---|---|
| `./gradlew verifyQuick` | 書式・静的検査・単体テスト・WAR の作成・秘密情報と脆弱性の検査 |
| `./gradlew verify` | 上に加えて、コンテナの本物の DB を使うテスト |
| `./gradlew e2eTest` | WAR をブラウザで操作するテスト。初めの1回だけ `npx --prefix frontend playwright install chromium` |

`verify` と `verifyQuick` には、[Gitleaks](https://github.com/gitleaks/gitleaks) と [OSV-Scanner](https://google.github.io/osv-scanner/) が要ります。

## ライセンス

[Apache License 2.0](LICENSE)
