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
import { expect, test, type Locator, type Page } from '@playwright/test'
import { ADMIN, createConnection, expectAccessible, grantAll, login, resetPreferences, watchErrors } from './helpers'

test.beforeEach(({ request }) => resetPreferences(request))

const YAML = `version: 1
tables:
  - schema: sales
    table: tasks
    label: {ja: 作業, en: Tasks}
    columns:
      - column: title
        label: {ja: 題名, en: Title}
      - column: status
        label: {ja: 状態, en: Status}
        options:
          - {value: NEW, label: {ja: 未着手, en: New}}
          - {value: DONE, label: {ja: 完了, en: Done}}
      - column: points
        validations:
          - {type: RANGE, max: 100, message: {ja: 100 以下で入れてください, en: Enter 100 or less}}
      - column: owner_code
        readOnly: true
`

const grid = (page: Page) => page.getByRole('table', { name: 'tasks の行' })
/** 題名で行を探す。題名は、変えていないものを使う */
const row = (page: Page, title: string) =>
  grid(page)
    .getByRole('row')
    .filter({ has: page.getByText(title, { exact: true }) })

async function editCell(page: Page, title: string, column: string, value: string) {
  await row(page, title)
    .getByRole('button', { name: `${column}を編集` })
    .click()
  await grid(page).getByRole('textbox', { name: column }).fill(value)
  await page.keyboard.press('Enter')
}

async function apply(page: Page) {
  await page.getByRole('button', { name: '反映する' }).click()
  await page.getByRole('alertdialog').getByRole('button', { name: '反映する' }).click()
}

test('絞り込み、まとめて編集し、誤りと同時編集を直して反映する', async ({ page, request, browser }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, '編集の確かめ')
  await grantAll(request, connection)

  // 表示の調整を取り込む
  await page.goto(`/admin/customization?connection=${connection}`)
  await login(page)
  await page.getByRole('button', { name: 'YAML 取込' }).click()
  const dialog = page.getByRole('dialog')
  await dialog
    .getByLabel('ファイル')
    .setInputFiles({ name: 'c.yaml', mimeType: 'application/yaml', buffer: Buffer.from(YAML) })
  await dialog.getByRole('button', { name: '調べる' }).click()
  await expect(dialog.getByRole('row', { name: /sales\.tasks/ })).toContainText('owner_code, points, status, title')
  await expectAccessible(page)
  await dialog.getByRole('button', { name: 'すべて置き換える' }).click()
  await expect(page.getByRole('row', { name: /sales\.tasks/ })).toContainText('作業')

  // 絞り込む。選択肢の列は、表示名で選ぶ
  await page.goto(`/c/${connection}/data`)
  await page.getByRole('link', { name: '作業' }).click()
  await expect(page.getByText('1–50 / 60 件')).toBeVisible()
  await page.getByRole('button', { name: '＋ 条件を足す' }).click()
  await page.getByLabel('列', { exact: true }).selectOption('状態')
  await page.getByLabel('値', { exact: true }).selectOption('完了')
  await page.getByRole('button', { name: '手入力の条件を使う' }).click()
  await page.getByLabel('手入力の条件', { exact: true }).fill('points > 30')
  await page.getByRole('button', { name: '絞り込む' }).click()
  await expect(page.getByText('1–10 / 10 件')).toBeVisible()
  await expectAccessible(page)
  await page.reload()
  await expect(page.getByText('1–10 / 10 件')).toBeVisible()
  await page.getByRole('button', { name: '「手入力の条件」の条件を外す' }).click()
  await page.getByRole('button', { name: '「状態」の条件を外す' }).click()
  await expect(page.getByText('1–50 / 60 件')).toBeVisible()

  // いろいろな型のセルを変える
  await editCell(page, '作業2', 'points', '200')
  await row(page, '作業2').getByRole('button', { name: '状態を編集' }).click()
  await grid(page).getByRole('combobox', { name: '状態' }).selectOption('完了')
  await row(page, '作業2').getByRole('button', { name: 'doneを編集' }).click()
  await row(page, '作業2').getByRole('button', { name: 'dueを編集' }).click()
  await grid(page).getByLabel('due', { exact: true }).fill('2027-01-31')
  await page.keyboard.press('Enter')
  await row(page, '作業2').getByRole('button', { name: 'started_atを編集' }).click()
  await grid(page).getByLabel('started_at', { exact: true }).fill('2027-01-31T08:00:00')
  await page.keyboard.press('Enter')
  await expect(row(page, '作業2')).toContainText('2027-01-31 08:00:00')
  await editCell(page, '作業2', 'ticket', '0B0C0D0E-0000-4000-8000-0000000000FF')
  // 行を足す・消す
  await row(page, '作業3').getByRole('button', { name: '削除' }).click()
  await page.getByRole('button', { name: '行を追加' }).click()
  // 別のページの行も一緒に
  await page.getByRole('button', { name: '次へ' }).click()
  await editCell(page, '作業55', 'points', '1')
  await expect(page.getByText('未反映: 追加 1・変更 2・削除 1')).toBeVisible()
  await expectAccessible(page)

  // 誤りは、決めた文言でセルに出る
  await apply(page)
  await expect(page.getByText('2 行に誤りがあり、反映できませんでした')).toBeVisible()
  await expect(grid(page).getByText('入力してください。')).toBeAttached()
  await page.getByRole('button', { name: '一覧を見る' }).click()
  await expect(dialog.getByText('points: 100 以下で入れてください')).toBeVisible()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '閉じる' }).last().click()

  // 直して反映する。題名が重なると、対象DB が断る
  await page.getByRole('button', { name: '前へ' }).click()
  await editCell(page, '作業2', 'points', '20')
  const added = grid(page).getByRole('row').nth(1)
  await added.getByRole('button', { name: '題名を編集' }).click()
  await grid(page).getByRole('textbox', { name: '題名' }).fill('作業4')
  await page.keyboard.press('Enter')
  await apply(page)
  await expect(page.getByText('1 行に誤りがあり、反映できませんでした')).toBeVisible()
  await expect(added.getByText('同じものがすでにあります。')).toBeAttached()
  await added.getByRole('button', { name: '題名を編集' }).click()
  await grid(page).getByRole('textbox', { name: '題名' }).fill('新しい作業')
  await page.keyboard.press('Enter')

  // その間に、別の人が同じ行を変える
  const other = await browser.newContext({ locale: 'ja-JP', timezoneId: 'Asia/Tokyo' })
  const second = await other.newPage()
  await second.goto(`/c/${connection}/data/table?schema=sales&table=tasks`)
  await login(second)
  await second
    .getByRole('row')
    .filter({ has: second.getByText('作業2', { exact: true }) })
    .getByRole('button', { name: '詳細' })
    .click()
  await second.getByRole('dialog').getByLabel('body').fill('別の人が書いた\n2行目')
  await second.getByRole('dialog').getByRole('button', { name: '閉じる' }).last().click()
  await apply(second)
  await expect(second.getByText('追加 0・変更 1・削除 0 を反映しました。')).toBeVisible()
  await other.close()

  await apply(page)
  const conflict = page.getByRole('alertdialog')
  await expect(conflict.getByText('ほかの人が先に変えています')).toBeVisible()
  await expect(conflict.getByRole('row', { name: /^body/ })).toContainText('別の人が書いた')
  await expect(conflict.getByRole('row', { name: /^points/ })).toContainText('20')
  await expectAccessible(page)
  await conflict.getByRole('button', { name: '今の値に自分の変更を重ねる' }).click()
  await apply(page)
  await expect(page.getByText('追加 1・変更 2・削除 1 を反映しました。')).toBeVisible()

  // 両方の変更が残っている
  const changed = row(page, '作業2')
  await expect(changed).toContainText('別の人が書いた')
  await expect(changed).toContainText('完了')
  await expect(changed).toContainText('true')
  await expect(changed).toContainText('2027-01-31 08:00:00')
  await expect(row(page, '作業3')).toHaveCount(0)
  await page.goto(
    `/c/${connection}/data/table?${new URLSearchParams({ schema: 'sales', table: 'tasks', where: "title IN ('新しい作業', '作業55')" })}`,
  )
  await expect(page.getByText('1–2 / 2 件')).toBeVisible()
  await expect(row(page, '新しい作業')).toContainText('未着手')

  // 長い文字は、詳細で全文を読んで直す
  await page.goto(`/c/${connection}/data/table?schema=sales&table=tasks`)
  await row(page, '作業1').getByRole('button', { name: 'bodyを編集' }).click()
  await expect(dialog.getByLabel('body')).toHaveValue('長い説明。'.repeat(300))
  await expect(dialog.getByText('管理者が読み取り専用にしているため')).toBeVisible()
  await expectAccessible(page)
  await dialog.getByLabel('body').fill('短い説明')
  await dialog.getByRole('button', { name: '閉じる' }).last().click()

  // 未反映のまま離れようとすると、確かめる
  await page.getByRole('link', { name: 'ホーム' }).click()
  const leave = page.getByRole('alertdialog')
  await expect(leave.getByText('未反映の変更があります')).toBeVisible()
  await leave.getByRole('button', { name: 'とどまる' }).click()
  await expect(row(page, '作業1')).toContainText('短い説明')
  await page.getByRole('link', { name: 'ホーム' }).click()
  await leave.getByRole('button', { name: '捨てて移る' }).click()
  await expect(page.getByRole('heading', { name: 'ホーム' })).toBeVisible()
  expect(errors).toEqual([])
})

test('編集できない表では、足すことも消すこともできず、理由が分かる', async ({ page, request }) => {
  const connection = await createConnection(request, '見るだけの確かめ')
  await grantAll(request, connection)
  await page.goto(`/c/${connection}/data/table?schema=sales&table=memos`)
  await login(page)
  await expect(page.getByText('行は削除できません（主キーが無いため）。')).toBeVisible()
  const memos = page.getByRole('table', { name: 'memos の行' })
  await expect(memos.getByText('主キーの無い表')).toBeVisible()
  await expect(memos.getByRole('button', { name: '削除' })).toHaveCount(0)
  await expect(memos.getByRole('button', { name: /を編集/ })).toHaveCount(0)
  // 主キーが無くても、行を足すことはできる
  await expect(page.getByRole('button', { name: '行を追加' })).toBeEnabled()

  await page.goto(`/c/${connection}/data/table?schema=sales&table=open_tasks`)
  await expect(page.getByText('ビューのため').first()).toBeVisible()
  await expect(page.getByRole('button', { name: '行を追加' })).toBeDisabled()
  await expect(page.getByRole('button', { name: /を編集/ })).toHaveCount(0)
  await expectAccessible(page)
})

/** 押したい所に当たるまで Tab を押す。マウスを使わずに届くことも確かめる */
async function tabTo(page: Page, target: Locator) {
  await expect(target).toBeVisible()
  for (let i = 0; i < 100; i++) {
    // oxlint-disable-next-line no-await-in-loop
    if (await target.evaluate((element) => element === document.activeElement)) return
    // oxlint-disable-next-line no-await-in-loop
    await page.keyboard.press('Tab')
  }
  throw new Error(`Tab で届かない: ${target}`)
}

test('キーボードだけで、ログインして、セルを直して反映できる（UI-042）', async ({ page, request }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, 'キーボードの確かめ')
  await grantAll(request, connection)
  await page.goto(`/c/${connection}/data/table?schema=sales&table=customers`)
  await tabTo(page, page.getByLabel('メールアドレス'))
  await page.keyboard.type(ADMIN.email)
  await tabTo(page, page.getByLabel('パスワード'))
  await page.keyboard.type(ADMIN.password)
  await page.keyboard.press('Enter')

  const customer = page.getByRole('table', { name: 'customers の行' }).getByRole('row', { name: /C002/ })
  await tabTo(page, customer.getByRole('button', { name: 'phoneを編集' }))
  await page.keyboard.press('Enter')
  await page.keyboard.type('03-0000-0002')
  await page.keyboard.press('Enter')
  await tabTo(page, page.getByRole('button', { name: '反映する' }))
  await page.keyboard.press('Enter')
  await tabTo(page, page.getByRole('alertdialog').getByRole('button', { name: '反映する' }))
  await page.keyboard.press('Enter')
  await expect(page.getByText('追加 0・変更 1・削除 0 を反映しました。')).toBeVisible()
  await expect(customer).toContainText('03-0000-0002')
  expect(errors).toEqual([])
})
