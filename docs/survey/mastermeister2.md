# MasterMeister2 発掘レポート（6代目に向けて）

調査対象: `../MasterMeister2`（2026-07-05〜07-16、402 commits、作者は1名）
基準: `../MasterMeister5`（2026-08-21〜08-24、147 commits）
方法: 読み取りのみ。ビルド・起動・テスト実行はしていない。

## パスの略記

| 略記 | 実パス |
|---|---|
| `MM2:B/` | `../MasterMeister2/backend/src/main/java/cherry/mastermeister/` |
| `MM2:BT/` | `../MasterMeister2/backend/src/test/java/cherry/mastermeister/` |
| `MM2:F/` | `../MasterMeister2/frontend/src/` |
| `MM2:D/` | `../MasterMeister2/aidlc-docs/` |
| `MM5:B/` | `../MasterMeister5/backend/src/main/java/cherry/mastermeister5/` |
| `MM5:F/` | `../MasterMeister5/frontend/src/` |
| `MM5:D/` | `../MasterMeister5/aidlc-docs/` |
| `audit:NNN` | `MM2:D/audit.md` の行番号 |

印の意味: **[事実]** はコード・文書・git log で確認済み。**[推測]** は読解からの判断。「コード読解上」と書いた不具合は、実際に動かして再現させたものではない。

---

## 0. 要点

1. **MM2 は「途中で止まった」のではなく、機能としては一周完成している。** U1〜U7 と変更要求1件が終わり、所有者が自分で触って見つけた不具合を直し、デザインを当て、単一WARに同梱するところまで進んで終わっている。
2. **クエリ系は MM2 の方が MM5 より大幅に作り込まれている。** MM5 の「クエリビルダー」は、句ごとの自由テキスト欄8個と正規表現1本による逆解析である。MM2 は、権限で絞ったテーブル・カラムを選んで組み立てる本物のビルダー。
3. **その差は所有者が意図して選んだものではなさそうだ [推測]。** MM5 の Unit 5・Unit 6 の設計質問に、所有者は「推奨の通りとする。」と一括で答えている。MM5 のクエリ機能は生成コミット（`56ed2e6`）の後、バックエンドの改修が0回、画面も共通の表示修正2件（`dfa10fd` `ed31b01`）だけで、仕様を見直した形跡が無い。一方 MM2 の audit には、所有者が1問ずつ考えて押し返した記録が残る。**クエリ系の所有者の本音は MM5 ではなく MM2 の audit.md にある。**
4. ただし MM2 の実装をそのまま移植してはいけない。逆解析には「自分が生成した SQL を自分で読み戻せない」という穴がコード読解上ある（§3.2）。

---

## 1. 到達点

### 1.1 完成度の判定

| 観点 | 状態 | 根拠 |
|---|---|---|
| U1〜U7 の Code Generation | 完了 [事実] | `MM2:D/aidlc-state.md`、全パッケージに実装とテストが存在 |
| 変更要求（接続のグローバル化＋実行時スキーマ） | 完了 [事実] | `MM2:F/store/connectionStore.ts`、`MM2:F/components/AppLayout.tsx`、`MM2:B/queryexecution/QueryExecutionService.java`、commit `3cc6c26` |
| 単体テスト | 579件成功との記録（後に frontend 279件まで増） | `MM2:D/construction/build-and-test/build-and-test-summary.md`、audit:5709- 。今回は再実行していない |
| 画面のルーティング | 全機能の画面が接続済み。モックのままの画面は無い [事実] | `MM2:F/routes/AppRouter.tsx` |
| 実行可能WAR | 生成済み。直リンクのフォールバックまで修正 [事実] | commit `d3a9ab6` `726b436` `865ee1d`、`backend/build/libs/mastermeister.war` |
| 統合テスト・性能・E2E | **未実施**（手順書のみ。Playwright 未導入）[事実] | `build-and-test-summary.md`、`e2e-test-instructions.md` |
| security-baseline / resiliency-baseline | 後日追加予定のまま未着手 [事実] | `aidlc-state.md` Extension Configuration |
| i18n | 未導入。日本語をコードに直書き（要件は「リソース化して備える」だった）[事実] | `MM2:F/components/AppLayout.tsx` ほか全画面。`aidlc-docs/inception/requirements/requirements.md` 3.6 と乖離 |

所有者の記憶「MM5以外は途中で止まっている」について: MM2 の最終日（07-16）は、所有者が画面を触って不具合を報告し、その日のうちに直す作業が続き、WAR化の修正コミットで終わっている。aidlc 上の状態は「OPERATIONS PHASE（プレースホルダ）」。**完成したが運用に入らず、次の世代へ移った**というのが実態に近い [推測]。

### 1.2 残っていた穴（コード読解上）

- **クエリ実行画面からビルダーへの導線が無い。** ストーリー GEN-9 は「クエリ実行画面やクエリ履歴から」と書いているが、ビルダーへ飛べるのは履歴画面だけ。`MM2:F/features/queryExecution/QueryExecutionPage.tsx` に `navigate` が無い。
- **逆解析が自分の生成SQLを読めない**（§3.2）。
- **履歴から保存クエリを「再実行」すると、直接入力の実行に変わる。** `rawSql` だけを渡し `savedQueryId` を渡していない（`MM2:F/features/queryHistory/QueryHistoryListPage.tsx`）。
- **履歴に実行者が表示されない。** `HistoryEntry` は `userId` を持つが列が無い（同上）。
- **カラムにだけ権限を付けたユーザは、テーブル一覧にも出てこない。** `listAccessibleTables` がテーブル階層の権限だけで判定するため（`MM2:B/permission/EffectivePermissionResolver.java`）。MM5 は1列でも読めれば表示するので、こちらは MM5 が正しい（`MM5:B/mastermaintenance/service/MasterMaintenanceServiceImpl.java` `listTables`）。
- **権限を「未設定」に戻す手段が YAML 再取込しか無い。** 未設定と `NONE` を区別せず返す（`MM2:B/permission/PermissionAssignmentService.java` `lookupPermission`）。MM5 は「-」で解除できる。
- ユーザのロール変更・無効化、パスワード再設定・変更、接続の無効化は無い（MM5 にはある）。

---

## 2. 掘り起こすべきアイデア

評価は「6代目で採る価値」。MM5 側の状況はすべてコードを検索して確認した。

### A. クエリ系（最大の鉱脈）

#### A-1. 権限で絞られた選択肢から組み立てる、本物のクエリビルダー — **高**

- **MM2: 実装済。** FROM/JOIN でテーブルとエイリアスを選ぶ → 他のタブはそのテーブルの**読み取り可能な列だけ**を選択肢に出す。集計関数、出力エイリアス、複数JOIN（INNER/LEFT/RIGHT）、HAVING、ORDER BY の集計に対応。値は `:paramN` に分離し、GROUP BY 制約違反は生成時にエラーにする。
  - `MM2:F/features/queryBuilder/`（9ファイル）、`MM2:B/querybuilder/SqlGenerationService.java`、`QueryBuilderMetadataService.java`
  - 設計: `MM2:D/construction/u6-query-builder/functional-design/{business-rules,frontend-components}.md`
- **MM5: 名前だけ同じ別物。** 8つのタブの中身は全部 `Textarea` / `TextInput` で、文字列を連結するだけ。列候補も権限による絞り込みも無い（`MM5:F/routes/admin/QueryScreen.tsx` の `builderField`、`MM5:F/routes/admin/queryBuilder.ts`）。
- **理由:** 要件文は MM2〜MM5 でほぼ同じ「UIでの指定内容からSQLを生成」なのに、MM5 はその要件を満たしていない。6代目で「MM5 の機能が基準」とすると、ここで大きく後退した状態が基準になってしまう。

#### A-2. 「このテーブルの全カラムを追加」ボタン — **高**

- **MM2: 実装済。所有者本人の要望**（「SELECT句についてFROM句, JOIN句に指定したテーブルの全項目を追加する、といった機能は欲しい」audit:3321）。追加済みの列は重複させない。`MM2:F/features/queryBuilder/SelectTab.tsx` `handleAddAllColumns`
- **MM5: 無し**（`SELECT *` を手で書くしかない）。
- **理由:** 安価で効果が大きく、要望の出所が明確。

#### A-3. 構文木による SQL 逆解析と、「なぜ反映できないか」の表示 — **高（ただし作り直し）**

- **MM2: 実装済。** JSqlParser で解析し、対応外なら「対応していない構文です（WITH句）」等の理由を返して既存の編集内容を壊さない。権限の無い列を含む SQL は「反映できません」とする。`MM2:B/querybuilder/SqlParsingService.java`、`MM2:F/features/queryBuilder/SqlReverseParsePanel.tsx`
- **MM5:** 正規表現1本。合わなければ全文を SELECT 欄に入れる（`MM5:F/routes/admin/queryBuilder.ts` `parseSqlToBuilderState`）。失敗を利用者に知らせない。
- **理由:** 考え方は採る。実装は §3.2 の穴を塞いだ形に。

#### A-4. クエリ履歴から「再実行 / 保存 / ビルダーで編集」へ — **高**

- **MM2: 実装済。** SQL と**実行時のスキーマ**を URL で引き継ぎ、行き先で変更できる。`MM2:F/features/queryHistory/QueryHistoryListPage.tsx` `navigateWithSql`
- **MM5: 無し。** 履歴は見るだけの表（`MM5:F/routes/admin/QueryHistoryScreen.tsx`）。MM5 の要件からもこの遷移の記述が落ちている（`02-functional-requirements.md` 4章。MM2 の `docs/REQUIREMENTS.md` 5.8 には「画面遷移」として明記）。
- **理由:** 履歴が「記録」から「作業の再開点」になる。MM5 で要件ごと抜け落ちたものなので、明示的に拾う必要がある。

#### A-5. 非公開クエリの履歴マスキングと「廃止済み」バッジ — **高**

- **MM2: 実装済。所有者が仕様を2度訂正して決めた**（「他ユーザが実行したPrivateの履歴は、SQLとクエリ名をマスクでOK（パラメータもですよね）」「retired=trueになっても実行履歴の見え方は変わらない」audit:4014-4040）。行は消さず中身だけ伏せるので件数がずれない。自分が実行した行は常に見える。
  - `MM2:B/queryhistory/QueryHistoryService.java` `toEntry`、可視性マトリクスは `MM2:D/construction/u7-saved-query-execution-history/functional-design/business-rules.md` 5.3
- **MM5: 伏せない。** 認証済みなら誰でも、他人の非公開クエリの SQL 全文を履歴で読める。`MM5:B/query/service/QueryServiceImpl.java` `listExecutionHistory`、`MM5:D/construction/unit6-other-features/functional-design/business-rules.md` BR-12（「PRIVATE制約は履歴の閲覧には適用しない」）
- **理由:** MM2 で所有者が明確に「見せたくない」と決めた内容と、MM5 の挙動が**矛盾している**。MM5 側は一括承認で通っており、所有者が覆した形跡は無い。

#### A-6. 実行者スコープ「全ユーザ / 自分のみ」 — **中〜高**

- **MM2: 実装済**（既定は全ユーザ）。`ExecutorScope`
- **MM5:** API に `executedByUserId` はあるが画面に無く、要件の「実行者で絞込可能」を満たしていない。表には数値IDがそのまま出る（`QueryHistoryScreen.tsx` columns）。
- **理由:** 名前（メール）表示とあわせて採る。

#### A-7. 構文木による読み取り専用判定 — **高**

- **MM2: 実装済。** JSqlParser で「ちょうど1文」かつ「SELECT」だけを通す。CTE・UNION・ウィンドウ関数も通る。所有者の指示「**クエリビルダーがサポートする範囲を超えたSQLを手入力して実行できるようにしたい**」（audit:3994）が起点。解析に文字数上限と5秒の時間制限も付く。`MM2:B/queryexecution/ReadOnlySqlValidator.java`
- **MM5:** 正規表現で `;`・`--`・`/*` を含むものを拒否し、先頭が SELECT/WITH かを見る（`QueryServiceImpl.java` `validateReadOnlySql`）。コメント付き SQL、文字列リテラルに `;` を含む SQL は正当でも弾かれる。
- **MM5 の良い点:** `Connection#setReadOnly(true)` を重ねている。**両方を組み合わせるのが最良**（MM2 には無い）。

#### A-8. 任意SQL実行結果のページング — **中〜高**

- **MM2: 実装済。** 元の SQL をサブクエリで包んで外側に LIMIT/OFFSET を付ける。ページング無しのときだけ最大1000件の上限。`MM2:B/queryexecution/PagingSqlBuilder.java`
- **MM5:** 上限1000件で打ち切り、1001件目以降を見る手段が無い（`QueryServiceImpl.java` `MAX_ROWS`）。MM2 の要件にあった「ページングの有無を設定可能」が MM5 の要件から消えている。
- 注意: 包む方式は、結果に同名の列が2つあると DB 側でエラーになり得る [推測]。

#### A-9. 任意SQLも単一テーブルも「列メタデータ＋位置で並ぶ行」で返す — **高**

- **MM2: 実装済。所有者が何度も問い直して AI 案を覆した設計**（「JDBC APIでは、単一テーブルの内容を取得する場合も一般のSQLの実行結果を取得する場合も、同じResultSetという返却値が使われていて…」audit:2263）。`MM2:B/masterdata/RecordListResult.java`、`MM2:B/queryexecution/QueryResult.java`
- **MM5:** 行を「列名→値」の Map で返す（`MM5:B/query/service/QueryResult.java`）。JOIN で同名の列（両方の `id` など）があると**後の列が前の列を上書きする**（`QueryServiceImpl.java` の `rs.getObject(columnName)`、コード読解上）。列の型情報も返らない。
- **理由:** 実害のある差で、所有者の設計思想でもある。日時型を `java.time` で受ける `MM2:B/masterdata/RecordRowMapper.java` も併せて参考になる。

#### A-10. 保存クエリの一覧・詳細画面 — **中**

- **MM2: 実装済。** 一覧（廃止済みも表示の切替つき）、詳細、編集、廃止、実行回数。`MM2:F/features/savedQuery/`
- **MM5:** クエリ画面のドロップダウン1つに全部入る。作成者も公開区分も廃止済みも見えず、実行回数も記録しない（`QueryScreen.tsx`、`MM5:B/query/entity/SavedQuery.java`）。MM5 の要件は「実行回数…を記録する」と書いているので未達。
- **MM5 の良い点:** 保存クエリを接続に縛らない。MM2 は `connectionId` 固定なので、所有者が望んだ「dev/stg/prod の別環境で同じSQLを使い回す」（audit:4054）が**保存クエリでは実現できていない**。ここは MM5 方式を採るべき。

#### A-11. パラメータ検出が文字列リテラルと `::型` を読み飛ばす — **中**

- **MM2: 実装済。** 1文字ずつ走査。`MM2:B/queryexecution/SqlParamDetector.java`（コメント内の `:x` は未対応）
- **MM5:** 正規表現。`'10:30'` のような文字列は数字始まりなので避けられるが、`'a:b'` は誤検出する（`NAMED_PARAMETER_PATTERN`、コード読解上）。
- **理由:** 構文木を導入するなら、パラメータもそこから取れば済む [推測]。

### B. 画面構成・作業の流れ

#### B-1. 接続をヘッダー常設の「現在の接続」にする — **高**

- **MM2: 実装済。所有者主導の変更要求。** ヘッダーのセレクタで選び、全画面が従う。画面内の接続セレクタは廃止。値は `sessionStorage` に保持しログアウトで消す。切り替えると作業中の状態を捨てて機能のトップへ戻す。
  - `MM2:F/components/AppLayout.tsx`、`MM2:F/store/connectionStore.ts`、`requirements.md` §9、選択肢と理由は `MM2:D/inception/requirements/requirement-verification-questions-connection-schema.md`
- **MM5: 退行している。** データ表示・クエリ・履歴・権限・カスタマイズの各画面が別々に接続セレクタを持ち、画面を移るたびに選び直す（`MasterDataScreen.tsx`、`QueryScreen.tsx`、`QueryHistoryScreen.tsx`、`PermissionScreen.tsx`）。共有の仕組みは存在しない。
- **理由:** 所有者が MM2 で「そもそも一般ユーザ向けの全画面でconnectionを選択するのであれば、それを前提としたUIとして全体を見直した方が良いかも」（audit:4747）と自分で到達した結論が、MM5 に引き継がれていない。**6代目では最初から骨格に入れるべき。**

#### B-2. 接続は「全体の文脈」、スキーマは「実行のたびに変わる引数」という切り分け — **高**

- **MM2: 設計・実装済。** 接続は粗い単位なので全体共通、スキーマは同じSQLを複数スキーマに向けて試すための値なので画面ごと。audit:4786、`requirements.md` 9.2
- **MM5:** 実行時スキーマ指定と履歴への記録は引き継いでいる。接続側の扱いだけが抜けた。
- **理由:** B-1 を入れるときの線引きとしてそのまま使える。

#### B-3. 利用者にはアクセスできる接続・スキーマだけを見せ、実行時も権限で検証する — **高**

- **MM2: 実装済。** `MM2:B/rdbmsconnection/ConnectionAccessService.java`、`QueryExecutionService.java` の `listAccessibleSchemas(...).contains(schema)`
- **MM5:** 全利用者に全接続を返す（`MM5:B/connectionschema/controller/ConnectionViewController.java`）。スキーマの許可判定は「取り込み済みか」だけで**利用者の権限を見ない**（`ConnectionSchemaServiceImpl.java:435` `isSchemaAllowed`）。つまり何の権限も無い一般ユーザでも、全接続の全取込スキーマに SELECT を実行でき、テーブル構造も全部見える（コード読解上）。
- **理由:** セキュリティ上の差。なお MM2 も、**実行する SQL が触るテーブル・カラムの権限は検証しない**と決めて「security-baseline 導入時に再検討」と申し送っている（U7 `business-rules.md` 2.2）。6代目で決着させるべき宿題。構文木を導入すればテーブル単位の検証は手が届く [推測]。

#### B-4. テーブル一覧画面と、URLで開けるレコード画面 — **高**

- **MM2: 実装済。** 一覧に種別・コメント・自分の実効権限を表示し、`/master-data/:connectionId/:schema/:table` へ進む。ブックマーク・共有・ブラウザの戻るが効く。`MM2:F/features/masterData/SchemaTableListPage.tsx`、`AppRouter.tsx`
- **MM5:** `/data` 1画面で、テーブルは `schema.table` のドロップダウン。URL に残らず、再読込で選択が消える。バックエンドは `comment` と `tableType` を返しているのに画面で使っていない（`MasterDataScreen.tsx`、`TableSummary`）。
- **理由:** マスタが数十〜数百テーブルになるとドロップダウンでは探せない。日本語コメントが見えることは実務上大きい [推測]。

#### B-5. 直感的な絞り込みUI（列・演算子・値）と複数キーのソート — **高**

- **MM2: 実装済。** UIモードと手入力モードを切り替える。手入力は WHERE と ORDER BY の両方。`MM2:F/features/masterData/FilterPanel.tsx`
- **MM5:** 画面にあるのは手入力の WHERE 欄だけ。バックエンドには条件指定の処理（`FilterCondition`、`renderCondition`）も `rawOrderByClause` もあるのに、画面から使われていない（`MM5:F/api/masterData.ts:73` に型だけある）。要件3章の「直感的なUIで指定可能」を満たしていない。
- **採り方の注意:** MM2 は1文字入力するごとに問い合わせが飛ぶ。MM5 は所有者の指示で「実行ボタンで反映」に直した（commit `026b671`）。**MM2 の UI ＋ MM5 の反映方式**が正解。

#### B-6. 未反映の変更がページをまたいでも失われない — **高**

- **MM2: 実装済。** 変更を主キー値ごと保持するので、別ページに移っても「反映」に含まれる。`MM2:F/features/masterData/RecordListPage.tsx` `pendingChanges`
- **MM5: 黙って捨てる**（コード読解上）。`MasterDataScreen.tsx` `handleApply` は現在のページの行から探し、見つからない変更を `continue` で飛ばし、成功後に全変更を消す。別ページで行った編集・削除は通知なしに失われる。テーブルを切り替えても未反映の変更が残るため、主キー値が同じ別テーブルの行に重なって見える恐れもある。
- **理由:** データを扱う製品として避けるべき挙動。MM5 の「変更を破棄」ボタン（`e2c9b0d`）と組み合わせる。

#### B-7. 列見出しに自分の権限（READ / UPDATE）を示す — **中**

- **MM2: 実装済。** 承認済みデザインモック由来（commit `7563db9`）。
- **MM5:** 無し。編集できるかは触ってみないと分からない。

#### B-8. 業務メニューと管理メニューの視覚的な分離 — **中**

- **MM2: 実装済。** 区切り線と背景色で分け、「管理」の札を付ける。`AppLayout.tsx`、commit `ea8690f`
- **MM5:** サイドバーは一列に並べるだけで区別なし。ホームのカードには管理者バッジがある（`AppLayout.tsx`、`HomePage.tsx`）。

#### B-9. 取り込んだスキーマの参照画面（コメント・型・NULL許容・主キー） — **中**

- **MM2: 実装済**（管理者用 `/admin/schema/:connectionId`）。`MM2:F/features/schema/`
- **MM5:** 構造を見る専用画面は無く、権限画面のツリーに PK/FK/NOT NULL のバッジが出るのみ。型とコメントは見えない（`PermissionScreen.tsx`）。

#### B-10. 保存前に押せる接続テスト — **低〜中**

- **MM2: 実装済**（未保存の入力でも、登録済みでも試せる）。`MM2:B/rdbmsconnection/RdbmsConnectionController.java`
- **MM5:** 登録・更新時に自動でテストし、失敗なら保存させない。登録済みの接続だけを試す手段は無い。

### C. 対象DBアクセスの内部設計

#### C-1. 方言の差を1か所に集める `DialectStrategy`（特に識別子の引用符） — **高**

- **MM2: 実装済。** 引用符、ページング句、NULL の並び順、JDBC URL、スキーマ切替の文を4方言ぶん用意し全機能で使う。所有者が「機能ごとに持つ」案から「共通に1つ」へ変更させた（audit:117）。`MM2:B/common/dialect/`
- **MM5: 存在しない。** テーブル名・列名を引用符なしで連結する（`MasterMaintenanceServiceImpl.java` `listRecords`、`executeInsert`、`executeUpdate`）。PostgreSQL の大文字混じりの名前や予約語の列名で SQL が壊れる（コード読解上）。
- 関連: MM5 は識別子を `^[A-Za-z0-9._-]+$` に制限しており、**日本語のテーブル名・列名には権限を設定できない**（`AccessControlServiceImpl.java:57`、`validateResourcePath`）。MM2 は引用符で囲むため制限が無い。
- **理由:** 4種のDBを必須サポートとする以上、土台として要る。

#### C-2. 対象DBのトランザクションを接続レジストリが提供する — **中〜高**

- **MM2: 実装済。所有者の提案**（「ConnectionPoolRegistryにgetTransactionTemplate()を追加する、というのはありですか？」audit:2310）。Spring の管理外で作る DataSource でも標準の仕組みに乗せ、`setAutoCommit`/`commit`/`rollback` を手書きしない。`MM2:B/rdbmsconnection/ConnectionPoolRegistry.java`、U5 `business-rules.md` 3.3
- **MM5:** `setAutoCommit(false)`〜`commit()`〜`rollback()` を手書きし、注意書きのコメントが要る状態（`MasterMaintenanceServiceImpl.java` `applyChanges`）。

#### C-3. 反映失敗時に DB のエラー理由を利用者に返す — **高**

- **MM2: 実装済。** 制約違反などの原因メッセージを `MutationResult` で返し、ダイアログに出す。未反映の変更は残るので直して再送できる。`MM2:B/masterdata/MasterDataMutationService.java`、`MM2:F/features/masterData/MutationResultDialog.tsx`
- **MM5:** 一意制約や外部キーの違反が汎用の「内部エラー」500 になる（`GlobalExceptionHandler.java` に DB 例外の処理が無い。`DataAccessException` の参照は0件）。利用者は何を直せばよいか分からない。
- 補足: 生のDBメッセージをそのまま返すのは security-baseline（SECURITY-09）と緊張関係にある。種類を判別して文面を作る折衷が要る [推測]。

#### C-4. 上限値を設定で持つ — **中**

- **MM2: 実装済。** 1回の反映は500件まで、問い合わせは30秒まで、句ごとの上限（SELECT 100、JOIN 10 など）。所有者の指示「項目ごとに上限値は変えた方が良い…SELECT句は多めに欲しい」（audit:3304）。`application.yml` の `mm.app.*`
- **MM5:** レコード一覧は1ページ200件までの制限があるが時間制限は無い。反映は件数・時間とも制限なし。クエリ実行の1000件・30秒はコードに固定。

### D. 監査・テスト・進め方

#### D-1. 失敗も監査に残し、監査の失敗で業務を止めない — **高**

- **MM2: 実装済。** 権限エラー・制約違反・スキーマ取込失敗・YAML不正を `Result.FAILURE` として別トランザクションで記録し、記録自体が失敗してもログに出して業務は続ける（U1 Q2 で所有者が決定、audit:205）。`MM2:B/audit/AuditLogService.java`、`MasterDataMutationService.java`
- **MM5:** 結果ステータスの列が無く、反映や権限の**失敗は記録されない**。監査の書き込みは業務と同じトランザクション（`MM5:B/audit/AuditLogServiceImpl.java`、`AuditEventType.java`）。要件5章の「結果ステータス」は未達。
- **MM5 の良い点:** 詳細を JSON で持ち、相関IDを記録し、イベントの種類が多い。両者の合成が最良。
- 補足: MM5 は対象接続IDも JSON の中なので絞り込めない。MM2 は独立した列。

#### D-2. キャッシュの整合性そのものを試すプロパティテスト — **中〜高**

- **MM2: 実装済。** 実物のキャッシュに古い値を載せてから権限・所属・YAML・スキーマを変え、直後に必ず新しい値が返ることを検証。`MM2:BT/permission/PermissionCacheConsistencyTest.java`、`SchemaReimportCacheConsistencyTest.java`
- 無効化の時点も「コミット後」を選んだ理由まで文書化（`MM2:D/construction/u4-permission-management/nfr-design/nfr-design-patterns.md` 2.1）。
- **MM5:** 無効化をトランザクションの中（コミット前）に呼ぶため、その隙に別の要求が古い値を載せ直す余地がある（`AccessControlServiceImpl.java:196,218,544`、コード読解上。10名規模では起きにくい）。

#### D-3. 決定の「理由」まで書き残す質問票 — **中（進め方）**

- 所有者の依頼「**あなたの推奨の理由も記録しておいてほしい**」（audit:4820）で、選択肢・回答・理由が1ファイルに揃った。`requirement-verification-questions-connection-schema.md`
- 理由があったおかげで、後から前提の崩れた決定（画面ごとの接続セレクタ）を安全に覆せている。

#### D-4. デザインは「モック → 承認 → 全画面へ」 — **中（進め方）**

- 所有者の発案（「まずモックを作ってデザインを調整したい」audit:5620）。6画面のモックを承認してから適用し、差し戻し無しで1日で終わった。MM5 は `make-you-chic-ui` があるので部品は不要だが、**画面単位の構成案を先に見せて合意する**手順は有効 [推測]。

### MM5 の方が優れていて、MM2 を参考にすべきでない点

招待制の登録、ロール変更・無効化・パスワード再設定、リフレッシュトークンの httpOnly Cookie 化（MM2 は `sessionStorage`）、レート制限・ロック、FK の取込、表示カスタマイズ、i18n、Flyway（MM2 は自動DDL）、`setSchema` によるスキーマ切替（MM2 は `SET search_path` を発行したまま接続をプールへ返す）、権限ツリー上での現在値一覧と「-」による解除、主キーが読めない行の扱い、実際に動く E2E。

---

## 3. 失敗・教訓

### 3.1 接続コンテキストのグローバル化は、なぜ必要になったか

1. **きっかけは行き止まりの画面。** 完成宣言の翌日、所有者がメニューから「保存クエリ」を開くと「接続が指定されていません。」だけが出た（audit:4717）。
2. **直接原因:** クエリ3画面が接続IDを URL からしか受け取らず、メニューのリンクは付けていなかった。
3. **本当の原因:** 接続の選択を、機能の単位ごとに別々に設計したこと。データ画面とビルダーは各自セレクタを持ち、後の3画面は持たず、同じAPIが2つできていた。
4. **AI は最初、画面ごとにセレクタを足す対症療法を提案し着手した。** 止めたのは所有者の「他ユニットの /connections を呼び出しても良いものか？」と「あるべき仕様を議論したい」。
5. 手戻りは5ユニットの設計とコードの作り直し。

所有者の総括: 「過去の決定の時に、ここまで見通せていませんでした」（audit:4820）。
**教訓: 機能単位に分ける前に、全画面が共有する文脈（接続・スキーマ・利用者）と画面遷移図を決める。** MM5 で同じ形に戻っている以上、6代目でも放っておけば繰り返す。

### 3.2 テストが全部通っているのに、実際の経路が壊れている

- **逆解析の往復:** 生成SQLの条件は必ず `:param1` になる。ところが逆解析はリテラル値しか受け付けない（`MM2:B/querybuilder/WhereConditionVisitor.java` `literalValue`）。したがって、**条件つきのビルダー製クエリを履歴から「ビルダーで編集」すると必ず失敗する**（コード読解上）。
- 往復テストは存在し通っていたが、テスト側で `:param1` をリテラルに置き換えてから渡していた。コメントにも「本番コードの仕様ではなく、テスト側の往復検証のための変換」とある（`MM2:BT/querybuilder/QueryBuilderRoundTripTest.java`）。
- ほかにも `SELECT *`、エイリアスの無いテーブル、`COUNT(*)` は反映不可。アクセス可能なスキーマが2つ以上ある接続では、スキーマなしのSQLを一切解析できない（`resolveSchema`。解析APIがスキーマを受け取らない）。スキーマ修飾を廃止した（§3.3）ことの波及が拾われていない。
- 同じ型の見落とし: グループへのユーザ追加が成功しているのに「失敗しました」と出た不具合（commit `583a4f1`）。画面テストがAPIを偽物に置き換えていたため、201＋空の応答という実物の形を検知できなかった（audit:5570 で自己分析）。
- **教訓: 性質テストの入力を加工しない。画面とAPIの間は、早い段階から実物をつないで1本通す。** MM5 でも E2E を初めて動かした日に7件の実バグが見つかっている（`MM5:D/audit.md:1062`）。

### 3.3 捨てた設計とその理由

| 捨てたもの | 代わり | 理由 | 根拠 |
|---|---|---|---|
| 生成SQLへのスキーマ修飾 | 常に修飾なし | dev/stg/prod で同じSQLを使い回したい（所有者） | audit:4054、commit `d1e6632` |
| 上の「スキーマ解決の失敗は許容する」 | 実行時に明示指定し履歴にも残す | 許容したリスクが次のユニットで放置され、実質 `public` 固定だった | audit:4769、`requirements.md` 9.1 |
| ビルダーの解析器で読み取り専用判定 | 構文木の種類だけ見る | ビルダーの範囲外のSQLも手入力で実行したい（所有者） | audit:3994 |
| 保存クエリの物理削除 | 廃止フラグ | 履歴の参照が壊れる（所有者） | audit:4014 |
| 廃止済みの履歴を伏せる | 伏せずバッジのみ | 廃止と非公開は別の軸（所有者） | 同上 |
| 列情報を別メソッドで取得 | 結果に同梱 | JDBC の ResultSet と同じ形が自然（所有者） | audit:2263 |
| 数値IDを書くYAML | メール・グループ名 | 「IDだと視認性にかける」（所有者） | audit:1434（MM5 に継承済） |
| group が permission を直接呼ぶ | イベント通知 | ドメインの知識を漏らさない（所有者） | audit:1498 |
| `dev` プロファイルと CORS 設定 | 削除 | Vite のプロキシで不要（所有者が指摘） | audit:3149、commit `a4f6679` |
| テストでファイルDBを共用 | メモリDB | テストの繰り返し実行に影響する（所有者） | audit:3178、commit `098c6a7` |

### 3.4 設計書に「後で決める」と書いたことは、決まらないまま実装される

権限画面のユーザ選択は設計書に「メールアドレス検索等…詳細はCode Generationで確定」とあったが、**画面のどこにも出ていない数値IDを手で打つ欄**として実装された（audit:5512）。権限画面が現在の設定値を出さない件も、取得APIが存在しないまま `null` 固定で完成扱いになっていた（audit:5709）。いずれも「完了・承認済み」の後に所有者が触って発見している。
**教訓: 文書の承認では画面の不備は見つからない。画面ごとに触って確かめる区切りを入れる。**

### 3.5 React の既知の落とし穴を踏んでいる

- 毎回新しく作られるオブジェクトを依存に入れ、監査ログAPIを無限に呼び続けた（commit `e0b71b2`）。
- 開発モードの effect 二重実行で、URLから読んだスキーマが即座に消えた。以後、画面テストを `StrictMode` で包む方針にした（commit `b4ad190`）。**6代目でも最初からこの方針でよい。**

### 3.6 その他

- `providedRuntime` にした tomcat が `spring-web` を全構成から除外し実行時に落ちる。`runtimeOnly` が正解。所有者が原因を言い当て、後日AIが戻そうとしたときも止めた（audit:397, 477）。
- WAR に画面を同梱すると、直リンクが500、静的ファイルが401になる。両方の手当てが要る（commit `726b436` `865ee1d`）。
- ライセンス表記のコメントがそのままメール本文に載った（commit `945a362`）。
- `mysql` クライアントの既定文字コードで初期データが文字化け。先頭に `SET NAMES utf8mb4;`（commit `1837ca0`）。
- 入力値を全部文字列のまま対象DBへ渡す設計（U7 `business-rules.md` 3節）。MM5 も同様に画面から文字列を送っており、型変換の処理はどちらにも無い。PostgreSQL では数値・日付列の更新や比較が型不一致になる恐れがある [推測。未検証]。**6代目で最初に実機確認すべき点。**

---

## 4. 所有者の好み・方針（発言つき）

### アーキテクチャ
- **機能で分け、依存は一方向。** 「groupがpermissionのドメインロジックを知っている、というのは避けた方が良さそう」（audit:1498）、「グループはパーミッションと別のfeatureとして扱った方が良い…backendも同様」（audit:1434）、「この構成でパッケージ間の循環参照は発生しないという理解で合っていますか？」（audit:860）
- **既製の標準的な形に寄せる。** JDBC の ResultSet を引き合いに出す（audit:2263）、「JavaMailSenderの設定ってありませんでしたっけ？」（audit:285）、「Jacksonのマッパを使いたい」（audit:1498）、`@CacheEvict` の活用。自前で書く前に Spring 標準を確認する。
- **一般利用者向けAPIのパスは管理用と分ける。** 「一般ユーザ用のAPIはrdbms-connections以外にしたい」（audit:2484）。管理画面は `/admin` を前置する規約（audit:532）。
- **命名に厳しい。** `TokenGenerator` は混乱するので改名（audit:588）、`page` という名前への違和感（audit:2263）、`OBJECT_MAPPER` は他と揃わない（audit:4382）。
- **一貫性を重視。** 「アプリとしての整合性を考えると」（audit:4820）、1か所だけ違うAPI配置を見つけて統一（audit:1410）。
- **不要なものは消す。** dev プロファイルの点検と削除（audit:3149）。
- 期間の設定は `10m`・`3h` のような形で統一（audit:501）。色・サイズは別ファイルの変数に（audit:205）。

### 仕様・UI
- **SQLが分かる人に制限をかけすぎない。** ビルダーの範囲外も手入力で実行可（audit:3994）。JDBC の追加パラメータも指定可（audit:788）。
- **SQLの使い回しを重視。** スキーマなしのSQLを維持（audit:4769）。
- **画面にIDを出さない・打たせない。**（audit:5512）
- **現在の状態が見えること。** 「現在どう設定されているかがわからないのは改善点」（audit:5709）
- 見た目は「エンタープライズ・堅実」。紺＋真鍮色、見出しは明朝、数値は等幅（audit:5620、`MM2:F/styles/design-tokens.css`）。MM5 のテーマにも明朝の選択肢があり、好みとして続いている [推測]。
- 未決の宿題: 「**メタデータは全員に見えても良いような気がしている**」→ 保留（audit:788）。B-3 とあわせて6代目で聞くべき。

### 進め方
- 推奨案とその理由を出せば判断が速い。「推奨は？」「推奨の理由に納得です」（audit:4820-4910）。
- 理由の無い一般論や冗長な記述を嫌う。「不要だと思う」（audit:4014）、「これ以上の記述が必要ですか？」（audit:1418）。
- 小さい単位でコミットし、区切りごとに続行を確認する（audit:668, 1614）。ただし「ここで中断」を記録するだけのコミットが U3 を中心に17件あり、記録の負担は小さくなかった [推測]。
- 軽い修正は設計工程を省き、調査→修正→検証→記録で済ませる合意がある（audit:5470）。

---

## 5. 6代目の要件に書き足すべきこと

MM5 の要件（`02-functional-requirements.md`）を基準にすると**漏れる**もの:

1. 接続は全画面共通の「現在の接続」とし、画面ごとのセレクタを持たない（B-1）
2. クエリビルダーは、読み取り権限のある表・列を**選択肢から**組み立てる。自由入力の文字列連結では要件を満たさないと明記（A-1）
3. 履歴から再実行・保存・ビルダー編集へ移れる（A-4。MM2 要件 5.8 から脱落）
4. 他人の非公開クエリは履歴でも SQL・名前・パラメータを伏せる（A-5。MM5 の BR-12 と逆）
5. クエリ結果のページング（A-8。MM2 要件 5.7 から脱落）
6. 利用者に見せる接続・スキーマと実行対象スキーマは、その人の権限で絞る（B-3）
7. 未反映の変更は、ページ移動で失わない。失うなら必ず確認する（B-6）
8. 反映の失敗理由を利用者に伝える（C-3）。失敗も監査に残す（D-1）
9. テーブル画面は URL で直接開ける（B-4）

所有者に確認したい点:
- 任意SQLの実行に、テーブル・列の権限を適用するか（MM2 は「適用しない・後で再検討」、MM5 は論点にすらなっていない）
- 構造情報（表名・列名）を全利用者に見せてよいか（MM2 で保留のまま）
- 他人の非公開クエリの履歴は、MM2 の決定どおり伏せるでよいか
