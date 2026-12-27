# MasterMeister4 調査レポート（MM4 と MM5 の差分、6代目への掘り起こし）

- 調査日: 2026-12-27。読み取り専用（ビルド・起動なし）
- パス表記: `MM4/` = `../MasterMeister4/`、`MM5/` = `../MasterMeister5/`
- Java の省略: `MM4-J/` = `MM4/backend/src/main/java/cherry/mastermeister/`、`MM5-J/` = `MM5/backend/src/main/java/cherry/mastermeister5/`
- 確度: 【確認】= コード・記録・データで確認 / 【読解】= コードを読んだ結論で、実行再現はしていない / 【推測】= 状況からの推定

---

## 0. 要点

1. MM4 は「途中で止まった」世代ではない。全10ユニットと Build and Test が完了し、`v0.0.0` を GitHub Releases に公開している。その後 Playwright E2E 5シナリオ19件まで入った【確認】。
2. MM5 が MM4 より弱い主因は、**要件テンプレートへの圧縮で要件文が落ちたこと**。MM4 の `initial-request.md` → `requirements.md` → `templates/`（= MM5 の要件入力。両者は diff で完全一致）と短くなる途中で、権限・ビルダー・履歴の核となる文が消えた【確認】。
3. 最大の後退は、(a) クエリ実行の権限チェック消失、(b) クエリビルダーが自由記述テキスト欄8個になったこと、(c) マスタ更新の安全性（識別子クオート・型変換・影響行数・行単位エラー）の消失。
4. MM5 の方が良い点も明確にある（招待制、パスワードリセット、接続の論理削除、3値の補助権限、相関ID、表示カスタマイズなど）。MM4 への単純な巻き戻しは不適切。
5. MM4・MM5 とも、**監査ログとアカウントロックがトランザクション境界の誤りで機能していない箇所**がある。MM4 の一部は内部DBの実データで裏付けた。どちらの世代の記録にも載っていない、未発見の不具合。

---

## 1. 到達点

| 範囲 | 状態 | 根拠 |
|---|---|---|
| UNIT-01 デザインシステム（自作部品、テーマ、i18n、モック） | 完了 | `MM4/frontend/src/design-system/`, `MM4/frontend/src/mocks/` |
| UNIT-02 登録・認証 | 完了 | `MM4-J/registration/`, `MM4-J/auth/` |
| UNIT-03 接続・スキーマ取込 | 完了 | `MM4-J/rdbmsconnection/` |
| UNIT-04 グループ・権限 | 完了 | `MM4-J/group/`, `MM4-J/permission/` |
| UNIT-05 マスタメンテ | 完了 | `MM4-J/masterdata/` |
| UNIT-06 クエリ保存・実行 | 完了 | `MM4-J/query/` |
| UNIT-07 クエリビルダー | 完了 | `MM4-J/querybuilder/` |
| UNIT-08 クエリ履歴 | 完了 | `MM4-J/queryhistory/` |
| UNIT-09 監査ログ閲覧 | 完了 | `MM4-J/audit/` |
| UNIT-10 CI/CD | 完了・実運用確認済み | `MM4/.github/workflows/{ci,release}.yml`、git tag `v0.0.0`、`MM4/aidlc-docs/audit.md`（v0.0.0リリースの項、WAR 約110.7MB添付） |
| 横断: TraceAspect / Actuator / OpenTelemetry | 完了（UNIT-06 の途中で所有者の依頼により追加） | `MM4-J/common/aop/TraceAspect.java`, `MM4/observability/` |
| 横断: Playwright E2E | 完了（ローカル実行のみ、CI未統合） | `MM4/e2e/tests/*.spec.ts` |

- テスト件数: backend 427 + mustache 197 + frontend 253 = 877（`MM4/aidlc-docs/construction/build-and-test/build-and-test-summary.md`）。テストファイル数は backend 64 対 MM5 40、frontend 60 対 MM5 20【確認】。
- 期間: 実装は 7/20〜7/29 の10日間。8/17 と 8/20 のコミットは次世代向けテンプレート作成のみ【確認: git log】。MM5 は 8/21〜8/24 の4日間。
- 未着手: Operations フェーズ（手法上のプレースホルダー）、E2E の CI 統合、OWASP Dependency-Check の実施（NVD APIキーが無く全ユニットで見送り）。
- 「途中で止まっている」という記憶とのずれの理由は不明。`origin/trial-main` は UNIT-02 設計で止まっており、その印象と混ざった可能性がある【推測】。

### origin/trial-main
main の `d1d8a0c` から分岐した初回試行。UNIT-01 実装後、UNIT-02 の Functional Design 承認待ちで停止。所有者が CONSTRUCTION を全ロールバックし（`MM4/aidlc-docs/audit.md:253`）、INCEPTION を延長してプロジェクト構成（Gradle マルチモジュールで単一成果物）とモック画面を追加してからやり直した。ユニット分割・設計思想は main と同じで、**掘り起こすべき固有のアイデアは見当たらない**。

---

## 2. MM4 → MM5 の差分表

凡例: ▼▼ 重大な後退 / ▼ 後退 / ＝ 同等 / ▲ MM5 が良い

### 2.1 認証・登録・ユーザ

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| 登録方式 | 自己申告＋管理者承認 | 管理者招待制 | ▲（所有者の意図的変更） |
| ロール変更 | 無い | 双方向変更 `MM5-J/useraccount/service/UserAccountServiceImpl.java` | ▲ |
| パスワードリセット・変更 | 無い | あり（同上、`MM5/frontend/src/routes/{ForgotPassword,ResetPassword,ChangePassword}Screen.tsx`） | ▲ |
| トークン保管 | 両トークン sessionStorage（所有者の明示指示 `MM4/aidlc-docs/audit.md:869`） | access=メモリ、refresh=HttpOnly+Secure+SameSite=Strict Cookie `MM5-J/platform/security/AuthCookieSupport.java` | ▲ XSS耐性。ただし所有者の MM4 での選択とは逆なので要確認 |
| 漏洩パスワード照合 | HIBP k-Anonymity API、3秒タイムアウト、失敗時は通す `MM4-J/registration/PasswordBreachChecker.java` | 同梱の191行の固定リスト `MM5/backend/src/main/resources/security/common-passwords.txt` | ▼（外部通信が不要という利点はある） |
| アカウントロック | 実装はあるが機能しない（§5.1） | 同じ理由で機能しない（§5.1） | 両方NG |
| 公開APIのレート制限 | 登録のみ | ログイン等にも適用 `MM5-J/platform/security/RateLimitFilter.java` | ▲ |
| メール件名 | テンプレートHTMLの `<title>` を件名にする（所有者発案 `audit.md:813`） | 件名は messages.properties、本文は mustache のプレーンテキスト | ▼ 所有者の意向から外れた |
| メール言語 | ユーザの言語設定を使用 | 操作した側のブラウザ言語（招待なら管理者の言語） `AdminUserController.java:62` | ▼ |
| メール送信失敗 | 通す（fail-open） | 例外で業務処理ごと失敗【読解】 | 設計判断が必要 |

### 2.2 接続・スキーマ取込

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| 接続テスト | 保存済み・未保存フォームの両方で単独実行可 `RdbmsConnectionService.java`（testConnection / testConnectionUnsaved） | 登録・更新時に必ず試験。単独のテスト操作は無い | ▼（登録時の強制自体は▲） |
| 接続不能時の登録 | 可能（意図的に分離） | 不可 | 判断次第 |
| 接続の終了 | 物理削除。履歴・監査は「(削除済み接続)」と表示 | 無効化/再有効化 | ▲ 履歴と権限が残る。ただし**無効化後もAPIでは実行可能**（下行） |
| 無効接続の拒否 | 該当なし | `QueryServiceImpl`・`MasterMaintenanceServiceImpl` に状態チェックが無い。画面側のフィルタだけ【読解】 | MM5の穴 |
| 暗号鍵の世代管理 | `keyId:base64key` の複数世代。最大keyIdで暗号化、全世代で復号、起動時検証 `MM4-J/rdbmsconnection/ConnectionCredentialCipher.java` | 単一鍵。文字列の先頭32バイトを鍵にする `MM5-J/platform/security/ConnectionSecretCipher.java` | ▼ |
| 方言抽象 | `RdbmsDialectStrategy`（URL構築・スキーマ切替・システムスキーマ判定・識別子クオート） | 無い（switch でURL構築のみ） | ▼▼ |
| 複数スキーマ取込 | 全スキーマ自動検出 | 自動検出＋任意の schemaNameHint で限定 | ▲ |
| 取込の原子性 | 全体で all-or-nothing、60秒で強制中断 | スキーマ単位で部分成功、結果サマリ表示 | ▲（全体タイムアウトは消えた▼） |
| 取り込む情報 | 正規化型、デフォルト値、PK/FK/UNIQUE/INDEX、複合キー、参照先 `SchemaIntrospectionService.java` | 型名文字列、NOT NULL、PK、FK（制約名なし、複合FKのまとまりが消える）`MM5-J/connectionschema/service/SchemaMetadataReader.java` | ▼ 正規化型が無いことが型変換・ウィジェット判定の弱さにつながる |
| スキーマ詳細画面 | テーブル→カラム＋制約バッジ `MM4/frontend/src/pages/SchemaDetailPage.tsx` | 無い（権限画面のバッジのみ） | ▼ |
| 取込日時の一覧表示 | 詳細画面のみ | 接続一覧に表示 | ▲ |
| 一般ユーザへの接続情報 | 権限のある接続だけ、表示名のみ（BR-MASTER-13） | **全接続の名前・ホスト・ポート・DB名を全員に返す** `MM5-J/connectionschema/controller/dto/ConnectionSummaryResponse.java` | ▼▼ |
| 一般ユーザへのスキーマ情報 | 権限でフィルタ | **全スキーマの全テーブル・カラムを権限無視で返す** `ConnectionViewController.java` の `GET /api/connections/{id}/schema` | ▼▼ |

### 2.3 グループ・権限

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| 判定ロジック | 個別優先→グループ合成 | 同じ | ＝ |
| 補助権限 | 2値。テーブル行を作るとスキーマ設定を上書きする | 3値（-/true/false）で継承を表現 | ▲ |
| 主権限と補助権限の独立性 | 主権限が未設定のまま CREATE を付けると主権限 `NONE` が書かれる `AccessPermissionTreePage.tsx:228` | 主・補助それぞれ null 可 | ▲ |
| 複数スキーマ時の権限画面 | スキーマ名込みで照合 | **`entryKey` にスキーマ名が無い** `MM5/frontend/src/routes/admin/PermissionScreen.tsx:63`。全スキーマ行が同じ値を表示し、同名テーブルも衝突する。補助権限の保存では別スキーマの値を引き継いで書き込む【読解】 | ▼▼ |
| 識別子の制約 | 無し（クオートで対応） | `^[A-Za-z0-9._-]+$` のみ `AccessControlServiceImpl.java:57`。日本語名などに権限を設定できない | ▼ |
| DB制約 | 複合UNIQUE（NULLはセンチネル値）＋外部キー `V14__create_access_permission_table.sql` | UNIQUE も外部キーも無い `V13__create_permission_entry.sql` | ▼ |
| キャッシュ無効化 | 全消去 | ユーザ/グループ/接続単位 | ▲ |
| ビューの扱い | 常に読み取り専用（BR-MASTER-02） | PKが無いテーブルとして扱うため、CREATE を付けると INSERT 可になる `AccessControlServiceImpl.java:274`【読解】 | ▼ |
| 監査の内容 | 対象リソースと設定値（例 `public.products` `UPDATE,CREATE`） | 主体と接続IDのみ。**何をどう変えたか残らない** `recordPermissionChanged` | ▼ |
| YAMLエラー | 未解決の主体名・重複キーを具体的に返す | 定型文のみ | ▼ |

### 2.4 マスタメンテナンス

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| 構造化フィルタUI | 列×型別演算子（=,<,<=,>,>=,BETWEEN,前方一致,部分一致）の条件行を追加 `MasterDataRecordListPage.tsx` | **UIが無い**（WHERE 手入力欄のみ）。APIとDTOは残っている `MasterMaintenanceServiceImpl.java` | ▼▼ 要件「直感的なUI」を満たさない |
| フィルタと手入力の併用 | AND 結合（BR-MASTER-15） | 手入力があると構造化条件は無視 | ▼ |
| 手入力WHEREの検証 | JSqlParser で構文木を許可リスト検証し、リテラルをバインドして再構築 `RawQueryConditionValidator.java` | `;` `--` `/*` の拒否だけで文字列連結。サブクエリで権限外テーブルを参照できる【読解】 | ▼▼ |
| 手入力の表現力 | 比較と AND/OR のみ。**IS NULL / LIKE / IN / BETWEEN / NOT は拒否** | 自由 | ▲ 使い勝手はMM5。両立が課題 |
| 手入力ORDER BY | UIあり | UIなし（ヘッダクリックのソートあり） | 一長一短 |
| 識別子クオート | 方言別 | **なし**。予約語・大文字小文字混在・日本語の名前で壊れる【読解】 `MasterMaintenanceServiceImpl.java:201,451` | ▼▼ |
| 主キー指定の検証 | 主キー全列を必須とし、WHERE はサーバ側の主キー定義から生成 | **クライアントが送ったキー名をそのままSQLへ連結**。空チェックのみ `:433,:442,:587`。SQLインジェクションと、複合キーの一部だけ指定した広範囲更新・削除が可能【読解】 | ▼▼ |
| 影響行数 | 1行でなければ失敗として全体ロールバック `RecordBatchService.java:240,252` | 確認しない。対象行が消えていても成功扱い | ▼▼ |
| 型変換 | 正規化型で文字列→数値/日時/真偽へ変換 | 画面の文字列をそのままバインド（UI部品のコメントも「変換は呼び出し側」だが、呼び出し側に変換が無い `CellEditor.tsx`）。PostgreSQL の数値・日付列の更新・作成は型エラーになる見込み【読解】。MM5 のテストは H2 のみで、E2E も編集操作を含まない | ▼▼ |
| 反映エラー | 行番号・コード・DBメッセージを全件返す | 最初の1件で中断。制約違反は `GlobalExceptionHandler` に受け手が無く 500「内部エラー」【確認】 | ▼▼ |
| 件数上限 | 1バッチ1,000件（設定可） | 無し | ▼ |
| 既定の並び順 | 主キー順（ページングを安定させるため）`RecordQueryService.java:54` | カスタマイズ定義が無ければ並び順なし | ▼ |
| 変更の可視化 | 編集セル・追加行・削除予定行を色分け、追加行を一覧に表示 | 編集値の重ね表示のみ。**追加予定の行は画面に出ない** `MasterDataScreen.tsx:209` | ▼ |
| 変更の破棄 | 無い | 破棄ボタンあり | ▲ |
| 読込エラー・ローディング表示 | あり | 一覧取得に catch もスピナーも無い。不正なWHEREは無反応 | ▼ |
| 表示カスタマイズ | 無い | YAMLでラベル・列順・非表示・検証 | ▲ 新機能。ただし **`inputWidget`/`selectOptions` は画面で未使用**（`MM5/frontend/src/api/masterData.ts:39-40` に型だけ）。セレクト・日付・チェックボックスは出ない |
| 主キーが読めない行 | 主キー権限が無い列は返さない | 識別用に主キー値を別取得、UPDATE は禁止 | ▲ 意図は明確。ただし主キーの値自体は応答に含まれる【読解】 |

### 2.5 クエリ実行・保存

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| スキーマの許可判定 | 実行者がREAD以上を持つスキーマのみ `QueryExecutionService.java:153` | **取込済みなら誰でも可** `ConnectionSchemaServiceImpl.java:435`。権限ゼロの一般ユーザも全接続の全データを SELECT できる【確認】 | ▼▼ 最重要 |
| 読み取り専用判定 | 構文解析で単一SELECTのみ | 先頭が SELECT/WITH かの正規表現＋禁止文字＋`setReadOnly(true)` | ▼ `WITH ... DELETE` 系は正規表現を通る（最後の砦は JDBC の read-only）。`setReadOnly` の併用は▲ |
| スキーマ切替 | 方言別（PostgreSQL は `SET search_path`、MySQL系は不要） | 一律 `Connection#setSchema` | 簡潔だが方言差は未検証 |
| パラメータ検出 | サーバは構文木、画面は正規表現 | 正規表現のみ。文字列中の `:` を誤検出しうる | ▼ |
| ページング | 有無を選択、総件数・ページ移動 | 無い。1,000行で打ち切り `QueryServiceImpl.java` | ▼ |
| 上限超過 | 10,000行（設定可）でエラーにし、ページングを案内 | 1,000行固定。「打ち切り」表示 | 一長一短 |
| タイムアウト | 設定可、専用エラー 408 | 30秒固定、500 内部エラー【読解】 | ▼ |
| SQL文法エラー | 500 内部エラー | 500 内部エラー | 両方NG |
| 保存クエリの所属 | **接続に紐付け**（所有者指示 `audit.md:1861`） | 接続を持たない | ▼ 所有者の決定が消えた |
| 保存クエリの管理 | 一覧画面、公開範囲フィルタ、自分の非表示分も表示可、保存時にSQL検証 | ドロップダウン1つ、保存時の検証なし | ▼ |
| 保存クエリを編集して実行 | 画面が分かれている | 保存クエリを選ぶと画面で編集しても**保存済みSQLが実行される**（`QueryScreen.tsx` handleExecute が savedQueryId を優先）【読解】 | ▼ |

### 2.6 クエリビルダー・リバースエンジニアリング

| 項目 | MM4 | MM5 |
|---|---|---|
| 構築UI | テーブル・列・JOIN種別・結合条件・集計関数・DISTINCT・演算子・並び順を選択部品で指定。候補は列単位の実効権限でフィルタ `MM4/frontend/src/pages/QueryBuilder*.tsx` | **句ごとの自由記述テキスト欄8個** `MM5/frontend/src/routes/admin/QueryScreen.tsx:235-242` |
| SQL生成 | JSqlParser のオブジェクトモデル。値を型検証して埋め込み。GROUP BY 整合性も検証 | 文字列連結 `queryBuilder.ts` buildSql |
| 逆変換 | 構文木から構造へ。表現できない構文は**丸ごと拒否**し理由を返す（BR-QUERYBUILDER-07） | 正規表現1本 `queryBuilder.ts:76`。一致しなければSQL全文を SELECT 欄に入れる |
| 逆変換時の権限 | 参照テーブル・列を検査（403と422を区別） | 無い |
| 画面間連携 | 実行⇄ビルダー⇄保存、履歴→3画面 | 同一画面のタブ切替のみ |

判定は ▼▼。「SQLの知識がない一般ユーザ」（`04-personas-and-glossary.md`）には MM5 のビルダーは使えない。原因は §5.2。

MM4 ビルダーの限界: `:param` を扱えない（逆変換は拒否、条件値は常にリテラル）、`SELECT *` 非対応、OR 不可、識別子をクオートしない【読解: `QueryBuilderService.java`】。

### 2.7 履歴・監査

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| 履歴の閲覧範囲 | 一般ユーザは自分の分のみ。改ざん指定も強制的に自分へ `QueryHistoryController.java` | **全ユーザが全員のSQLとパラメータを閲覧可**（BR-12 で明文化）。PRIVATE 保存クエリのSQLも見える | ▼▼ |
| 表示名 | 実行者名・接続名・保存クエリ名を解決、削除済みは代替表示 | **ID の数値のまま** `QueryHistoryScreen.tsx`, `AuditLogScreen.tsx` | ▼ |
| 履歴からの遷移 | 実行・保存・ビルダー | 無い | ▼ |
| 絞込の選択肢 | 履歴実績ベースのスキーマ・接続（権限喪失・削除後も選べる） | スキーマは手入力 | ▼ |
| 監査の絞込 | 種別（訳語付き選択）、ユーザ・接続の選択、結果、日時 | 種別・ユーザIDを**手入力**、日付のみ | ▼ |
| 監査の構造 | connectionId・対象・結果を列で保持 | details に JSON、接続で絞れない。相関IDあり | 一長一短 |
| 失敗の記録 | 結果列はあるが実際には残らない（§5.1） | 結果列が無く、操作の拒否・失敗は記録対象外 | 両方NG |
| 大量取得の判定 | 返した行数。画面のページは20件固定なので閾値100に届かない | 総件数で判定、クエリも対象 | ▲（ただし一覧表示のたびに記録される） |
| 実データ | クエリ実行・マスタ更新の監査が**1件も記録されない**（§5.1） | 記録される | ▲ |

### 2.8 横断

| 項目 | MM4 | MM5 | 判定 |
|---|---|---|---|
| i18n | 切替UI、ブラウザ言語検出、`Accept-Language` 送信、`<html lang>` 更新 | **`lng: "ja"` 固定**（`MM5/frontend/src/i18n/i18n.ts:33`）。切替UIも `changeLanguage` 呼び出しも無く、英語訳317行に到達できない【確認】 | ▼▼ 要件「初期から日英」未達 |
| テーマ | ライト/ダーク切替 | ライト/ダーク＋文字サイズ。ブランド色・フォントは API のみで**管理画面が無い**（`updateAppTheme` の呼び出し元ゼロ、`theme.ts:58`）【確認】 | ▲ だが未完成 |
| APIエラー | `ApiException` 基底1つ。引数付きメッセージ（「{0}件まで」）。DB側エラーを変換 | 機能別例外5種を個別ハンドラで処理。引数なし（「8文字以上」が固定文で設定値と連動しない）。相関ID付き | MM4の基底1つ＋MM5の相関IDが良い |
| 必須パラメータ欠落 | 400（500になる不具合を修正済み） | 専用ハンドラが無く 500 になる見込み【読解】 | ▼ |
| 設定の集約 | `AppProperties` 1本＋コンストラクタ検証（所有者指示 `audit.md:917`） | 7個の `*Properties` に分散 | ▼ |
| 可観測性 | OTLP でトレース・メトリクス・ログ、Grafana/Tempo/Prometheus/Loki、Actuator、TraceAspect | **すべて無い**。JSON構造化ログ＋相関IDはある | ▼▼ / JSONログは▲（MM4は依存だけ入れて未使用） |
| CI/CD | CI（backend/frontend/依存スキャン）、タグ→版数検証→WARをRelease添付 | **`.github` が無い** | ▼▼ |
| 依存脆弱性 | OWASP Dependency-Check 設定 | 無い | ▼ |
| E2E | 5シナリオ19件、`webServer` で自動起動、毎回DB初期化、否定系（403・メニュー非表示）あり | 1本の通しシナリオ。編集操作・否定系なし | ▼ |
| Docker | 無い | `Dockerfile` あり | ▲ |
| HTTPヘッダー | CSP のみ明示 | HSTS・Referrer-Policy 等も明示 | ▲ |
| UI部品 | リポジトリ内の自作 | `make-you-chic-ui` を submodule で利用 | ▲（所有者の意図的変更）。表に行・セルの状態表示が無い点は後退 |

---

## 3. 掘り起こすべきアイデア

### 価値: 高

| # | 内容 | MM4での状態・根拠 | MM5での状況 | 採る理由 |
|---|---|---|---|---|
| A1 | **クエリ実行を実効権限で制限し、候補の接続・スキーマも権限でフィルタ** | 実装済み（スキーマ単位）`QueryExecutionService.java`、BR-QUERY-02〜04 | 消失 | 権限モデルの意味が無くなる穴。6代目ではさらに踏み込む余地がある。MM4 は同じスキーマ内の他テーブルや `other_schema.t` 参照を止めておらず（BR-QUERY-04 で「静的解析が負担」と割り切り）、一方で構文木の走査器（`TablesNamesFinder`）は既に使っていた |
| A2 | **選択部品で組み立てるビルダー＋構文木ベースの生成・逆変換** | 実装済み。所有者レビュー8件で磨かれている（FROMにJOINを統合、タブ順、1行化、右辺候補の拡大） | テキスト欄8個 | ペルソナ（SQLを知らない利用者）に必須。`:param` 対応は6代目で足す |
| A3 | **表現できないSQLは部分反映せず拒否** | BR-QUERYBUILDER-07 | 全文を SELECT 欄に投入 | 「一部の条件が欠けたSQLを正しいと誤認する」事故を防ぐという理由が明確 |
| A4 | **方言 Strategy（クオート・URL・スキーマ切替・システムスキーマ）** | `MM4-J/rdbmsconnection/dialect/` | 消失 | 4種のDB対応の土台。ビルダーの生成SQLにも適用すべき（MM4の漏れ） |
| A5 | **正規化型を取込時に保存し、型変換・演算子・ウィジェットの共通の元にする** | `NormalizedType`, `ColumnDataTypeMapper` | 型名文字列の部分一致 `defaultWidgetFor` | MM5 の表示カスタマイズ（ウィジェット）と組み合わせると効果が大きい |
| A6 | **行単位の反映結果（行番号＋理由）、影響行数の検証、全件ロールバック** | `RecordBatchService.java` | 消失 | 業務ツールとして必須。DB生メッセージの露出可否だけ再検討 |
| A7 | **型別演算子の構造化フィルタUI＋手入力とのAND併用** | `MasterDataRecordListPage.tsx`, BR-MASTER-05/15 | UI消失 | 要件どおり。IS NULL は両世代のUIに無いので追加が必要 |
| A8 | **手入力WHERE/ORDER BYの構文木許可リスト** | `RawQueryConditionValidator.java` | 禁止文字のみ | 許可構文を IS NULL/LIKE/IN/BETWEEN/NOT まで広げれば、MM5 の自由さと両立できる |
| A9 | **履歴は一般ユーザ=自分のみ、管理者=全員/自分。補助的な選択肢の一覧にも同じ範囲を適用** | `QueryHistoryController.java`, BR-QUERYHISTORY-03/10 | 全員に公開 | MM4 で「一覧は絞ったが選択肢APIから漏れる」型を発見し全体点検した知見ごと引き継ぐ |
| A10 | **CI/Release（版数不一致なら中断、WAR添付）** | `.github/workflows/` | 無い | 実績あるファイルがそのまま使える。所有者の指示も明確 |
| A11 | **日英切替** | `i18n/index.ts`, `LanguageSwitcher.tsx` | 日本語固定 | 要件未達の解消。実装は小さい |

### 価値: 中

| # | 内容 | 根拠（MM4） | MM5 | 私見 |
|---|---|---|---|---|
| B1 | OpenTelemetry 一式（既定無効、環境変数で有効化） | `MM4/observability/`, `build.gradle.kts` の版固定 | 無い | 所有者が自発的に依頼した機能（`audit.md:1996-2014`）。要件入力は「監視ダッシュボードは求めない」のままなので意向確認が要る |
| B2 | 接続パスワード暗号鍵の世代管理 | `ConnectionCredentialCipher.java` | 単一鍵 | 後付けは移行が要るため、最初から `key_id` 列だけでも持つ価値がある |
| B3 | 履歴→実行/保存/ビルダー、相互遷移 | `QueryHistoryPage.tsx`, BR-QUERYBUILDER-12 | 無い | 当初要件 FR-8.4。MM4 は履歴からパラメータ値を引き継げない（DBには保存しているが応答に無い） |
| B4 | 保存クエリを接続に紐付け | `SavedQuery.connectionId` | 無い | 所有者の決定。スキーマは実行時選択のまま |
| B5 | 接続→テーブル→レコードを URL で表す画面構成 | `/master-data/:connectionId/...` | 1画面のドロップダウン | 再読込・共有・戻るが効く |
| B6 | 監査画面の選択式絞込と名前解決、結果列、対象列 | `AuditLogPage.tsx`, `AuditLogQueryService.java` | ID手入力 | MM5 の details JSON・相関IDと併用がよい |
| B7 | 未保存の値での接続テスト、エラー分類 | `RdbmsConnectionService.java` | 登録時のみ | SQLState `08`/`28` による分類も MM4 の方が確実 |
| B8 | スキーマ詳細画面 | `SchemaDetailPage.tsx` | 無い | 権限・カスタマイズ設定の前提確認に使う |
| B9 | 変更前の可視化（編集・追加・削除予定の色分け） | `DataTable.tsx` の cellStates/rowStates | 部品に無い | `make-you-chic-ui` 側への追加が必要 |
| B10 | クエリ結果のページング有無 | `QueryExecutionService.java` | 無い | 当初要件。MM4方式（SQLをサブクエリで包む）は重複列名や ORDER BY の維持に懸念があり【推測】、方式は再検討 |
| B11 | E2E の土台（自動起動・DB初期化・Mailpit・API経由の準備） | `MM4/e2e/` | 別実装 | 否定系・権限系を中心に拡充 |
| B12 | 件名を `<title>` で管理するHTMLメール | `MailTemplateRenderer.java`, BR-MAIL-03 | プレーンテキスト | 所有者発案。未検出なら失敗させる規則付き |

### 価値: 低

- TraceAspect（全メソッドのトレース）: 有効化すると平文パスワード・トークンがログに出る。OTel があれば優先度は下がる。
- HIBP 照合: 外部通信の可否次第。MM5 の191件よりは実効性がある。
- 開発専用のモック画面 `/mock/*` と部品カタログ: UIライブラリ側に役割が移った。

---

## 4. 実機検証・差し戻しからの教訓

### 記録に残っている不具合（未発見だったものは §5.1）

| 事象 | 原因 | 教訓 | 根拠 |
|---|---|---|---|
| 保存クエリの更新・非表示化がDBに反映されない | `@Transactional` 漏れ。Mockito は同じオブジェクトを返すため検出不能 | 永続化は実DBで検証する | `unit-06/code/business-logic-summary.md:21` |
| PostgreSQL で DELETE が失敗 | 主キーを文字列でバインド。H2 は暗黙変換で通る | 対象RDBMS相手の検証を H2 で代用しない。**MM5 で同種の問題が再混入している見込み** | `unit-05/code/data-access-layer-summary.md` §6 |
| YAML 再インポートで一意制約違反 | Hibernate は同一フラッシュ内で DELETE を INSERT の後に実行 | 全置換は間に flush | `unit-04/code/business-logic-summary.md:26` |
| 起動失敗が3回（ObjectMapper 注入、2コンストラクタ、CGLIB と record） | 全体を起動するテストが無い | 最低1本の起動テストを置く。MM4・MM5 とも `@SpringBootTest` は**ゼロ**【確認】。MM5 も最初の実起動で7件の不具合が出た（`MM5/aidlc-docs/audit.md` E2E追加の項）。うち ObjectMapper の注入と `spring-boot-flyway` の不足は **MM4 で解決済みだった問題の再発**（後者は所有者が `audit.md:837` で指摘済み） | `unit-05/code/api-layer-summary.md` §4、`unit-02/code/business-logic-summary.md` |
| `SELECT 1; DELETE ...` が読み取り専用と判定 | `parse()` は先頭文しか見ない | `parseStatements()` で件数を確認 | `unit-06/code/business-logic-summary.md:7` |
| 別テーブルの制約バッジが残る | MySQL の主キー名は常に `PRIMARY`、React の key 衝突 | key は種別＋テーブルを含める | `audit.md:1285` |
| 承認後に古い絞込で再取得される | 非同期処理が古い値を保持 | E2E で発見した実バグ | `audit.md` E2E導入の項 |
| ビルダーからSQLが引き継がれない | 受け側の実装漏れと、非同期取得による上書き | 画面遷移は往復で試験 | `audit.md:2333` |
| ダークモードで編集可能セルの文字が黒いまま | 色の固定 | curl による検証では見つからない。ここから Playwright 導入へ | `audit.md:1789,1798` |
| 1接続=1スキーマ前提で実装、UNIT-04 で遡及修正 | 当初要件の読み落とし | 所有者の「前提になっている？」で発覚 | `audit.md:1349` |
| DELETE API の対象が特定できない | 権限解除のつもりが全削除になりかねない仕様 | 破壊的APIは対象範囲を明記 | `audit.md:1397` |
| CI の secrets 参照エラーが2回 | `if` で secrets を直接参照できない | env に写してから判定 | `audit.md:2919,2928` |

### 捨てた設計

- 管理者ダッシュボード → 「ユーザ管理」に統合し、代わりに機能カードのトップ画面を新設（`audit.md:741-757`）。
- 却下者の再登録 → 却下の取り消しに変更（`audit.md:733`）。
- `/access-control` → `/groups` と `/permissions/{id}`、パッケージも `group`/`permission` に分割（`audit.md:1365-1389`）。
- CORS 設定 → Vite プロキシで同一オリジンになるため削除（`audit.md:1085`）。
- 生SQLの列単位権限チェック → 解析負荷を理由に見送り、スキーマ単位（BR-QUERY-04）。6代目で再検討の余地あり。

---

## 5. 今回新たに分かったこと（両世代の記録に無いもの）

### 5.1 トランザクション境界の誤り

**(a) MM4: クエリ実行とマスタ更新の監査が記録されない【確認】**
`AuditLogService` は `@TransactionalEventListener(AFTER_COMMIT)` で受ける（`MM4-J/audit/AuditLogService.java:42`）。しかし `MasterDataService`（:171, :203）と `QueryExecutionService`（:279）はトランザクション外で発行しており、`fallbackExecution` 指定も無いためイベントは破棄される。
実データ: `MM4/backend/data/mastermeister.mv.db` の複製を読み取りで照会したところ、クエリ実行記録 25件に対し監査の `QUERY_EXECUTED` は 0件。`MASTER_DATA_BATCH_APPLIED` も 0件。E2E 用DBでもクエリ実行 2件に対し 0件。E2E は接続登録の監査しか検証していなかった。

**(b) MM4・MM5: ログイン失敗の記録とアカウントロックが巻き戻る【読解】**
どちらも `@Transactional` のメソッド内で失敗回数を保存し、直後に RuntimeException を投げる。`noRollbackFor` も別トランザクションも無いため、回数もロックもロールバックされる。
- MM4: `MM4-J/auth/AuthenticationService.java:85`、`LoginAttemptGuard.java`
- MM5: `MM5-J/useraccount/service/UserAccountServiceImpl.java:196`。監査 `LOGIN_FAILED` / `ACCOUNT_LOCKED` も同じく消える

**(c) MM4・MM5: リフレッシュトークン再利用検知時の一括失効も巻き戻る【読解】**
- MM4: `MM4-J/auth/RefreshTokenService.java:75`
- MM5: `MM5-J/platform/security/RefreshTokenService.java:69`（監査記録だけは Controller 側なので残る）

**(d) MM4: 失敗イベント全般**（スキーマ取込失敗、YAML拒否）も、発行後に例外でロールバックするため残らない【読解】。

いずれも単体テストが Mockito だけなので通ってしまう。6代目では「失敗時に確定させたい記録」を設計項目として明示し、実DBの結合テストで固定することを勧める。

### 5.2 要件文が消えた経路【確認】

| 当初要件 `MM4/.../initial-request.md` | MM4 `requirements.md` | テンプレート = MM5 入力 | MM5 の結果 |
|---|---|---|---|
| スキーマは「対象接続内で**ユーザがアクセス権限を持つ**スキーマの一覧から選択」(:165) | 「許可リスト方式で検証」(:207) | 同左 | 「取込済みスキーマ」と解釈（`unit6 .../business-rules.md` BR-8） |
| FROM/JOIN でテーブルとエイリアス、他タブは**アクセス可能なカラムを表示**、集計関数 | FR-5.2〜5.4 に残存 | **消失**（タブ名のみ） | テキスト欄8個 |
| ページングの有無を設定可能 | FR-7.6 | 消失 | ページングなし |
| 履歴の実行者は「全ユーザ／自分のみ」 | FR-8.3 | 「実行者」のみ | 全員に公開 |
| 履歴から実行・保存・ビルダーへ遷移 | FR-8.4 | 消失 | 遷移なし |

MM4 では UNIT-04/06 の設計中に当初要件へ立ち返って補えたが、MM5 は MM4 を参照しない前提だった。さらに、**設計レビューで所有者が決めたこと**（保存クエリの接続紐付け、DB種別によるポート自動入力、追加パラメータ、権限ツリーの列揃え、トップの機能カード等）はテンプレートに入らなかった。このうち既定ポート・追加パラメータ・列揃え・トップのカードは、MM5 の実装完了後の 8/23 に改めて直されている【確認: git log】。所有者の再指摘によるものと思われるが、この時期の発言は MM5 の audit.md に残っていない【推測】。
MM5 の設計文書には「カラム単位の権限も検証すべきか Functional Design で確認が必要」という申し送りがあったが（`MM5/aidlc-docs/inception/application-design/application-design.md` 末尾）、BR-8 で実質素通りになった。

**6代目への示唆**: 要件入力はテンプレートではなく、MM4 の `initial-request.md` と各ユニットの `functional-design/business-rules.md`（BR-* 群）を正本にする方がよい。

### 5.3 両世代に共通する弱点

- 未反映の編集があるままページ移動すると、現在ページの行だけが送信され、成功後に全編集が消える（MM4 `MasterDataRecordListPage.tsx`、MM5 `MasterDataScreen.tsx` の handleApply）【読解】。
- 同時編集の検知（楽観的ロック）が無い。要件にも言及なし。
- SQL文法エラーが「内部エラー」になり、利用者が直せない。

---

## 6. 所有者の好み・方針（発言は `MM4/aidlc-docs/audit.md` の行番号）

### UI
- 権限ツリーは列の位置・幅を揃え、行ホバーで色を変える（:1573）。
- 検索条件は**縦に並べ、項目名と入力欄を1行に**（:2618, :2627）。
- ビルダーは1項目1行、FROM と JOIN は同じタブ（:2266-2293）。
- 使えないメニュー・カードは表示しない（:2798, :2807）。トップは機能説明を兼ねたカード（:749）。
- 一覧には見出しを付ける（:1301）。DB種別を選んだら既定ポートを入れる（:1157）。
- 一般ユーザ向け機能は「接続選択 → 一覧 → 詳細」の画面遷移（:1870）。

### アーキテクチャ
- 成果物は**実行可能WAR**（:477, :2257）。`bootWar` 1回で画面込み（:2870）。
- 設定は `AppProperties` に集約し、コンストラクタで検証、DI で参照（:917）。
- パス・パッケージは機能名でなく管理対象の名前（:1365-1389）。冗長な階層を嫌う（:1781, :1879）。
- 単純な SPA 構成: `/api` 以外は公開し index.html に戻す（:917）、開発時は Vite プロキシで CORS 不要（:1085）。
- 名前は責務に合わせる（:1461 AccessControlService → PermissionService）。1画面の実装は1ファイルにまとめたい（:2324）。i18n も一か所（:1037）。
- 対象RDBMSは NamedParameterJdbcTemplate（:1653）。画面ごとの設定値は共有しない（:2717）。
- 自作ライブラリを使う（mustache、`make-you-chic-ui`）。

### 進め方
- 細かく日本語でコミット、記録もその都度コミット（:1493, :2369-2378）。
- 着手前に「推奨は？」、完了前に「確認すべき事項はありますか？」を毎回聞く。この問いから情報漏洩や設計矛盾が複数見つかっている（:2517, :2526）。
- 1件見つけたら他も点検（:2535）。依存・アクションは最新に（:1101 LTS、:2879）。
- E2E はブラウザで、まずローカル（:1798, :2983）。版数の不一致はリリース中断（:2852）。
- 既存コードのライセンス表記を新規ファイルにも（:3047）。
- MM4 ではユニットごとに実画面を触って具体的な指摘を重ねたが、MM5 の設計段階は「推奨の通りとする」がほとんどで（`MM5/aidlc-docs/audit.md`）、画面の修正コミットは実装後の 8/23〜24 に集中した。これが品質差の一因と見る【推測】。

---

## 7. 6代目での扱い（私見）

1. **土台は MM5**（招待制、論理削除、3値補助権限、カスタマイズ、相関ID、UIライブラリ）。
2. **安全性と SQL 周りは MM4 から移す**（A1〜A9）。ただし §2.6 と §2.4 の限界（`:param`、IS NULL、クオート漏れ、テーブル単位の権限）は直してから。
3. **両世代の共通不具合**（§5.1, §5.3）は、要件または受け入れ基準として最初に書く。
4. 所有者に確認したい点: トークン保管方式（MM4 の指示 対 MM5 の実装）、可観測性スタックの要否、生SQLの権限粒度、外部API（HIBP）利用の可否、履歴の公開範囲。
