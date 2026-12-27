# MasterMeister（初代, MM1）調査レポート — 6代目への掘り起こし

調査対象: `../MasterMeister`（236 commits, 2025-08-17〜2025-09-27）
比較基準: `../MasterMeister5`（MM5。要件 `reference/aidlc-requirements-input/` と実コード）

## 凡例

- 【確認】= コードまたは文書を直接読んで確かめた事実。【推測】= そこからの推論。アプリは一切起動・ビルドしていない（挙動の記述はすべてコード読みによる）。
- パスの略記
  - `MM1be/` = `../MasterMeister/backend/src/main/java/cherry/mastermeister/`
  - `MM1fe/` = `../MasterMeister/frontend/src/`
  - `MM1/` = `../MasterMeister/`
  - `MM5be/` = `../MasterMeister5/backend/src/main/java/cherry/mastermeister5/`
  - `MM5fe/` = `../MasterMeister5/frontend/src/`
  - `MM5/` = `../MasterMeister5/`

---

## 0. 結論（先に読むところ）

1. MM1 はバックエンドの堅さでは MM5 に及ばないが、**「データを見る・直す画面」の作り込みは MM5 より上**。フィルタUI、DBツリー、メタデータタブ、固定列、型別入力フォーム、言語切替は MM1 で実装済み、MM5 では未実装。
2. MM5 の要件にも設計書にもあるのに MM5 の画面に無いもの（フィルタビルダー、表示言語切替、入力ウィジェット）が、MM1 にはフィルタと言語切替の実物がある。6代目では「MM5 継承」と書くだけだと抜け落ちる。
3. MM1 の「SQL を解析して権限を強制する」構想は未完（部品だけ残り未使用）だが、**MM5 のクエリ実行にはテーブル/カラム権限の検査が無い**ため、論点として最も重い。
4. MM1 が踏んだ罠のうち、SPA リロードと StrictMode×リフレッシュトークンの2つは後の世代でも再発している（または再発し得る）。

---

## 1. 到達点

### 1.1 機能別の実態（コードで確認）

| 領域 | 状態 | 根拠 |
|---|---|---|
| 登録（メール先行2段階）→管理者承認→ログイン | 実装済み | `MM1be/service/UserRegistrationService.java`, `MM1be/controller/AdminController.java`, `MM1fe/pages/RegisterEmailPage.tsx` |
| ユーザ一覧・無効化・ロール変更・パスワード再設定 | 未着手（管理画面は承認待ち一覧のみ） | `MM1fe/pages/UserManagementPage.tsx`, `MM1fe/components/PendingUsersListView.tsx` |
| JWT＋リフレッシュ、プロアクティブ更新 | 実装済み（リフレッシュトークンは localStorage） | `MM1fe/services/tokenManager.ts`, `MM1fe/services/apiClient.ts` |
| 接続管理（CRUD・有効/無効・再テスト） | 実装済み。**接続パスワードは平文保存** | `MM1be/service/DatabaseService.java`（`setPassword` のみで暗号化なし）, `MM1be/entity/DatabaseConnectionEntity.java` |
| スキーマ取込・閲覧・取込履歴 | 実装済み | `MM1be/service/SchemaUpdateService.java`, `MM1fe/components/SchemaMetadataView.tsx`, `SchemaOperationHistoryView.tsx` |
| 権限の判定（CONNECTION/SCHEMA/TABLE/COLUMN × READ/WRITE/DELETE/ADMIN、期限付き） | 実装済み | `MM1be/service/PermissionService.java`, `MM1be/repository/UserPermissionRepository.java` |
| 権限の設定画面 | **一括付与とYAML入出力のみ**。カラム単位の設定や現在値の一覧は画面に無く、YAML でしか設定できない | `MM1fe/components/PermissionManagementView.tsx`（タブは bulkSetup / export / import の3つ） |
| 権限テンプレート | 途中（エンティティ・サービス・YAML往復のみ。適用機能・画面・専用APIなし） | `MM1be/service/PermissionTemplateService.java`（呼出元は `PermissionYamlService` だけ） |
| グループ権限 | 未着手（概念自体が無い） | — |
| データ閲覧（ツリー、フィルタ、複数列ソート、ページング、固定列、メタデータタブ） | 実装済み | `MM1fe/pages/DataAccessPage.tsx`, `MM1fe/components/DataTableView.tsx` 他 |
| レコード CUD | 実装済み（1件ずつモーダル。即時反映） | `MM1be/service/Record{Create,Update,Delete}Service.java`, `MM1fe/components/RecordEditModal.tsx` |
| 「作成・更新・削除を1トランザクションの単一APIで」 | **未達**。POST/PUT/`:delete` の3本に分かれ、対象DB側はトランザクション管理下に無い（§3-3） | `MM1be/controller/DataAccessController.java` |
| WHERE 手入力 | バックエンドのみ（画面は `customWhere: undefined` 固定） | `MM1be/service/QueryBuilderService.java`, `MM1fe/components/DataTableView.tsx:99` |
| クエリビルダー／保存／実行／履歴 | 未着手（要件のみ） | `MM1/REQUIREMENTS.md` §5〜8, `MM1/ROADMAP.md` Phase 6 |
| 監査ログ記録 | 途中。認証・データ更新・スキーマ取込は記録。**承認・接続変更・権限変更は記録されない**（`logAdminAction` に呼出元なし） | `MM1be/service/AuditLogService.java:110` |
| 監査ログ閲覧画面 | 未着手（Repository のメソッドだけ） | `MM1be/repository/AuditLogRepository.java` |
| i18n（ja/en）＋切替UI | 実装済み | `MM1fe/components/LanguageSelector.tsx`, `MM1fe/i18n/` |
| テスト | バックエンドのみ少数。フロントのテスト基盤なし（package.json に test スクリプトなし） | `MM1/backend/src/test/`, `MM1/frontend/package.json` |

### 1.2 自己申告とのずれ【確認】

- `ROADMAP.md` は Phase 5.1（レコード編集画面）を未着手としているが、実際は実装済み（`8cb1432`, `f6e752e`、`CLAUDE.md` は完了と記載）。ROADMAP の更新が 2025-09-08 で止まっている。
- `docs/MVP_USER_MANUAL.md` は実在しない画面を説明している（§4.1「ユーザを選びテーブル・カラムを選んで権限付与」、§4.2「テンプレートの活用」、§6.1「インデックス・外部キー関係の表示」、§3.1「保存前の接続テスト」）。
- 「監査ログが適切に記録される ✅」とあるが、管理操作は未記録（上表）。`docs/MVP_TEST_SECURITY.md` と `MVP_TEST_STABILITY.md` は全項目が未チェックで、ROADMAP 上も OPTIONAL のまま。

### 1.3 どこで・なぜ止まったか

- 【確認】機能追加は 2025-09-12（編集モーダル）まで。その後 9/13〜9/19 は認証トークン処理の作り直しに11コミット。9/21 に文書、9/27 に依存更新3件で終了。次の Phase 5.2（WHERE手入力・結果エクスポート）と Phase 6（クエリビルダー）には着手していない。
- 【確認】停止理由の記述はどこにも無い。MM2 の開始は 2026-07-05 で約9か月空いている。
- 【推測】MVP 完了で一区切りついた後、認証まわりの手直しに勢いを取られ、大物のクエリ機能に入る前に中断した。

---

## 2. 掘り起こすべきアイデア

価値は「6代目で採る価値」の私見。

### 2.1 価値: 高

#### A1. 型に応じた構造化フィルタUI（＋複数列ソート、ページサイズ選択）
- **内容**: 列ごとに「演算子＋値」を並べ、型で演算子を出し分ける（文字列=LIKE/NOT LIKE/IN/NOT IN、数値・日時=比較/BETWEEN、真偽=等号のみ、全型 IS NULL系）。入力は「保留」状態に溜め、**「フィルター適用」ボタンで一括反映**（DBクエリ頻度を抑えるため）。適用中の条件は `amount >= 100 ×` のような **SQL式のチップ**で表示し個別に外せる。列見出しクリックで ASC→DESC→解除、複数列可。件数/頁は 10/20/50/100。
- **MM1での状態**: 実装済み。`MM1fe/components/ColumnFilter.tsx`, `TableFilterBarView.tsx`, `DataTableView.tsx`, `MM1be/model/RecordReadCommand.java`（13演算子）, `MM1be/service/QueryBuilderService.java`。経緯は `e95de68`, `91aa6d5`。
- **MM5での状況**: **画面に無い**。`MM5fe/routes/admin/MasterDataScreen.tsx` は WHERE 句の Textarea だけで、API型にある `conditions` / `rawOrderByClause` を送っていない（`MM5fe/api/masterData.ts:73,77` で定義のみ）。バックエンドは9演算子（IN/BETWEEN/NOT LIKE なし: `MM5be/mastermaintenance/service/FilterOperator.java`）、ソートは単一列、ページサイズは50固定。設計書には「フィルタ条件UI…ビルダー」と明記（`MM5/aidlc-docs/construction/unit5-data-display/functional-design/frontend-components.md` §1）され、要件（02 §3）にもある。
- **価値**: 高。ペルソナは「SQLの知識がない業務担当者」（04 §2）なので、WHERE 手入力しか無い現状は要件の中心を外している。MM1 の弱点（AND のみ、全列を縦に並べるため列数が多いと長い、READ不可列のサーバ側検査なし）は直して採る。

#### A2. 接続＞スキーマ＞テーブルのツリーと2ペイン構成、テーブル検索
- **内容**: 左に開閉式ツリー、右に選択内容。DBノードは薄色（現在の文脈）、テーブルは濃色（操作対象）で選択階層を区別。管理者用スキーマ画面ではスキーマ名・テーブル名・**コメント**を対象にした即時検索とコメント表示付き一覧。
- **MM1**: 実装済み。`MM1fe/components/DatabaseTreeView.tsx`, `SchemaMetadataView.tsx`（検索）, `a3d272d`。小画面用スライドイン表示は構想のみ（`MM1/docs/DATA_ACCESS_REQUIREMENTS.md` §6）。
- **MM5**: ツリーなし。接続・テーブルとも平坦な `Select`（`MasterDataScreen.tsx`）。テーブルコメントは API で返すが画面は未使用。折りたたみツリーは権限画面だけにある（`PermissionScreen.tsx`）。
- **価値**: 高。テーブル数が増えると Select は実用にならない。検索はデータ閲覧側のツリーにも付けるべき（MM1 では管理画面のみ）。

#### A3. 任意SQL・手入力WHEREへの権限強制（SQL解析）
- **内容**: SQL から参照テーブル/カラムと操作種別を取り出し、権限と突き合わせて実行前に拒否する。
- **MM1**: 部品は実装済みだが**どこからも使われていない**。`MM1be/util/SqlPermissionFilter.java`。テスト3本は `@Disabled("SqlPermissionFilter tests excluded")`（`MM1/backend/src/test/java/cherry/mastermeister/integration/PermissionValidationIntegrationTest.java:111,140,168`）。正規表現ベースなのでサブクエリ・CTE・別名・`SELECT *` に対応できない。
- **MM5**: **検査なし**。`MM5be/query/service/QueryServiceImpl.java:169` はスキーマが取込済みか（`isSchemaAllowed` = 存在確認のみ、`ConnectionSchemaServiceImpl.java:435`）だけを見て、`AccessControlService` を参照しない。つまりログインユーザは、データ画面で READ=NONE の表・列も `SELECT` で読める。設計時に論点として申し送られていた（`MM5/aidlc-docs/inception/application-design/application-design.md` 留意事項1点目）が、Unit 6 の設計書を「権限/AccessControl」で検索しても結論の記述は見つからない。手入力 WHERE も同様に、サブクエリで権限外の値を推定できる余地がある。
- **価値**: 高（要判断事項として）。「クエリ機能は権限の対象外」と割り切るのか、強制するのかを要件で明示すべき。要件 02 §3 は WHERE 手入力を「権限に関係なく利用可能」とし、04 §1 は一般ユーザを「権限範囲内で…クエリ実行」としており、読みが割れる。強制するなら正規表現ではなく構文解析が必要、というのが MM1 からの示唆。

#### A4. 識別子のRDBMS別クォートと、WHERE に使う列名の検証
- **内容**: 表・列・スキーマ名を MySQL/MariaDB は `` ` ``、PostgreSQL/H2 は `"` で囲み、内部の引用符を二重化。更新・削除の条件列は「読み取り可能な実在列か」を検証してから使う。
- **MM1**: 実装済み。`MM1be/util/SqlEscapeUtil.java`, `RecordUpdateService.java:214`・`RecordDeleteService.java:196` の `validateWhereConditions`。MySQL で動かず後から入れた（`42cd92a`）。
- **MM5**: **クォートなし**。`MM5be/mastermaintenance/service/MasterMaintenanceServiceImpl.java:201,451` ほか、すべて素の連結。予約語名、日本語名、PostgreSQL の大文字混じり名、空白入りの名前で失敗する【推測: SQL仕様からの推論】。さらに **`primaryKeyValues` のキーが未検証のまま SQL に連結される**（検査は空かどうかだけ: 同 433, 442行 → 組立: 587行）。`columnValues` のキーは検証済み。更新・削除権限を持つ利用者が細工したキーを送ると条件式を改変できる可能性が高い【コード読み・未実行】。
- **価値**: 高。MM5 が初代より後退している点。

#### A5. カラムのメタデータを厚く持ち、画面と入力フォームに使う
- **内容**: 取込時に桁数・小数桁・**DEFAULT 値・自動採番**まで保持。データ画面に「データ／メタデータ」タブ。入力フォームは型別入力（数値/日付/時刻/日時/チェックボックス/長文は textarea）、`PK` `*` `AUTO` バッジ、DEFAULT を初期値に、自動採番は入力不可、必須チェック、カラムコメントを入力ヒントとして表示。
- **MM1**: 実装済み。`MM1be/service/SchemaUpdateService.java`（`readColumns`）, `MM1fe/components/RecordEditModal.tsx`, `TableMetadataView.tsx`。型名の部分一致判定には欠陥あり（§3-9）。
- **MM5**: 保持は型・NULL可否・PK・コメントのみ（`MM5/backend/src/main/resources/db/migration/V9__create_db_column.sql`、`COLUMN_DEF`/`IS_AUTOINCREMENT`/`COLUMN_SIZE` は未取得）。作成フォームは全列 `TextInput`。カスタマイズ定義の `inputWidget`/`selectOptionsJson` は API まで届くが**画面で使われていない**（`MM5fe` 内の参照は型定義とテストのみ）。構造を見る画面も無く、一般ユーザは型やコメントを確認できない。
- **価値**: 高。カスタマイズ定義（MM5 の [追加] 要件）の土台にもなる。

#### A6. 表示言語の切替UI
- **MM1**: 実装済み。ヘッダとログイン画面の選択ボックス、localStorage に保存（`MM1fe/components/LanguageSelector.tsx`, `0db0116`）。登録時に言語を受け取りメール文面にも使う（`UserEntity.preferredLanguage`、`MM1be/service/EmailService.java`）。
- **MM5**: 英語リソースはあるが**切り替える手段が無い**。`MM5fe/i18n/i18n.ts` は `lng: "ja"` 固定、`changeLanguage` の呼出しは履歴も含めてゼロ。要件は「内部DBにユーザごとに永続化」（`MM5/aidlc-docs/inception/requirements/requirements.md:83`）で、未達。
- **価値**: 高（小さい作業で要件未達を1つ解消）。方式は MM5 要件どおりDB保存がよく、MM1 からは「ログイン画面にも置く」「メール言語と連動」を採る。

#### A7. YAML インポートの事前検証（件数表示→確認→実行）
- **内容**: ファイル選択→「検証」（書式確認とユーザ数・権限数・テンプレート数の表示）→オプション選択→実行→結果（作成/更新/スキップ/警告/エラー）。エクスポート側には `export_info`（版・日時・実行者・説明）と `connection_info` を付与。
- **MM1**: 実装済み。`MM1be/controller/PermissionController.java` の `/validate`, `MM1be/controller/dto/PermissionExportData.java`, `MM1fe/components/PermissionManagementView.tsx`。
- **MM5**: **ファイルを選んだ瞬間に全置換インポートが走る**（`MM5fe/routes/admin/PermissionScreen.tsx:308` → `:233`）。確認も差分表示も無い。カスタマイズ定義も同じ作り（`CustomizationScreen.tsx:83`）。YAML に接続名も出力日時も入らない（`MM5be/accesscontrol/service/PermissionYamlDocument.java`）。
- **価値**: 高。全置換方式（MM5 要件）を維持するなら、なおさら事前確認が要る。重複時 SKIP/OVERWRITE/ERROR の3択（MM1）は、部分適用を招くので不要と考える。

#### A8. CSV/TSV の入出力
- **内容**: 現在のフィルタ条件に合う全件のダウンロード、ヘッダだけのテンプレート取得、アップロードによる作成・更新・削除。
- **MM1**: 構想のみ。`MM1/docs/DATA_ACCESS_REQUIREMENTS.md` §2「Bulk Operations」、`ROADMAP.md` 5.2「Result export functionality」。
- **MM5**: 無し（backend/frontend とも csv/tsv の語が無い）。MM2〜4 の md/java/tsx にも無い。
- **価値**: 高。所有者が仕様まで書いていながら、確認した範囲では5世代で一度も実現していない。まずエクスポート（閲覧画面・クエリ結果）、次に MM5 の「反映」（全件か無しか）に乗せたインポート、の順がよい。

#### A9. 「部品を選んで組み立てる」クエリビルダーと、履歴からの再利用
- **内容**: FROM/JOIN で表と別名を選ぶ→他タブに**選んだ表の・権限のある列**が並ぶ→SELECT/HAVING/ORDER BY で集計関数が使える。履歴画面からクエリ実行・保存・ビルダーへ遷移。
- **MM1**: 要件のみ（`MM1/REQUIREMENTS.md` §5, §8）。
- **MM5**: ビルダーは**句ごとの自由入力欄8個**で、表や列の選択肢は出ない（`MM5fe/routes/admin/QueryScreen.tsx` `builderField`, `queryBuilder.ts`）。逆解析は単純SELECT向けの正規表現。履歴は一覧だけで再実行・再編集への導線なし（`QueryHistoryScreen.tsx`）。実行者は数値ID表示で、実行者での絞込欄も画面に無い。
- **価値**: 高。要件文は初代から引き継がれているのに、実体が伴っていない代表例。SQLを知らない利用者向けという目的に直結する。

#### A10. トークン更新の単一化（single-flight）と期限前更新
- **内容**: 更新中なら同じ Promise を共有して多重呼出しを防ぐ。期限1分前に更新してから本体のAPIを呼ぶ（ログイン画面のちらつき対策）。
- **MM1**: 実装済み。`MM1fe/services/apiClient.ts`（`isRefreshing`/`refreshPromise`）, `f24a882`, `9a9bdb2`, `eed89f1`, `fb6d904`。
- **MM5**: `MM5fe/api/auth.ts` の `refresh()` は共有なし。一方サーバは再利用検知つきローテーション（`MM5be/platform/security/RefreshTokenService.java`）。並列リクエストが同時に401になると2本目が「使用済みトークンの再提示」と判定され、Cookie 消去＋401（`AuthController.java:95-99`）でログアウトし得る【推測・未再現】。`MasterDataScreen` は表選択時に records と metadata を並列取得し、`main.tsx` は StrictMode（開発時は初期 refresh が2回走る）なので条件は揃っている。
- **価値**: 高。Cookie 方式と再利用検知は MM5 を採り、クライアントに single-flight を足すのが正解と考える。

### 2.2 価値: 中

| # | アイデア | MM1の状態と根拠 | MM5の状況 | 私見 |
|---|---|---|---|---|
| B1 | **権限が無い操作は隠さず無効化し、理由をツールチップで示す** | 実装済み。`MM1fe/components/PermissionGuard.tsx` の `ConditionalPermission`。「非表示→無効化」へ意図して変更（`694a178`） | 作成・削除ボタンは非表示（`MasterDataScreen.tsx` の `canCreate &&` / `canDelete`） | 中〜高。所有者が一度選んだ方針。6代目で再確認したい |
| B2 | **READ 不可の列・表も構造だけは見せる**（値は「アクセス権限なし」） | 実装済み。`20e529d`, `ff8f63f`, `a9d1ce3`。理由は「DB管理ツールらしいメタデータ可視性」 | READ 不可の列・表は一切出ない（`MasterMaintenanceServiceImpl.java` `listTables`/`resolveVisibleColumns`）。要件 02 §3 も非表示と明記 | 中。MM5 と正反対の判断。業務担当者向けなら MM5、管理ツール志向なら MM1。要確認 |
| B3 | 操作列とPK列の固定表示＋横スクロール、見出しに型・NOT NULL を小さく表示 | 実装済み。`MM1fe/styles/pages/DataAccessPage.css:190-222`, `435e37a`。複合PKでは同じ `left` 値になり重なる【推測】 | `make-you-chic-ui` の Table は `overflow-x: auto` のみで固定列なし（列幅ドラッグはある） | 中〜高。UIライブラリ側に足す話 |
| B4 | **失敗したデータ操作も監査に残す**（失敗は別トランザクション `REQUIRES_NEW`）＋IP/User-Agent、SQL文（値なし）、所要時間 | 実装済み。`MM1be/service/AuditLogService.java`, `88ce795` | 成功した `RECORD_CHANGES_APPLIED` のみ（件数だけ）。権限拒否・制約違反・クエリ失敗のイベントなし（`MM5be/audit/AuditEventType.java`）。`PERMISSION_CHANGED` は対象者と接続だけで、何をどう変えたかが残らない（`AccessControlServiceImpl.java:602`）。IP は要件で明示的に対象外 | 中〜高。失敗の記録と変更内容の記録は採りたい |
| B5 | 接続一覧からの**再テスト**と、最終テスト日時・結果の保持表示 | 実装済み。`MM1be/service/DatabaseService.java` `testConnection`, `MM1fe/components/DatabaseListView.tsx` | 登録・更新時にだけ自動テスト（`ConnectionSchemaServiceImpl.java` `registerConnection`/`updateConnection`）。後から確かめる手段なし | 中。安い |
| B6 | **権限の一括付与**（接続/スキーマ/表 × 複数種別 × 複数ユーザ、書込系は警告つき確認） | 実装済み。`MM1/docs/BULK_PERMISSION_API_PROPOSAL.md`, `MM1be/service/PermissionBulkService.java`, `MM1fe/components/BulkPermissionConfirmModal.tsx`。動機は「初期設定の高いハードル」（`01bebfb`） | 無し。セル1つずつ即時保存（`PermissionScreen.tsx`）。グループとスキーマ単位設定で一部は代替可 | 中。グループがあるので「複数の表をまとめて選んで設定」程度で足りる。MM1 の名前カンマ区切り手入力は真似しない |
| B7 | 権限階層の最上位 **CONNECTION** | 実装済み。`MM1be/enums/PermissionScope.java`, `92711ea` | SCHEMA が最上位（`MM5be/accesscontrol/entity/ResourceLevel.java`） | 中。スキーマが多い接続で効く。階層が1段増える複雑さとの交換 |
| B8 | 権限の**有効期限・付与者・付与理由** | 判定・YAML往復・テストまで実装済み（画面なし）。`MM1be/entity/UserPermissionEntity.java`, `UserPermissionRepository.java:52` | 無し（`V13__create_permission_entry.sql`） | 中。一時的な更新権限を消し忘れない効果。10名規模では必須ではない |
| B9 | 削除前の**参照チェック**（どの表の何件から参照されているか） | 実装済み。`MM1be/service/RecordDeleteService.java` `checkReferentialIntegrity`（単一列FKのみ）。ただしメッセージは利用者に届かない（§3-7） | FK は取込済みだが権限画面のバッジにしか使わない。制約違反は汎用500（`GlobalExceptionHandler.java:101`） | 中。FK情報は「参照先の値を選ぶ入力」にも転用できる。まずはDBエラーを利用者向けに返すこと（§3-7）が先 |
| B10 | ログイン後に元の画面へ戻る／選択状態をURLに持つ | 途中。`ProtectedRoute` は `state.from` を渡すが `LoginPage` が無視し常に `/dashboard`。URL化は構想（`DATA_ACCESS_REQUIREMENTS.md`「bookmarkable/shareable」） | どちらも無し（`RequireAuth.tsx`, `LoginScreen.tsx:42`、`useSearchParams` 不使用） | 中。表を開いた状態を共有・リロードできる価値は大きい |
| B11 | スキーマ取込の履歴（成否・所要時間・件数・詳細、失敗のみ表示） | 実装済み。`MM1fe/components/SchemaOperationHistoryView.tsx`。失敗行は残らない可能性（§3-6） | 最終取込日時と監査イベントのみ | 低〜中。監査ログを接続で絞れれば代替可 |
| B12 | 一覧の上に総件数とクエリ実行時間を表示 | 実装済み。`DataTableView.tsx` | データ画面は総件数のみ。クエリ画面には時間表示あり | 低〜中 |

### 2.3 価値: 低、または採らない方がよいもの

- **`@RequirePermission` ＋ AOP**: 一度実装し、11日後に「過剰工学化解消」として削除（`c444461` → `862cf56`、約860行減）。カラム単位の判定は「拒否」ではなく「見える列を絞る」処理なので、注釈による入口判定と噛み合わなかった。MM5 のサービス層判定で十分。
- **READ/WRITE/DELETE/ADMIN × granted(true/false) モデル**: 「削除は全列に DELETE 権限が必要」など説明しにくく、拒否の意味も実装と文書で食い違った（§3-4）。MM5 の主権限3値＋補助権限の方が明快。
- **権限テンプレート**: 画面も適用機能も作られず終了。MM5 のグループで代替できる。
- **リフレッシュトークンの使用回数制限**（10回まで再利用可、`d0202e5`）: StrictMode 回避のための緩和策。MM5 の再利用検知を採る。
- **`TraceAspect`**（controller/service/repository の入出力を自動ログ、`MM1be/aspect/TraceAspect.java`）: MM5 に相当機能は無く、開発時には便利。ただし引数をそのまま出すため、`LoginRequest`（record なので toString に password を含む）が default プロファイルの TRACE で平文出力される【推測】。採るなら機微引数の除外が前提。
- **登録時のメール列挙対策・承認ワークフロー**: MM5 で招待制に変えて廃止済み。復活不要。
- **接続一覧のカード表示**（`a48a27a`）: 好みの範囲。MM5 は一覧表に統一済み。

### 2.4 MM1 と MM5 で判断が分かれている点（要件で決めるべき）

1. 管理者は全データを見られるか。MM1 は ADMIN に全権限を自動付与（`PermissionService.isUserAdmin`、`e05a3ac` で考慮漏れを修正）。MM5 は特別扱いなしで、管理者も自分に権限を付けないと何も見えない（`MM5/README.md`「一般ユーザ・管理者を問わず…権限のある」）。
2. READ 不可の構造を見せるか（B2）。
3. 権限が無い操作を隠すか無効化するか（B1）。
4. 編集方式。MM1 は1件ずつのモーダル（一覧と見比べられる・列が多くても入力しやすい、`DATA_ACCESS_REQUIREMENTS.md` の推奨理由）、MM5 はセル編集＋まとめて反映。反映のトランザクション性は MM5 が上なので、**「モーダルで編集し、保留変更に積む」併用**が両者の利点を取れる【私見】。

---

## 3. 失敗・教訓

1. **SPA のリロード/直リンク問題が3世代で繰り返された**。MM1 は `MM1be/controller/SpaController.java` にパスを手で列挙し、`/data` や `/admin/users` が漏れている（`SecurityConfig` の許可一覧も同様。実際に失敗した記録はなく、コード読みによる）。MM2 は最終コミット `865ee1d` で 500 を修正、MM5 は E2E で発見して `SpaFallbackController` を作成（`forward:` では StackOverflowError になった経緯もコメントに記載）。→ 6代目は最初から包括フォールバック＋実パッケージでの直アクセスE2Eを入れる。
2. **リフレッシュトークン×StrictMode×並列要求**。MM1 はローテーションを入れた後、開発時の二重実行で破綻し「Token Rotation廃止、使用回数ベース」に後退（`d0202e5`）、9月に責務分離と重複解消で再度9コミット（`924b6bf`〜`fb6d904`）。冪等でないAPIは `useRef` で一度だけ実行する知見も残る（`4f807aa`）。→ サーバの再利用検知とクライアントの single-flight は必ず組で設計する（A10）。
   - 付随して見つけた MM5 側の懸念【コード読み・未実行】: `RefreshTokenService.rotate()` は同一トランザクション内で `revokeFamily` した直後に RuntimeException を投げるため、**ファミリ失効がロールバックされる**はず（`noRollbackFor` 指定なし、呼出元 `AuthController` に外側のトランザクションなし）。テストは mock の `verify` なので検出できない（`RefreshTokenServiceTest.java:78`）。
3. **`@Transactional` は対象DBに効かない**。MM1 は CRUD サービスに `@Transactional` を付け「transaction management ✅」としたが、対象は内部DBの JPA だけで、対象DBは自動コミット。監査記録に失敗しても更新は残る。MM5 は JDBC 接続を明示的に commit/rollback して解決済み → MM5 方式を継承。
4. **権限判定は短期間に何度も作り直された**。`PermissionAuthService`→統合（`414c841`）、COLUMN 権限を無視する不具合（`c43c83c`）、`PermissionUtils` 廃止（`1a0d4fd`）、注釈廃止（`862cf56`）、管理者考慮漏れ（`e05a3ac`）、READ 判定が全列必須になっていた不具合（`bed111a`）。残った不整合【確認】: 文書は「どのレベルでも granted:false なら拒否」（`MM1/docs/PERMISSION_INTEGRATION_TESTS.md`）だが、実装は TABLE の拒否を無視して SCHEMA/CONNECTION の許可に落ちる（`PermissionService.checkDirectTablePermissions` の `.filter(getGranted)`）。→ 判定規則は表で先に固定し、性質テストで守る（MM5 の方針を継続）。
5. **階層権限のキャッシュを注釈で個別削除するのは無理**。`@CacheEvict` のキーが「ユーザ:接続:スキーマ:表」の完全一致なので、上位階層の変更では消えない。一括付与と YAML の上書き・全削除には削除処理自体が無く、5分のTTL頼み（`PermissionService.java:67`, `CacheConfig.java`, `4f89a86`）。MM5 の「ユーザ/グループ/接続単位の明示的無効化」が正しい。
6. **失敗履歴が失敗で消える**。スキーマ取込の失敗ログを同じトランザクションで保存してから例外を投げ直すため、ロールバックで失われる（`SchemaUpdateService.executeWithLogging`）。監査側は `REQUIRES_NEW` なので残る【コード読み】。画面の「失敗のみ表示」は機能しない可能性が高い。
7. **エラーの中身が利用者に届かない（MM1・MM5 共通）**。MM1 は参照整合性違反の丁寧な文言を作りながら `GlobalExceptionHandler` に受け口が無く「An unexpected error occurred」になり、画面側も axios の文言を出す。MM5 も対象DB由来の例外（一意制約、NOT NULL、FK、WHERE の構文誤り）は汎用500。→ 対象DBのエラーを分類し、行・列つきで返す仕様を要件に入れる。
8. **権限外の列を黙って捨てる**。更新時、書込不可の列は警告ログだけで無視され「更新しました」と表示される（`RecordUpdateService.filterWritableUpdateData`）。しかも編集モーダルは `canWrite` を見ず全列を入力可能にしている（`RecordEditModal.tsx`。`DATA_ACCESS_REQUIREMENTS.md`「Form Permission Control」は未実装）。MM5 は拒否するので MM5 方式がよい。
9. **型名の部分一致判定は危険**。`includes('date')` を先に見るため MySQL の `DATETIME` が日付入力になり時刻を失う（`RecordEditModal.tsx` `getInputType`、`ColumnFilter.tsx` も同様）。MM5 も `DATE`/`TIME` を含む型を一律 DATE にしている（`MasterMaintenanceServiceImpl.defaultWidgetFor`）。→ JDBC 型コードで判定し、日時/時刻のウィジェットを分ける。
10. **識別子の種類が混ざると監査が壊れる**。ユーザ識別を username→email＋UUID に段階変更した際、`AuditLogService.getCurrentUsername` だけが UUID 前提で残り、実際の認証名は email なので、データ操作の監査が全件 `unknown-user` になる【コード読み】（`AuditLogService.java` 末尾, `CustomUserDetails.getUsername`, `4b34645`/`b6f6f24`）。→ 利用者識別子は最初に1つに決め、監査の「誰が」を E2E で確認する。
11. **命名・型の作り直しが多い**。Entity/Model/DTO 分離、`*Result`→`*Response`、サービス名簡潔化、`database-connections`→`databases` など、8/22〜9/7 に改名系が多数。規約は最初に決めれば防げた。最終形は §4。
12. **「完了 ✅」の自己申告は当てにならない**（§1.2）。手作業E2Eは正常系のみで、異常系・セキュリティ・監査は未実施のまま「Production Ready」と書かれた。→ 完了条件を実行可能なテストで定義する。
13. **表を切り替えたときの未反映編集**【コード読み】。MM1 は切替時に一覧が作り直され条件が消える。MM5 は表・接続を替えても WHERE・ソート・ページ・未反映編集・削除予定を消さない（`MasterDataScreen.tsx` の `onChange={setSelectedTableKey}` に初期化なし）ため、同じ主キー値を持つ別の表に前の編集が重なり得る。設計書は「破棄前に確認ダイアログ」としていた。→ 6代目で仕様化する。
14. **初期値の危うさ**。`admin@example.com / password` 固定、接続パスワード平文、`actuator/**` を無認証公開し `env` を含む（`application.properties`, `SecurityConfig.java`）。MM5 で解消済み。後戻りさせない確認項目として残す。

---

## 4. 所有者の好み・方針（記述から読めるもの）

根拠: `MM1/CLAUDE.md`「Code Organization Principles」、`MM1/REQUIREMENTS.md`、コミット記録。

- **層の責務を import 規則で縛る**: Controller は DTO と Model のみ、Service は Model と Entity のみ（DTO 禁止）、Repository は Entity のみ。enum は専用パッケージで共有（`3ba3801`, `843115a`）。フロントも API 型は Service 層に閉じ込め、画面へは変換後の型だけ渡す（`5d588a6`）。
- **命名は短く・役割で揃える**: `XxxEntity` / `Xxx` / `XxxRequest`・`XxxResponse`（`53b88fa`）。画面部品は `*Page` / `*View` / `*Modal`、最小部品は接尾辞なし（`b7d6c7d`）。用途が変われば改名を厭わない。
- **過剰な仕組みを嫌う**: 使われない抽象化は大きくても消す（`862cf56`, `b76f306`）。Controller は薄い転送層。`ResponseEntity` は必要時のみ、例外は `GlobalExceptionHandler` に集約（`4233428`）。
- **Lombok 不使用**（`a367645` で削除）。record、switch 式、コンストラクタ注入、`@Nullable/@Nonnull`、テキストブロックなど標準Javaの新機能を使う。
- **React**: アロー関数に統一（`9cd12c5`）、Context/Provider/Hook は1ファイル、StrictMode は有効のまま対処、`window.confirm` は使わず自前ダイアログ（`28b033f`）。
- **見た目**: 絵文字ではなくアイコンライブラリ（`a48a27a`, `638a00b`）、CSS変数と4px刻みの余白、インラインスタイル禁止、画面間の統一（カード・表・縞模様）に細かくこだわる。UIライブラリに頼らず素のCSS → この志向が後の `make-you-chic-ui` につながったと見られる【推測】。
- **i18n は日英同時**に、機能追加と一緒に入れる。
- **不要な個人情報は持たない**（`d79f7ac`「データ最小化の原則」で氏名を廃止、識別はメールのみ）。MM5 では氏名が登録時の必須項目として復活している（`MM5be/useraccount/controller/dto/RegisterRequest.java`）ので、6代目での要否は確認の価値がある。
- **構成**: Spring Boot＋React＋Vite、内部DBは H2、12-factor、実行可能WAR、フロントのビルドは必要時だけ組み込む（`-Pfrontend`）。設定値は独自プレフィクスで外出し。依存は常に最新へ更新。Apache License ヘッダを全ファイルに付与。
- **進め方**: MVP 優先で上流（ユーザ管理→接続→権限→表示）から。コミットは日本語、「見出し＋箇条書き」。テストは `@BeforeEach` で手動インスタンス化（`b7d5683`）。
- **権限の思想**: 許可リスト方式（`c43c83c`「ホワイトリスト方式」）。画面で予防し、サーバの拒否は例外的事態とみなす（`DATA_ACCESS_REQUIREMENTS.md` §7）。

---

## 5. 6代目の要件に書き足す候補（まとめ）

| 優先 | 書き足す内容 | 出所 |
|---|---|---|
| 高 | フィルタは型別の構造化UIを必須とし、WHERE 手入力は補助とする。演算子に IN/BETWEEN/NOT LIKE を含める | A1 |
| 高 | クエリ実行と手入力句に、テーブル/カラム権限を適用するか否かを明記する | A3 |
| 高 | 識別子は必ずRDBMS別にクォートし、要求由来の列名は主キー列を含めすべて検証する | A4 |
| 高 | 取込メタデータに桁数・DEFAULT・自動採番を含め、入力フォームと構造表示に使う | A5 |
| 高 | 全置換インポートは「検証→差分/件数の確認→実行」の手順とする | A7 |
| 高 | 表示言語の切替UIを受け入れ条件に含める | A6 |
| 高 | クエリビルダーは「表と列を選択肢から選べること」を受け入れ条件に含める。履歴から再利用できること | A9 |
| 高 | トークン更新は同時に1本。並列要求とリロードで再利用検知が誤作動しないこと | A10 |
| 高 | 対象DBのエラーを分類して行・列つきで利用者に返す | 教訓7 |
| 高 | CSV/TSV エクスポート（絞込条件どおり全件）、続いてインポート | A8 |
| 中 | 失敗・拒否も監査対象とし、権限変更は変更前後を残す | B4 |
| 中 | 管理者の扱い、READ不可構造の可視性、権限不足ボタンの見せ方を決める | §2.4 |
| 中 | 表・接続の切替時の未反映変更の扱いを決める | 教訓13 |
