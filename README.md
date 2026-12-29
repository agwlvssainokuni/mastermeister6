# MasterMeister

[![CI](https://github.com/agwlvssainokuni/mastermeister6/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/agwlvssainokuni/mastermeister6/actions/workflows/ci.yml)
[![リリース](https://img.shields.io/github/v/release/agwlvssainokuni/mastermeister6)](https://github.com/agwlvssainokuni/mastermeister6/releases/latest)
[![ライセンス](https://img.shields.io/github/license/agwlvssainokuni/mastermeister6)](LICENSE)
[![Java](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fagwlvssainokuni%2Fmastermeister6%2Fmain%2Fbackend%2Fbuild.gradle.kts&search=JavaLanguageVersion%5C.of%5C%28%28%5Cd%2B%29%5C%29&replace=%241&label=java&color=blue)](backend/build.gradle.kts)

RDB のマスタデータを、ブラウザから見て、探して、直すための Web アプリです。対象の DB は MySQL・MariaDB・PostgreSQL・H2 です。利用者とグループごとに、どのテーブルのどの列を見られるか、変えられるかを決められます。

仕様は `docs/spec/` に、開発の計画と記録は `docs/worklog/` にあります。設定の一覧は `docs/spec/01-platform.md` の PLT-011 です。

## 動かす

### 公開した WAR を使う

要るもの: Java 25

```sh
curl -LO https://github.com/agwlvssainokuni/mastermeister6/releases/download/v0.0.0/mastermeister-0.0.0.war
curl -LO https://github.com/agwlvssainokuni/mastermeister6/releases/download/v0.0.0/mastermeister-0.0.0.war.sha256
shasum -a 256 -c mastermeister-0.0.0.war.sha256     # Linux では sha256sum -c

# 鍵と、初期管理者のパスワードを作る（初めの1回だけ）
cat > .env <<EOF
MM_JWT_SECRET=$(openssl rand -base64 32)
MM_CREDENTIAL_KEYS=1:$(openssl rand -base64 32)
MM_INITIAL_ADMIN_EMAIL=admin@example.com
MM_INITIAL_ADMIN_PASSWORD=$(openssl rand -base64 18)
EOF
chmod 600 .env

set -a; . ./.env; set +a
java -jar mastermeister-0.0.0.war
```

`http://localhost:8080` を開き、`.env` に書いてある管理者でログインします。内部DB は、起動した場所の `data/` の中に H2 のファイルとしてできます。PostgreSQL を使うときは `MM_DB_URL`・`MM_DB_USERNAME`・`MM_DB_PASSWORD` を指定します。

`.env` は無くさないでください。`MM_CREDENTIAL_KEYS` が変わると、登録した接続のパスワードを読めなくなります（入れ直せば使えます）。

次に、「接続」で対象の DB を登録して取り込み、「権限」で自分かグループに権限を付けると、「データ」と「クエリ」で使えます。管理者も、権限を付けるまでデータは見られません。

### ほかの人にも使ってもらうとき

- HTTPS で開くようにしてください。ログインを保つ Cookie は、HTTPS（か `localhost`）でしか使えません。アプリの前に、TLS を受け持つ中継のサーバー（nginx など）を置きます。
- `MM_BASE_URL` に、利用者が開く URL（例 `https://mm.example.com`）を設定します。設定しないと、中継のサーバー越しでは、ログインが保てません（別のサイトからの要求とみなして断るため）。メールのリンクにも使います。
- 中継のサーバーからだけ届くようにしたうえで、`MM_FORWARD_HEADERS_STRATEGY=native` を設定します。設定しないと、ログインなどの回数の上限（1分 20 回）を、全員で1つの接続元として数えます。
- 利用者の招待には、メールの設定（`MM_SMTP_HOST` など）が要ります。

### ソースから作る

要るもの: JDK 25、Node.js 26

```sh
git submodule update --init
./gradlew :backend:bootWar          # 画面も一緒に作る
cp .env.example .env                # 鍵と、初期管理者のパスワードを書く
set -a; . ./.env; set +a
java -jar backend/build/libs/mastermeister-0.0.0.war
```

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

「接続」の画面で、この表のとおりに登録します。

### メール

利用者の招待と、パスワードの再設定にはメールが要ります。手元では Mailpit で受け取れます。

```sh
docker compose --profile mail up -d     # 届いたメールは http://localhost:16080 で見る
```

`.env.example` の `MM_SMTP_HOST` などは、この Mailpit に合わせてあります。

### トレースと指標

`MM_OTLP_ENDPOINT` を設定すると、トレースと指標を OpenTelemetry（OTLP/HTTP）で送ります。設定しなければ、外へは何も送りません。手元では Grafana で見られます。

```sh
docker compose --profile observability up -d     # http://localhost:13000
```

`.env` に `MM_OTLP_ENDPOINT=http://localhost:14318` を書いて起動します。Grafana の「Explore」で Tempo を選ぶと、1つの要求が、対象DB の SQL まで1本のトレースで見えます。SQL の中の値は `?` に置き換えてあります。

| 指標 | 内容 |
|---|---|
| `http.server.requests` | API の応答時間 |
| `hikaricp.connections.*` | 対象DB の接続プール（`pool` は `target-番号`）と内部DB の接続プール |
| `mm.target.sql` | 対象DB の SQL の時間 |
| `mm.query.execution` | クエリの実行時間（結果ごと） |
| `mm.records.applied` | 反映した行の数（追加・変更・削除ごと） |

### コンテナ

```sh
./gradlew :backend:bootWar
docker compose --profile app up -d --build       # .env を読む。内部DB はボリュームに残る
```

コンテナの中からは、手元のマシンは `localhost` ではなく `host.docker.internal` です。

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

## リリース

1. `gradle.properties` の `version` と、この README の WAR の番号を、出す版（例 `1.0.0`）にしてコミットする
2. 同じ版のタグ（例 `v1.0.0`）を付けて push する

GitHub Actions がすべての検査を流し、タグと `version` が同じことを確かめてから、WAR と SHA-256 を GitHub Releases に添付します。食い違うか、検査に失敗すると、何も公開しません。

## ライセンス

[Apache License 2.0](LICENSE)
