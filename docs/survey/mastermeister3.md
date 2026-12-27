# MasterMeister3 掘り起こしレポート（基準: MasterMeister5）

- 調査方法: 読み取りのみ。ビルド・テスト・アプリ起動はしていない。MM5 の挙動に関する記述はすべてコード読解による（実行確認なし）。
- パス略記
  - `MM3/` = `../MasterMeister3/`
  - `MM3-J/` = `MM3/backend/src/main/java/cherry/mastermeister/`
  - `MM3-D/` = `MM3/aidlc-docs/`
  - `MM5/` = `../MasterMeister5/`
  - `MM5-J/` = `MM5/backend/src/main/java/cherry/mastermeister5/`
  - `MM5-F/` = `MM5/frontend/src/`
- 表記: 【事実】= ファイルで確認済み / 【推測】= 状況からの解釈 / 【私見】= 6代目への評価

---

## 1. 到達点

### 1.1 ユニット別

| ユニット | 状態 | 確認した根拠 |
|---|---|---|
| ① foundation | 実装済・承認済 | `MM3/settings.gradle.kts`, `MM3/backend/build.gradle.kts`, `MM3/devenv/compose.yaml`, `MM3-D/construction/unit-01-foundation/code/code-summary.md` |
| ② design-system | 実装済・モック承認済 | `MM3/frontend/src/design-system/`（27部品）, `MM3/frontend/src/mock/`（カタログ + 代表画面4系統）, `MM3-D/construction/unit-02-design-system/` |
| ③ auth-user-audit | 実装済・承認済（自己登録+承認、JWT、ロックアウト、監査基盤、アラートメール、言語/テーマのサーバ保存） | `MM3-J/auth`, `user`, `audit`, `common/mail` |
| ④ connection-permission | 実装済・**承認待ち** + レビュー指摘1件が未コミット | `MM3-J/connection`, `metadata`, `permission`, `common/dialect`、`MM3-D/construction/unit-04-connection-permission/code/code-summary.md` |
| ⑤ record-maintenance | **未着手**（ストーリー US-020〜027/044、アプリ設計、画面モックのみ） | `MM3-J` に `record` パッケージなし |
| ⑥ query | **未着手**（US-028〜041/046、アプリ設計、画面モックのみ） | `MM3-J` に `query` パッケージなし |

- テスト数は code-summary の記載でバックエンド315件・フロント48件（うち mustache エンジン 197件）。④の実機フローは38項目OKの記載。今回再実行はしていない。
- 実効権限は「解決できる」ところまでで、それを使う画面は無い。業務ユーザが使える機能は一つも完成していない。

### 1.2 未コミット変更の中身と意図

【事実】
- 発端は所有者の最後のレビュー指摘「**Spring Cacheを使うんじゃなかったっけ？**」（`MM3-D/audit.md` 1187行〜）。
- 設計（`MM3-D/inception/application-design/services.md` §2.3、`application-design.md` §3 D-21行）では Spring Cache 抽象（`@Cacheable` + Caffeine、対象メソッドは複数）と確定していたのに、実装が Caffeine を直接使っていた。
- 変更内容:
  - `backend/build.gradle.kts`: `spring-boot-starter-cache` 追加
  - `common/config/CacheConfig.java` 新規: `@EnableCaching` + `CaffeineCacheManager`（キャッシュ名は固定せず動的生成、サイズ上限 + TTL 共通設定）
  - `permission/EffectivePermissionResolver.java`: `resolve` を `@Cacheable(sync = true)` 化、`invalidateAll` は `CacheManager` から `clear()`
  - `audit.md`: 上記指摘の記録
- audit.md は「nfr-design-patterns.md の記載も追随修正」「テスト再実行してコミット」と書いているが、
  - `nfr-design-patterns.md` は未変更（git status に出ない。最終更新 07-20 00:00。§3 は「Resolver 内に Caffeine キャッシュ」のまま）
  - `backend/build/classes` に `CacheConfig` が無く、テスト結果の最終時刻は 05:11 = 変更（05:19〜05:20）より前
  → **この変更はコンパイルもテストも確認されていない**。

### 1.3 どこで・なぜ止まったか

【事実】
- 最終コミット a77775f = 2026-07-20 05:17:42。最後のソース変更 = 05:20:30。
- **MasterMeister4 の Initial commit = 2026-07-20 05:01:19**。MM3 がユニット④ Step 5〜6 を実行している最中に、既に次世代のリポジトリが作られている。MM4 の本格開始は同日 10:00。
- MM3/MM4/MM5 のドキュメントに「MM3 をやめた理由」の記述は見つからなかった（MM4・MM5 の .md に "MasterMeister3" の文字列なし）。

【推測】
- 技術的な行き詰まりや失敗ではなく、進め方を変えてやり直す判断が先にあり、MM3 は指摘対応の途中で放棄された。残っているアイデアは「失敗して捨てた」ものではなく「世代交代で置き去り」になったものとみてよい。
- 対象外としたもの: `~/.claude/projects/-Users-agawa-Documents-project-git-MasterMeister3` に MM3 のセッション記録フォルダが存在する。担当リポジトリの外なので中は見ていない。停止理由をさらに詰めるならここか所有者本人に聞くのが確実。

---

## 2. 掘り起こすべきアイデア

価値「高」から順に並べる。各項目の「MM5での状況」はコードを検索して確認した。

### A. 高

#### A-1. 監査記録を主処理と別トランザクションにし、失敗も必ず残す（D-20）
- **内容**: 全機能が `AuditEventPublisher` でイベントを発行 → 同期 `@EventListener` → `REQUIRES_NEW` で保存。主処理がロールバックしても記録が残る。監査側の失敗は主処理に波及させない。結果（SUCCESS/FAILURE）を必須項目に持つ。
- **MM3**: 実装済。例外注入テストあり。
  `MM3-J/audit/AuditLogListener.java`, `AuditLogService.java`, `AuditEvent.java`、`MM3/backend/src/test/java/cherry/mastermeister/audit/AuditIndependenceTest.java`
- **所有者の発言**: 「監査ログの記録は主処理とは別トランザクションとします(監査ログの性質上、処理失敗(例外発生)も含めて記録に残すべき)」（audit.md 221行）
- **MM5**: 逆の設計。`MM5-J/audit/AuditLogServiceImpl.java` の `recordEvent` は通常の `@Transactional`（呼び出し元に参加）。設計書も「同一トランザクション内で」（`MM5/aidlc-docs/inception/application-design/component-dependency.md` 31-32行）。`audit_event` テーブルに結果ステータス列・接続ID列が無い（`V5__create_audit_event.sql`）。MM5 要件 5章は「対象接続ID、対象リソース、結果ステータス」を記録項目に挙げており、列としては未充足。
- **MM5 で起きるとみられる実害**（コード読解。実行未確認）:
  - `UserAccountServiceImpl.authenticate` は `@Transactional` のまま失敗時に `UserAccountException`（RuntimeException）を投げる。Spring 既定ではロールバックされるため、**LOGIN_FAILED の監査行・失敗回数の加算・ロック設定がすべて消える**はず。`noRollbackFor` 等の指定は全体に無い。テストはモックなので検出されない（`UserAccountServiceImplTest.java`）。
  - 同じ形で `RefreshTokenService.rotate` は再利用検知時にファミリ失効を行った直後に RuntimeException を投げる。**一括失効が巻き戻る**はず。
  - スキーマ取込の接続失敗、YAML インポート拒否、クエリ実行エラー、一括反映の失敗は記録されない。
- **6代目**: **高**。監査の目的（異変に気づく・証跡）に直結し、所有者が明示した方針。MM5 の要件文にも「別トランザクション・失敗も記録」が書かれておらず、書かないと再び落ちる。
- **採る際の注意（MM3 の弱点）**: SUCCESS イベントを**コミット前**に別トランザクションで確定させている（例 `SchemaImportService.importSchema`）。その後コミットが失敗すると「成功」の記録だけ残る。成功はコミット後、失敗は即時、という使い分けが必要【私見】。また取込時の DB 保存失敗（接続以外の実行時例外）では FAILURE が発行されない。

#### A-2. クエリ実行・一覧の対象を「自分に権限があるスキーマ」に限定する（US-036 / D-16）
- **内容**: スキーマ候補も実行時検証も「実効権限で READ 以上のテーブルまたはカラムが1つ以上あるスキーマ」に限る。カラム単位までは検証しない（文書化されたリスク受容）。
- **MM3**: 判定基準まで合意済・未実装。`MM3-D/inception/requirements/requirements.md` D-16、`stories.md` US-036、判定基準は `audit.md` 230行（観点4）。
- **MM5**: 許可リスト = 「取込済みスキーマの一覧」であり、**ユーザの権限を一切見ていない**。`MM5-J/query/service/QueryServiceImpl.java` の `executeQuery` は `isSchemaAllowed(connectionId, schemaName)` のみ。`query` パッケージは `accesscontrol` を import していない。さらに `ConnectionViewController` の `GET /api/connections` と `/api/connections/{id}/schema` は、ログイン済みなら誰にでも全接続・全スキーマ・全テーブル・全カラム名を返す。設計時に「Functional Design で確認が必要」と申し送られた（`MM5/aidlc-docs/inception/application-design/application-design.md` 84-87行）が、Unit 6 の業務ルール・プランに権限の検討が見当たらない。
- **6代目**: **高**。権限を何も持たない一般ユーザが、接続を選んで任意の SELECT を実行できる状態。階層権限モデルの意味が失われる。MM5 の要件文は「許可リスト方式で検証」としか書いておらず、「誰の許可リストか」が抜けたのが原因とみられる。

#### A-3. 接続パスワードの「鍵ID付き複数鍵」暗号化と段階的ローテーション（H-03）
- **内容**: 保存形式 `v1:{keyId}:{IV}:{暗号文}`。暗号化は常に active 鍵、復号は保存された keyId の鍵。旧鍵を残したまま新鍵に切替でき、接続を保存し直すと新鍵に移る。旧鍵を早く消した場合は汎用500ではなく `CREDENTIAL_DECRYPT_FAILED` を返し、復旧はパスワード再入力。鍵は Base64 で正確に32バイトを要求し、不備なら起動失敗。
- **MM3**: 実装済・テストあり。`MM3-J/connection/CredentialEncryptor.java`, `common/config/AppProperties.java`（Credential）、手順は `MM3-D/construction/unit-04-connection-permission/functional-design/domain-entities.md` §3。一括再暗号化の操作は将来スコープのまま。
- **MM5**: 単一鍵・版数なし・鍵IDなし（`MM5-J/platform/security/ConnectionSecretCipher.java`, `ConnectionSecretProperties.java`）。鍵を替えると全接続が復号不能。環境変数の文字列を UTF-8 バイト化して先頭32バイトに切り詰めるので、33文字目以降は黙って捨てられ、openssl の Base64 文字列をそのまま入れると鍵の強度も落ちる。復号失敗は `IllegalStateException` → 500。
- **6代目**: **高**。保存形式の問題なので後付けだと移行が要る。実装は約90行で小さい。

#### A-4. レコード編集画面の「保留中の変更」表現（モック承認済）
- **内容**:
  - セル状態: 編集済み = 淡い青背景、エラー = 淡い赤背景 + ツールチップ
  - 行状態: 新規行・削除予定行を行の背景で区別
  - 列見出しに実効権限（READ/UPDATE）と主キーのマーク
  - 変更があるときだけ出る反映バー「追加 n / 更新 n / 削除 n」+ 破棄 + 反映 → オールオアナッシングを説明する確認ダイアログ
  - 失敗時は該当エラーセルへ誘導（仕様のみ）
- **MM3**: 画面モックと Table 部品は実装済（所有者のモック承認ゲートを通過）、本画面は未着手。
  `MM3/frontend/src/mock/pages/screens/RecordEditMock.tsx`, `MM3/frontend/src/design-system/components/Table.tsx`（`cellStates` / `rowStates`）、`MM3-D/construction/unit-02-design-system/functional-design/screen-specs.md` §3
- **MM5**: `MM5-F/routes/admin/MasterDataScreen.tsx`
  - 編集済みセル・削除予定行の見た目の区別なし（削除ボタンの文言が変わるだけ）
  - **追加した新規行が一覧に表示されない**（`newRows` は state にのみ保持され `displayRows` に含まれない）
  - 変更件数の表示なし、反映前の確認なし
  - ページを移ると前ページの編集は `recordPage.rows.find` で見つからず `continue` され、**反映されないまま破棄される**
  - `make-you-chic-ui` の Table に `cellStates`/`rowStates`/`loading`/空表示が無い（`MM5/libs/make-you-chic-ui/packages/make-you-chic-ui/src/components/Table/Table.tsx`）
- **6代目**: **高**。中核画面の使い勝手と誤操作防止に直結。所有者が一度目で見て承認した絵がある。ライブラリ側の Table 拡張が必要になる点は要計画。

#### A-5. エラーを「どこが・なぜ」の一覧で返す
- **内容**: YAML インポートの検証を途中で止めず全件調べ、`{path: "users[0].main[2]", reason: "YAML_DUPLICATE_ENTRY"}` の一覧で返し、画面に一覧表示する。入力検証も `invalid-params` で項目別に返す。適用は全体拒否のまま。一括反映も `ValidationResult` で全件事前検証する設計（⑤・未実装）。
- **MM3**: YAML は実装済（`MM3-J/permission/PermissionYamlService.java`, `PermissionController.java`, `MM3/frontend/src/features/admin/permissions/PermissionPage.tsx`, `frontend/src/app/apiClient.ts`）。一括反映は設計のみ（`MM3-D/inception/application-design/component-methods.md` record、`services.md` §2.1）。
- **MM5**: 最初の1件で例外。位置情報なし（`AccessControlServiceImpl.importPermissions`）。一括反映も `MASTER_DATA_VALIDATION_FAILED` だけで行・列・規則が不明（`MasterMaintenanceException.java`）。`ErrorResponse` は `errorCode/message/correlationId` のみ、入力検証は「VALIDATION_ERROR」一語（`GlobalExceptionHandler.handleValidation`）。
- **6代目**: **高**。オールオアナッシングと組み合わせると、どの行が悪いか分からないのは致命的に使いにくい。A-4 のエラーセル表示の前提でもある。

#### A-6. 実エンジン3種の結合テスト（Testcontainers）
- **内容**: MySQL 8.4 / MariaDB 11.8 / PostgreSQL 18 の使い捨てコンテナで「接続テスト（誤パスワード分類含む）」「スキーマ取込（表・ビュー・主キー）」の2シナリオ × 3 = 6テスト。共通の抽象基底 + 方言ごとの薄いサブクラス。Docker が無ければ自動スキップ、colima のソケットも自動検出。方言に依存しない部分は H2 で網羅する割り切り。
- **MM3**: 実装済。`MM3/backend/src/test/java/cherry/mastermeister/testinfra/TargetRdbmsConnectionImportTestBase.java` ほか、`MM3/backend/build.gradle.kts`（colima 対応）
- **MM5**: Testcontainers 依存・使用とも無し（backend の全検索で該当なし）。実エンジンの確認は devenv の手動と Playwright E2E 1本（`MM5/e2e/tests/main-journey.spec.ts`）。MM5 では統合テスト不足で見逃しが実際に出ている（`ConnectionViewController` と `MM5/backend/build.gradle.kts` の Flyway のコメントに経緯が記載）。
- **6代目**: **高**。4種の RDBMS 対応が製品の売り。レコード一覧の SQL・一括反映・スキーマ切替にも同じ基底を広げる価値がある。

### B. 高〜中

#### B-1. 保存前に接続テストができる（未保存のフォーム値で実行）
- **内容**: 接続の保存とは独立した「接続テスト」。新規登録前でも可。編集時にパスワード空欄なら保存済みの資格情報で補完。結果は `AUTH_FAILED / TIMEOUT / CONNECT_FAILED` に分類し監査にも残す。プールを使わない単発接続。
- **所有者の発言**: 「保存前に試したい」（audit.md 1013行。当初設計は「保存済みにのみ」で差し戻し）
- **MM3**: 実装済。`MM3-J/connection/ConnectionService.java`（`test`/`probe`）, `MM3/frontend/src/features/admin/connections/ConnectionEditPage.tsx`
- **MM5**: 単独のテスト操作なし。登録・更新の中で必ず接続確認が走り、**失敗すると保存できない**（`ConnectionSchemaServiceImpl.registerConnection/updateConnection`）。対象 DB の停止中は設定変更ができない。
- **6代目**: **高**（所有者の明示要望、実装小）。

#### B-2. 孤児権限エントリの保持 + 画面での可視化・明示削除
- **内容**: 再取込でテーブルやカラムが消えても権限エントリは残す（一時的な退避・再作成で設定が消えない）。解決対象は取込済みメタデータとの交差だけなので無害。権限画面の「対象なし」欄に警告バッジ付きで一覧し、管理者が個別に削除できる。
- **MM3**: 実装済。`MM3-D/construction/plans/unit-04-connection-permission-functional-design-plan.md` Q2、`MM3-J/permission/PermissionService.java`, `PermissionController.java`（`orphan` フラグ）, `PermissionPage.tsx`
- **MM5**: **保持する方針は同じ**（`MM5/aidlc-docs/construction/unit4-access-control/functional-design/business-rules.md` BR-8）。しかし見えない・消せない。`PermissionScreen.tsx` は取込済みツリーの行にしかエントリを表示しない。YAML 経由でしか存在に気づけず、同名テーブルが再作成されると古い権限が復活する。
- **6代目**: **中〜高**。「見えない権限」を無くす効果が大きく、追加分は一覧と削除だけ。

#### B-3. 権限キャッシュをイベントで無効化し、パッケージ循環を断つ
- **内容**: `connection`/`metadata` は `common.event.PermissionCacheInvalidated` を発行するだけ。`permission` 側が受けて破棄。依存は `permission → metadata → connection → common` の一方向。
- **MM3**: 実装済。`MM3-J/common/event/PermissionCacheInvalidated.java`, `EffectivePermissionResolver.onCacheInvalidated`
- **MM5**: `connectionschema → accesscontrol`（`ConnectionSchemaServiceImpl` が `PermissionCacheService` を import）と `accesscontrol → connectionschema`（メタデータのリポジトリ）が**相互参照**。皮肉にもカスタマイズ定義の掃除だけは循環回避のためイベント化済み（`SchemaImportedEvent`）。
- **6代目**: **中〜高**。所有者が観点として明示した「参照関係が循環していないか」に該当。

#### B-4. キャッシュの粒度と安全策（接続単位の解決結果 + 全破棄 + 防御的TTL、Spring Cache 抽象）
- **内容**: `(userId, connectionId)` をキーに接続内の全カラムの実効権限を一括解決して保持。変更時は選択せず全破棄（消し忘れを構造的に防ぐ）。万一の漏れに備え TTL 10分を併用。`@Cacheable` で、対象メソッドは複数に広げる想定（メタデータ参照系など）。
- **MM3**: 解決・TTL・全破棄は実装済（コミット済）、Spring Cache 化は未コミット・未検証。`EffectivePermissionResolver.java`, `CacheConfig.java`、`nfr-requirements.md` NFR-U4-03/06（N+1 禁止、各1クエリ）
- **MM5**: キーはカラム単位（`CacheKey` = ユーザ×接続×階層×スキーマ×表×列）、上限10,000件、**TTL なし**（`PermissionCacheServiceImpl.java`）。`resolveEffectivePermissionsForTable` はキャッシュを見る前に毎回エントリを DB から読む。`listTables` は表ごとに繰り返す（`MasterMaintenanceServiceImpl.listTables`）。カラム数の多い接続では上限にすぐ達する。
- **所有者の発言**: 「キャッシュ無効化の粒度が全体なのはOKで、キャッシュする対象(@Cacheableをつけるメソッド)は複数になると考えています」（audit.md 357行）
- **6代目**: **中〜高**。一覧系が単純・高速になる。両世代ともコミット前に破棄しているため、破棄直後に別スレッドが古い値を再格納する隙がある。コミット後の破棄にするのが望ましい【私見】。

#### B-5. 監査の中身を充実: 権限変更は「何を何に」まで、表示時に言語解決（H-07）
- **内容**: `PERMISSION_SET` / `PERMISSION_REMOVED` を分け、detail に対象範囲（`sales.customers.name`）と値を記録。グループ改名は旧名・新名。記録はコード・数値・IDのみとし、表示文言は画面側で UI 言語に変換。
- **MM3**: 記録側は実装済（`MM3-J/audit/AuditEvents.java`, `business-rules.md` ④ §7）。閲覧画面は未着手。
- **MM5**: `PERMISSION_CHANGED` の詳細は対象者と接続IDのみで、**どの表の何をどう変えたか分からない**（`AccessControlServiceImpl.recordPermissionChanged`）。画面はイベント種別のコードと数値のユーザIDをそのまま表示し、種別は手入力で絞り込む（`AuditLogScreen.tsx`）。MM5 の非機能要件は「監査ログの表示など」も2言語対象としている。
- **6代目**: **高**（監査の実用性。実装は軽い）。

#### B-6. 言語切替とユーザ設定のサーバ保存、メールは受信者の言語で
- **内容**: ヘッダーで日本語/英語とテーマ（ライト/ダーク/OS連動）を切替。未ログイン時は localStorage、ログイン後はサーバ値が正。メールは受信者本人の言語設定で送る。招待・申請時点の言語はトークンに持たせて引き継ぐ。
- **MM3**: 実装済。`MM3-J/user/UserPreferenceController.java`, `MM3/frontend/src/features/auth/usePreferences.ts`, `design-system/components/LanguageSwitcher.tsx`, `ThemeToggle.tsx`
- **MM5**: 要件では「内部DBにユーザごとに永続化」と決めた（`MM5/aidlc-docs/inception/requirements/requirements.md` 371, 428行）が、**未実装のまま**。`User` に言語項目なし、`changeLanguage` の呼び出しなし、`i18n.ts` は `lng: "ja"` 固定。英語辞書はあるのに切り替えられない。招待メールの言語は操作した管理者のブラウザ言語（`AdminUserController` → `httpRequest.getLocale()`）で、受信者の言語ではない。テーマは MM5 では意図的に端末ごと（要件 01 §UI）。
- **6代目**: **言語は高**（要件にあるのに抜けた穴）。テーマのサーバ保存は所有者が MM5 で端末ごとに変更しているので**低**。

#### B-7. リフレッシュの二重実行防止（画面側・サーバ側の両方）
- **内容**: 画面側は同時に起きた401を1回のリフレッシュにまとめる。サーバ側は `UPDATE ... WHERE rotated_at IS NULL` の更新行数で「取れた1件だけ成功」とする。再利用検知は例外でなく戻り値で返すので失効がコミットされる。
- **MM3**: 実装済・テストあり。`MM3/frontend/src/app/apiClient.ts`（`refreshSession`）, `MM3-J/auth/RefreshTokenStore.java`, `RefreshTokenRepository.java`
- **MM5**: 画面側にまとめ処理なし（`MM5-F/api/auth.ts` の `authenticatedFetch`）。サーバ側は「検索 → 判定 → 更新」で競合対策なし（`RefreshTokenService.rotate`）。複数の一覧を同時に読む画面（例: `PermissionScreen` は3本同時）を10分以上おいて開くと、2本目以降が「再利用」と判定されクッキーが消され、ログアウトさせられる可能性がある（読解による推定）。
- **6代目**: **高**。MM5 の HttpOnly クッキー方式を採るとしても、この2点は必要。

#### B-8. 一貫した「機能ごとに閉じる」構成規約
- **内容**: フロントは `features/<機能>/api.ts` に API 関数と型を集約、画面は API クライアントを直接呼ばない、機能間の参照禁止、共有資産は `app/` 層、基盤は機能を参照しない。バックは機能別パッケージ + 共通層。例外は `ApiException` 階層に一本化し、共通ハンドラは機能を知らない。通知は「利用側にインタフェース、メール側に実装」。
- **MM3**: 実装済・所有者の指摘3回で確立。`MM3-D/construction/unit-03-auth-user-audit/code/code-summary.md`（規約3点 + 命名規約）
- **MM5**: フロントは `api/`・`routes/admin/` の種類別構成（一般ユーザ用の画面も `routes/admin/` 配下）。バックは `platform.web.GlobalExceptionHandler` が全機能の例外クラスを import（共通 → 機能の逆向き参照）。機能追加のたびに共通ハンドラの変更が要る。
- **6代目**: **高**（ゼロから作る時にだけ安く手に入る）。

### C. 中

#### C-1. YAML を「差分が読める」形式に
- **内容**: ユーザ → グループ、各スコープを昇順に固定した正規順序で出力。`version: 1` を持つ。主体ごとにまとめて `main` / `aux` を並べる。接続名は含めない（所有者: 「そもそもconnectionはYAMLに無くても良いのでは？」）。未知キーは拒否、1MB 上限。
- **MM3**: 実装済（`PermissionYamlService.java`）。「出力→取込→再出力が文字列一致」を PBT と実機で確認した記載。
- **MM5**: 平坦な entries、並び順の指定なし（`permissionRepository.findAllByConnectionId` の順）、版数なし（`PermissionYamlDocument.java`, `AccessControlServiceImpl.exportPermissions`）。
- **6代目**: **中**。Git 管理やレビューをするなら価値が上がる。版数だけは最初から入れたい。

#### C-2. 破壊的操作の確認ダイアログを標準部品に
- **内容**: `ConfirmDialog`（danger 調あり）。YAML 全置換、スキーマ取込、グループ削除（権限も消える旨）、接続削除で必ず説明を出す。
- **MM3**: 実装済（`design-system/components/Modal.tsx`、各ページ）。
- **MM5**: 画面コードに確認ダイアログなし（パスワード確認欄以外に confirm の該当なし）。YAML はファイルを選んだ瞬間に全置換が走る（`PermissionScreen.handleImportFileChange`）。
- **6代目**: **高寄りの中**。実装が軽く、事故防止効果が大きい。

#### C-3. 識別子のクォートを方言層で
- **内容**: `DbDialect.quoteIdentifier` と型マッピング、スキーマ切替を方言クラスに集約。日本語名・予約語・大文字小文字混在の表に対応できる。
- **MM3**: 方言クラスは実装済（URL組立・カタログ/スキーマ差・システムスキーマ除外）。**クォートは設計のみ**で `DbDialect.java` には無い（`component-methods.md` common）。
- **MM5**: クォートなし。`schemaName + "." + tableName`、列名もそのまま連結（`MasterMaintenanceServiceImpl`）。権限設定は `^[A-Za-z0-9._-]+$` 以外の名前を拒否するため、**日本語名の表には権限を付けられない**とみられる（`AccessControlServiceImpl.validateIdentifier`）。
- **6代目**: **中〜高**。既存の業務DBが相手なので、名前の制約は現場で当たりやすい。

#### C-4. プール枯渇は 503 + Retry-After、リトライはしない
- **内容**: 上流DB障害（502）と一時的混雑（503）を分ける。接続ごとにプール上限と待ち時間を設定可能。
- **MM3**: 取込で実装済（`SchemaImportService.java`, `common/web/ServiceUnavailableException.java`, `GlobalExceptionHandler.java`）。⑤⑥にも適用する規約として合意。所有者は推奨案（502統一）でなくこちらを選択、「リトライせず即エラーとします」。
- **MM5**: 該当なし。プールは固定5・待ち5秒（`ConnectionPoolRegistry.java`）、データ参照・クエリの `SQLException` は 500。
- **6代目**: **中**。

#### C-5. セキュリティ異変の管理者メール通知（D-13）
- **内容**: 直近10分に対象イベント10件以上で管理者全員へ各自の言語で送信、同じ窓の間は再送しない。トークン再利用は件数によらず即時。
- **MM3**: 実装済・実機確認の記載あり（`MM3-J/audit/SecurityAlertService.java`, `common/mail/MailSecurityAlertNotifier.java`）。
- **MM5**: 通知なし。ログ出力のみと決めている（`MM5/aidlc-docs/construction/unit2-user-management/nfr-requirements/nfr-requirements.md` SECURITY-14）。
- **6代目**: **中〜低**。MM5 要件は「ログベースの軽量な検知で足りる」。監査基盤がイベント方式なら後付けは容易。

#### C-6. 履歴・保存クエリからの行き来（US-030 / US-041）
- **内容**: 履歴の1件から、SQL とパラメータを持って「実行」「保存」「ビルダー」へ移る。解析できない SQL はその旨を通知し、元の SQL は失わない。実行者で「全員 / 自分のみ」を絞り込む。
- **MM3**: 構想のみ（`stories.md` US-030, US-040, US-041）。
- **MM5**: 履歴画面は一覧と絞り込みだけで遷移操作なし、実行者の絞り込みもUIなし、実行者・接続は数値IDで表示（`QueryHistoryScreen.tsx`）。ビルダーへの変換は同一画面内のみ（`QueryScreen.handleParseToBuilder`）。
- **6代目**: **中〜高**。保存クエリ + 履歴の価値を引き出す部分。

#### C-7. 選択式のクエリビルダー（US-028 とモック）
- **内容**: FROM/JOIN で選んだ表に応じて、他タブでアクセス可能なカラムだけを候補に出す。カラムはチェックボックス、条件は「列・演算子・値」の行の繰り返し、集計関数も選択。
- **MM3**: 画面モックのみ（`QueryRunMock.tsx`）。変換は `buildSql/parseSql` の往復をPBTで保証する計画。
- **MM5**: タブはあるが中身は**各句の自由入力欄**（`QueryScreen.builderField`）。カラム候補は出ない。
- **6代目**: **高**。MM5 のペルソナは「SQLの知識はない、またはクエリビルダーで補助される」一般ユーザ。現状は補助になっていない。

#### C-8. 絞り込みUI（US-022）と結果へのメタデータ同梱
- **内容**: READ 以上の列だけを候補にした条件指定UI。応答に「権限のある列のメタデータ（名前・型・主キー・NULL可否・実効権限）」を行データと一緒に返す。クエリ結果も列名 + 型を返す。
- **所有者の発言**: 「利用者にテーブルの照会結果を返却する時には、カラムのメタデータ(権限のあるもののみ)も一緒に返却するものと考えています。(マスタメンテもクエリも)」（audit.md 349行）
- **MM3**: 設計のみ（`component-methods.md` record / query）。
- **MM5**:
  - 絞り込みは API に `conditions` があるのに**画面がWHERE句の手入力だけ**（`MasterDataScreen.tsx`、`conditions` は型定義 `api/masterData.ts` 73行のみ）。要件3章の「直感的なUI」は未充足。
  - メタデータは**別API**に分離（`resolveTableMetadata`。コミット 7a13635 → c97879c → 3dbe2f3 と変遷）。クエリ結果は列名のみで型なし（`QueryResult`）。
- **6代目**: 絞り込みUIは**高**。同梱か別APIかは、MM5 で一度同梱相当から分離した経緯があるので**所有者に確認**（ページ送りのたびに同じメタデータを返す無駄と、権限変更直後のずれの防止とのトレードオフ）。

#### C-9. モック承認ゲートと画面パターンの先決め
- **内容**: 実装前に、代表画面4系統（ログイン・管理系一覧・レコード編集・クエリ実行）を実際の部品 + 静的データで作り、テーマ×言語の4通りで所有者が見て承認する。カタログは開発時だけ読み込み、本番ビルドに混入しないことを検査。モック文言は本番辞書と分離。
- **MM3**: 実装済（`MM3/frontend/src/mock/`, `functional-design/mock-structure.md`）。所有者発言「デザインシステムを作成して、モックで確認することはできるか?」
- **MM5**: 部品カタログは `make-you-chic-ui` 側の sample-app / html-demo に存在。**アプリ画面のモック確認工程は無い**。Build and Test 完了（1e6a36f）後の39コミットのうち約27件が画面の修正・刷新（コミット名から数えた概数）で、権限画面・データ表示画面・接続画面・ホームに及ぶ（`git log`）。
- **6代目**: **高**（進め方として）。MM5 の手戻りの多くは事前に目で見れば防げた種類とみられる【推測】。

#### C-10. テーマ初期化のちらつき防止を外部ファイルで（`theme-init.js`）
- **内容**: `<head>` で同期読み込みする小さな外部スクリプトで、React 起動前にテーマを確定。インラインにしないので CSP は `script-src 'self'` のまま。
- **MM3**: 実装済（`MM3/frontend/public/theme-init.js`）。**MM5**: 該当なし（`MM5/frontend/index.html`）。ブランド色は起動後の取得で差し替わる（`AppThemeSync.tsx`）。
- **6代目**: **低〜中**。小さいが安い。

#### C-11. ビルドの品質ゲート
- **内容**: `npm run build` が型検査 + ESLint + ライセンスヘッダー検査を含む。Java は Spotless でヘッダー付与・検査、`-Xlint:all`。JDK/Node は自動取得。
- **MM3**: 実装済（`frontend/package.json`, `frontend/scripts/check-license-header.mjs`, `backend/build.gradle.kts`）。
- **MM5**: `build` は `vite build` のみで型検査なし。`lint` は `eslint .` だが eslint が依存に無く設定ファイルも無い。Spotless もヘッダー検査も無い（現時点のヘッダー漏れは0件。検査で守られているわけではない）。一方 MM5 は依存ロック（`dependencyLocking`）を持つ。
- **6代目**: **中〜高**。最初に入れるのが最も安い。

#### C-12. PBT を効かせる作り: 権限解決の中核を純粋関数に
- **内容**: `compute(...)` を DB 非依存の静的関数にし、jqwik で不変条件を検査: P1 個別設定があればグループに影響されない / P2 グループ追加で権限が狭まらない / P4 取込済みの範囲外が結果に現れない。P3 キャッシュ有無で同じ結果は結合テスト。所有者と確認した具体例2件をそのままテスト化。
- **MM3**: 実装済（`EffectivePermissionPropertyTest.java`, `EffectivePermissionResolverIntegrationTest.java`）。
- **MM5**: PBT 自体は7クラスで使用（`AccessControlServiceImplTest` ほか）。ただし解決処理は `AccessControlServiceImpl` の private メソッドで、モックしたリポジトリ越しの検査。
- **6代目**: **中**。解決アルゴリズムは MM3・MM5 で同じ内容（MM5 BR-9〜12 = MM3 D-21）なので、MM3 の純粋関数とテストは参考にしやすい。

#### C-13. メール失敗で業務処理を失敗させない
- **内容**: 送信失敗は false を返し `MAIL_SEND_FAILED` を監査。操作は成立させ、応答の `mailSent` で画面に警告を出す。テンプレートは起動時に全件コンパイルし、壊れていれば起動失敗。
- **MM3**: 実装済（`MM3-J/common/mail/MailService.java`, `MailTemplateRegistry.java`, `user/UserAdminController.java`）。
- **MM5**: 設計書は「送信に失敗しても招待はロールバックしない」（`unit2-user-management/functional-design/business-logic-model.md` 17行）だが、`inviteUser` は `@Transactional` 内で例外を捕まえずに送信しており、**失敗すると招待ごと巻き戻り500になる**とみられる。起動時コンパイルは MM5 にもある（`NotificationServiceImpl.compileTemplates`）。
- **6代目**: **中〜高**（招待制では送信失敗が利用開始を直接止める）。

#### C-14. ログイン画面・接続設定の細部
- `db_type` は作成後変更不可（取込済みメタデータとの不整合防止、所有者OK）。MM5 は編集で変更可能（`UpdateConnectionCommand`）。【中】
- 一覧から「権限設定」へ直接移動（接続の行から開く）。MM5 は権限画面で接続を選び直す。【低〜中】
- ロック中だけは「一時的にロックされています」(423) と伝える。MM5 は区別しない（BR-14 で意図的）。【所有者判断】
- 管理者による手動ロック解除（US-006）。MM5 は明示的に「持たない」と決定済み。【低】
- 等幅フォントの同梱（所有者:「等幅も見た目を揃えてください」）。MM5 は Noto Sans JP / Serif のみで等幅なし（`MM5/frontend/package.json`）。SQL 表示に効く。【中・安価】
- 列の桁数・小数桁・既定値も取り込む（`MetaColumn.java`）。MM5 は型名のみ（`DiscoveredColumn.java`、BR-9 で既定値は意図的に除外）。入力欄の桁数制限や新規行の初期値に使える。【中】

### D. 構想だけ残っている未解決の設計課題（MM5 でも未解決）

| 課題 | MM3 | MM5 | 価値 |
|---|---|---|---|
| **同時編集の競合**（H-05）: 取得時の値との比較など。オールオアナッシングと整合させる | 申し送りのみ `requirements.md` §9 | 該当なし。`executeUpdate/Delete` は更新行数を見ないので、**他人が先に消した行の更新も「成功」扱い**、上書きも検知しない。要件・設計書にも「楽観・同時編集・競合」の記述なし | **高**（10名で同じマスタを触る前提。ペルソナの不安「誤って他人のデータを壊してしまうことが怖い」に直結） |
| **非対応型のフォールバック**（H-04）: BLOB・JSON・配列・空間型は読み取り専用表示など | 申し送りのみ | 該当処理なし（`rs.getObject` をそのまま返す） | **中〜高** |
| **読み取り専用の強制**（H-01）: 構文検査だけに頼らず、読み取り専用トランザクションと併用 | 設計方針 `services.md` §2.2 | `setReadOnly(true)` + 先頭 SELECT/WITH + `;`・コメント拒否を実装済。`WITH ... DELETE/INSERT`（PostgreSQL）は構文検査を通るため `setReadOnly` の効き方に依存する。`executeQuery` は `setAutoCommit(false)` をしておらず、PostgreSQL ドライバの既定では自動コミット中の `setReadOnly` は強制されないはず（ライブラリ知識による【推測】。要実証）。その場合、クエリ画面から更新できてしまう。4方言での実証テストは無い | **高**（読み取り専用トランザクションを明示し、A-6 の実エンジンで実証） |
| **明示的 NONE のカラムを WHERE で指定可**（D-19） | リスク受容として文書化 | 同じ挙動（手入力は権限に関係なく可） | 継承でよいが、受容した事実を文書に残す |

### E. ペルソナに書かれた要望（機能化されていない）
`MM3-D/inception/user-stories/personas.md`
- アキラ:「権限設定の影響範囲が見えないと不安になる」→ 実効権限プレビュー。ユニット④では「ストーリー外のため作らない」と確認済（audit.md 1006行）。MM5 にも無い（`PermissionScreen` は設定値のみで、継承後の実効値は表示しない）。【中〜高】
- ユウキ:「権限がなくて操作できない理由がわからないと困る」→ 編集不可の理由表示。MM5 は `readOnly` の真偽値のみで、権限・主キーなし・カスタマイズ定義のどれが理由かを返さない（`resolveVisibleColumns`）。【中】
※ ペルソナは AI が起草し所有者が承認した文書なので、所有者自身の要望とは限らない。

### F. MM5 の方が進んでいる・採らなくてよいもの（混同防止）
- **登録方式**: MM3 = 自己申請 + 承認 → MM5 = 招待制。所有者が意図して変更。
- **トークン保管**: MM3 = sessionStorage（所有者の希望）→ MM5 = アクセスはメモリ、リフレッシュは HttpOnly クッキー。MM5 が安全。
- **パスワード再設定・変更、漏洩パスワード照合、API 流量制限、相関ID**: MM5 にあり MM3 に無い。
- **接続の無効化/再有効化**: MM5 は論理無効、MM3 は権限ごと物理削除。MM5 が安全。
- **スキーマ取込の失敗単位**: MM3 = 接続単位で全か無か、MM5 = スキーマ単位で部分成功を許す。MM5 は消えた表・列と掃除したカスタマイズ件数を報告する点が良い。
- **表示・入力カスタマイズ**: MM5 のみ。
- **フルスクラッチのデザインシステム**: MM3 の27部品は `make-you-chic-ui` に役割を譲った。部品自体の再利用より、状態表現（A-4）と画面パターンを移す。

---

## 3. 失敗・教訓

1. **承認済みの設計判断が、後の工程で静かに落ちる**
   - Spring Cache: アプリ設計で確定 → ④の機能設計・NFR・実装計画では「Caffeine」とだけ書かれ、直接使用の実装に。所有者が最後に発見（audit.md 1189行）。
   - Testcontainers: ①で導入済みなのに④の NFR で「不採用」と書き、所有者に指摘された（同1069行、コミット dc4f346）。
   - TanStack Query: アプリ設計 Q3 で採用を決めたが、`frontend/package.json` にもコードにも無い。**これは誰にも指摘されないまま**（今回の確認で判明）。
   - 教訓: 決定（D-xx）を工程ごとに書き写すと劣化する。決定一覧を1か所に置き、各ユニット完了時に「実装と照合」する項目が要る。

2. **要件に「誰にとって」「失敗時は」を書かないと次世代で消える**
   MM3 で合意した「権限のあるスキーマだけ」「監査は別トランザクションで失敗も残す」「メール失敗でも操作は成立」は、MM5 の要件入力（`MM5/reference/aidlc-requirements-input/02-functional-requirements.md`）に文として残っておらず、MM5 で失われた（A-1, A-2, C-13）。6代目の要件には**理由付きで**明記する。

3. **確認事項の出し方**: AI の成果物に埋め込まれた判断は、所有者が毎回「確認すべき事項は?」と聞いて初めて出てきた（20回以上）。そこから D-18〜D-21、未保存値での接続テスト、YAML の接続名削除など重要な変更が生まれている。完了時に「質問しなかった判断」を自発的に列挙する運用にする。

4. **簡略実施は差し戻された**: NFR Design を簡略で済ませ「ユニット4からは簡略実施でなくて良いのでは？」（audit.md 1093行）。やり直した結果、推奨と異なる回答が2件出た（Q2=503、Q4=シンプル保存）。

5. **過剰な最適化の却下**: 取込のバッチ INSERT 案 → 所有者「シンプルに1エンティティずつsave()でも良いのかな」→ 調べると IDENTITY 採番ではバッチがそもそも効かない。

6. **レイヤ違反は規約が無いと入り込む**: 機能間の API・CSS 参照、基盤 → 機能の逆参照（コミット 9191853, 9c17905, da642f3）。レビュー3往復で規約化。最初から規約と自動検査を置く。

7. **Spring Boot 4 の落とし穴（MM5 でも同じ穴を踏んでいる）**
   - Flyway の自動構成は `spring-boot-flyway` に分離。`flyway-core` だけだとマイグレーションが動かない。MM3 は①から③まで気づかず。MM5 も E2E で初めて発見（`MM5/backend/build.gradle.kts` コメント）。
   - `providedRuntime` は `starter-tomcat` でなく `spring-boot-starter-tomcat-runtime`（所有者の指摘が正しかった）。
   - `@AutoConfigureMockMvc` は `spring-boot-starter-webmvc-test`、Jackson は 3 系（`tools.jackson`）。
   - postgres:18 のデータ置き場は `/var/lib/postgresql`。`.jqwik-database` は Git 管理外に。

8. **土台から作ると価値が出る前に止まる**: 2日・147コミットで、業務ユーザが触れる画面はゼロ。ユニット④まで権限解決の結果を見る手段も無く、実機確認は「設定構成まで」だった（code-summary §DoD）。6代目は早い段階で細い一本（接続 → 取込 → 権限 → 一覧）を通す分割が良い【私見】。

---

## 4. 所有者の好み・方針（本人の発言・選択。出典は `MM3-D/audit.md` の行番号）

### 設計・アーキテクチャ
- 監査は別トランザクション、失敗も残す。記録の仕組みは早めに用意、閲覧画面は後でよい（221）
- 権限: 「未設定に戻す」と「NONE を設定する」は**別の操作**。NONE のカラムは完全に非表示（213）。個別設定がグループより優先、複数グループは緩い方（237, 245）
- 照会結果には権限のある列のメタデータを一緒に返す。マスタメンテもクエリも（349）
- キャッシュは Spring Cache。対象メソッドは複数、破棄は全体でよい（357, 1189）
- 失敗は即エラー、リトライしない（1101）。混雑は503で区別（1109）
- 単純さを優先:「バッチとかバルク更新とか考えずに、シンプルに」（1125）
- 不適切な機能間参照・循環参照を嫌う。実装方式と名前は揃える（901, 909, 925, 949）
- 自作資産を活用: Mustache エンジンを自分で持ち込み（789, 797）、HTML メールを希望
- パッケージ名など命名にこだわる: `maintenance` を再考 → `record`（309）、ルートは `cherry.mastermeister`（533）
- 各 RDBMS の公式ドライバを使う（AI の推奨=MariaDB ドライバ統一を2度退けた。149, 1053）
- DB 権限の粒度: クエリ実行はスキーマ単位でよい（推奨=カラム検証を退けてリスク受容、149）

### UI
- デザインシステムは自作、実装前にモックで確認（69, 85）
- 業務システム標準の落ち着いた調子、青系、14px・高密度、ライト/ダーク両対応、日本語+英語（117, 621）
- 日本語も等幅も見た目を環境によらず揃える（フォント同梱。637）
- 接続は保存前に試したい（1013）
- 日時は固定書式・JST。モダンブラウザのみ、1024px 以上が主対象（261, 638 と screen-specs §6）

### 進め方
- AI にまず理解を説明させ、自分でも言い直して突き合わせる（229, 237）。曖昧な点は具体例で確定
- 選択肢 + 推奨で聞かれるのは歓迎。ただし推奨どおりとは限らない
- 工程を省略せずきちんと（1093）。分からない用語はその場で質問する（461, 1125, 1133）
- 細かい節目ごとにコミット。依存ライブラリは最新に（573）、成果物名にバージョンを付ける（597）
- 不要な項目は削る（YAML の connection。1029）

---

## 5. 6代目への持ち込み候補（私見・優先順）

1. 監査の別トランザクション + 結果/接続列 + 失敗記録（A-1, B-5）
2. クエリと接続・スキーマ一覧の権限フィルタ（A-2）
3. 同時編集の競合検知（D 表 H-05）— MM3 も MM5 も未解決。設計から必要
4. レコード編集の状態表現 + 反映バー + 行・列単位のエラー（A-4, A-5）+ 絞り込みUI（C-8）
5. 鍵ID付き暗号化（A-3）
6. 機能別構成と依存規約、共通例外の一本化、循環なし（B-3, B-8）
7. 実エンジン結合テスト（A-6）、品質ゲート（C-11）
8. 保存前の接続テスト（B-1）、孤児権限の可視化（B-2）、確認ダイアログ（C-2）
9. リフレッシュの競合対策（B-7）、言語切替の完成（B-6）、メール失敗の扱い（C-13）
10. 選択式ビルダーと履歴からの遷移（C-7, C-6）、画面モックの承認ゲート（C-9）

### 所有者に確認したい点
- 照会結果にメタデータを同梱するか、MM5 のように別 API のままにするか（C-8）
- セキュリティ異変のメール通知を復活させるか（C-5）
- クエリ実行の権限はスキーマ単位のままでよいか（MM3 で受容したリスクを継続するか）
- MM3 を止めて MM4 に移った理由（文書に残っていない）
