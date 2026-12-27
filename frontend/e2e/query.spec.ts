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
import { readFile } from 'node:fs/promises'
import { expect, test, type Page } from '@playwright/test'
import { createConnection, expectAccessible, grantAll, login, resetPreferences, watchErrors } from './helpers'

test.beforeEach(({ request }) => resetPreferences(request))

const result = (page: Page) => page.getByRole('table', { name: '結果' })
const tab = (page: Page, name: RegExp | string) => page.getByRole('tab', { name })
const item = (page: Page, n: number) => page.getByRole('group', { name: `${n} 番目` })

test('ビルダーで組み立てて実行し、SQL を直し、保存して、履歴から開き直す', async ({ page, request }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, 'クエリの確かめ')
  await grantAll(request, connection)
  await page.goto(`/c/${connection}/query`)
  await login(page)
  await expect(page.getByRole('heading', { name: 'クエリ', exact: true })).toBeVisible()

  // テーブルを選んでつなぐ。外部キーから、つなぐ条件が入る
  await page.getByRole('button', { name: '＋ テーブルを選ぶ' }).click()
  await expect(item(page, 1).getByLabel('テーブル')).toHaveValue('customers')
  await page.getByRole('button', { name: '＋ テーブルをつなぐ' }).click()
  await expect(item(page, 2).getByLabel('テーブル')).toHaveValue('orders')
  await expect(item(page, 2).getByLabel('左の列')).toHaveValue('["c","code"]')
  await expect(item(page, 2).getByLabel('右の列')).toHaveValue('["o","customer_code"]')

  // 列と集計。まとめていない列があると知らせる
  await tab(page, /^列/).click()
  await page.getByRole('button', { name: '＋ 列' }).click()
  await item(page, 1).getByLabel('列', { exact: true }).selectOption('["c","name"]')
  await page.getByRole('button', { name: '＋ 列' }).click()
  await item(page, 2).getByLabel('集計').selectOption('件数')
  await item(page, 2).getByLabel('見出し').fill('件数')
  await expect(page.getByText('集計していない列（c.name）')).toBeVisible()
  await expect(page.getByRole('button', { name: '実行', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: 'まとめて足す' }).click()

  // 実行のときに入れる条件
  await tab(page, /^条件/).click()
  await page.getByRole('button', { name: '＋ 条件' }).click()
  await item(page, 1).getByLabel('列', { exact: true }).selectOption('["o","amount"]')
  await item(page, 1).getByLabel('比べ方').selectOption('以上')
  await item(page, 1).getByLabel('値の種類').selectOption('実行時に入れる')
  await expect(page.getByText('まだ足りないところがあります。')).toBeVisible()
  await item(page, 1).getByLabel('パラメータの名前').fill('min')
  await expect(page.locator('pre')).toContainText('WHERE "o"."amount" >= :min')
  await expect(page.getByLabel('min の型')).toHaveValue('DECIMAL')
  await expectAccessible(page)

  await page.getByLabel('min の値').fill('多い')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(page.getByText('正しい形で入力してください。')).toBeVisible()
  await page.getByLabel('min の値').fill('6000')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(result(page).getByRole('row', { name: /山田商店/ })).toContainText('30')
  await expect(page.getByText('1–2 行目（これで全部）')).toBeVisible()
  await expectAccessible(page)

  // SQL で直す。使えない書き方は、実行の前に分かる
  await tab(page, 'SQL').click()
  const editor = page.getByRole('textbox', { name: 'SQL' })
  const built = await editor.inputValue()
  await editor.fill('SELECT * FROM "sales"."orders"; DELETE FROM "sales"."orders"')
  await expect(page.getByText('文を2つ以上書くことはできません')).toBeVisible()
  await expectAccessible(page)
  await editor.fill('SELECT "no_such" FROM "orders"')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(page.getByText(/no_such/).last()).toBeVisible()
  await editor.fill(`${built.replace('>= :min', '>= :min OR "o"."note" = :note')}\nORDER BY 1`)
  await page.getByRole('button', { name: 'ビルダーで開く' }).click()
  await expect(page.getByText('「OR」のところが、ビルダーでは表せない書き方です。')).toBeVisible()
  await expect(editor).toHaveValue(/OR "o"."note" = :note/)
  // ビルダーの前の内容は、そのまま残る
  await tab(page, 'ビルダー').click()
  await expect(page.locator('pre')).toHaveText(built)
  await tab(page, 'SQL').click()
  await editor.fill(`${built}\nORDER BY "件数" DESC LIMIT 1`)
  await page.getByRole('button', { name: 'ビルダーで開く' }).click()
  await expect(tab(page, '並び (1)')).toBeVisible()
  await expect(page.locator('pre')).toContainText('ORDER BY COUNT(*) DESC')

  // 保存して、保存したとおりに実行する
  await page.getByRole('button', { name: '名前を付けて保存' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('名前').fill('顧客ごとの件数')
  await dialog.getByLabel('全員').check()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '保存する' }).click()
  await expect(page.getByText('保存クエリ「顧客ごとの件数」')).toBeVisible()
  await expect(editor).toHaveAttribute('readonly', '')
  await page.getByLabel('min の値').fill('0')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(result(page).getByRole('row')).toHaveCount(2)
  await page.getByRole('button', { name: 'CSV 出力' }).click()
  const downloading = page.waitForEvent('download')
  await dialog.getByRole('button', { name: '出力する' }).click()
  const download = await downloading
  expect(download.suggestedFilename()).toMatch(/^顧客ごとの件数-/)
  expect(await readFile(await download.path(), 'utf8')).toMatch(/^\uFEFFname,件数\r\n.+,60\r\n$/)

  // 一覧から開いて上書きする
  await page.getByRole('link', { name: '保存クエリ' }).click()
  const saved = page.getByRole('row', { name: /顧客ごとの件数/ })
  await expect(saved).toContainText('1 回')
  await expectAccessible(page)
  await saved.getByRole('link').click()
  await page.getByRole('button', { name: '編集して実行' }).click()
  await editor.fill((await editor.inputValue()).replace('LIMIT 1', 'LIMIT 2'))
  await page.getByRole('button', { name: '名前を付けて保存' }).click()
  await dialog.getByRole('button', { name: '保存する' }).click()
  await expect(editor).toHaveValue(/LIMIT 2/)
  await expect(page.getByText('保存したとおりに実行します。')).toBeVisible()

  // 履歴から、値の入った状態で開き直す
  await page.getByRole('link', { name: '履歴' }).click()
  const history = page.getByRole('table', { name: '履歴' })
  await expect(history.getByRole('row')).toHaveCount(4)
  await expect(history.getByText('SQL の誤り')).toBeVisible()
  await expectAccessible(page)
  await page.getByLabel('結果').selectOption('成功')
  await page.getByLabel('種類').selectOption('直接')
  await expect(history.getByRole('row')).toHaveCount(2)
  await history.getByRole('button', { name: '詳細' }).click()
  await expect(dialog.getByRole('row', { name: ':min 小数 6000' })).toBeVisible()
  await dialog.getByRole('link', { name: 'もう一度開く' }).click()
  await expect(page.getByLabel('min の値')).toHaveValue('6000')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(result(page).getByRole('row', { name: /山田商店/ })).toContainText('30')

  // 廃止すると一覧から消え、戻せる
  await page.getByRole('link', { name: '保存クエリ' }).click()
  await saved.getByRole('button', { name: '廃止' }).click()
  await page.getByRole('alertdialog').getByRole('button', { name: '廃止' }).click()
  await expect(page.getByText('当たる保存クエリはありません。')).toBeVisible()
  await page.getByLabel('廃止したもの').check()
  await saved.getByRole('button', { name: '元に戻す' }).click()
  await expect(page.getByText('「顧客ごとの件数」を元に戻しました。')).toBeVisible()
  expect(errors.filter((error) => !error.includes('400'))).toEqual([])
})
