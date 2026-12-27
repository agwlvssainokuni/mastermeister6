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
import { AxeBuilder } from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'

const ADMIN = { email: 'admin@example.com', password: 'e2e-admin-passphrase' }

/** 画面の誤りと、CSP に止められた読み込みを見逃さない */
function watchErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    // API の 400 と 401 は、入力の誤りとログインの前に出るもので、画面の誤りではない
    const expected = message.location().url.includes('/api/') && /status of 40[01]/.test(message.text())
    if (message.type() === 'error' && !expected) {
      errors.push(`${message.text()} ${message.location().url}`)
    }
  })
  return errors
}

async function login(page: Page) {
  await page.getByLabel('メールアドレス').fill(ADMIN.email)
  await page.getByLabel('パスワード').fill(ADMIN.password)
  await page.getByRole('button', { name: 'ログイン' }).click()
}

async function expectAccessible(page: Page) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa'])
    .analyze()
  expect(violations.map(({ id, nodes }) => ({ id, targets: nodes.map((node) => node.target) }))).toEqual([])
}

test('接続を登録して、取り込んで、権限を付けると、行を見られる', async ({ page }) => {
  const errors = watchErrors(page)
  await page.goto('/')
  await expect(page).toHaveURL('/login')
  await expectAccessible(page)
  await login(page)
  await expect(page.getByText('使える接続がありません')).toBeVisible()
  await expectAccessible(page)

  // 接続を登録する
  await page.getByRole('link', { name: '接続', exact: true }).click()
  await page.getByRole('button', { name: '接続を追加' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '保存する' }).click()
  await expect(dialog.getByText('入力してください。')).not.toHaveCount(0)
  await dialog.getByLabel('名前', { exact: false }).first().fill('販売管理')
  await dialog.getByLabel('種類').selectOption('H2')
  await dialog.getByLabel('データベース名').fill('mem:sales')
  await dialog.getByLabel('ホスト').fill('localhost')
  await dialog.getByLabel('ポート').fill('19092')
  await dialog.getByLabel('DB の利用者').fill('sa')
  await dialog.getByLabel('パスワード').fill('wrong')
  await dialog.getByRole('button', { name: '接続を試す' }).click()
  await expect(dialog.getByText('利用者かパスワードが正しくありません。')).toBeVisible()
  await dialog.getByLabel('パスワード').fill('test')
  await dialog.getByRole('button', { name: '接続を試す' }).click()
  await expect(dialog.getByText('つながりました')).toBeVisible()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '保存する' }).click()

  // 取り込む
  await page.getByRole('button', { name: '取り込む' }).click()
  await expect(dialog.getByText('テーブル 2 件・列 8 件を取り込みました。')).toBeVisible()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '権限を付ける' }).click()

  // 自分に権限を付ける
  await page.getByLabel('だれの権限か').selectOption({ label: `利用者: ${ADMIN.email}` })
  await page.getByLabel('sales の設定', { exact: true }).selectOption('READ')
  await expect(page.getByText('スキーマ「sales」の設定')).toHaveCount(2)
  await page.getByRole('button', { name: 'sales.customers を開閉' }).click()
  await page.getByLabel('sales.customers.phone の設定').selectOption('NONE')
  await expect(page.getByRole('row', { name: /phone/ }).getByText('この行の設定')).toBeVisible()
  await expectAccessible(page)

  // 行を見る
  await page.getByRole('link', { name: 'データ' }).click()
  await page.getByRole('link', { name: 'customers' }).click()
  const customers = page.getByRole('table', { name: 'customers の行' })
  await expect(customers.getByText('山田商店')).toBeVisible()
  await expect(customers.getByText('phone')).toHaveCount(0)
  await page.getByRole('link', { name: 'テーブルの一覧' }).click()
  await page.getByRole('link', { name: 'orders' }).click()
  await expect(page.getByText('1–50 / 120 件')).toBeVisible()
  await expect(page.getByText('2026-12-27 09:30:00').first()).toBeVisible()
  await expectAccessible(page)

  await page.getByRole('button', { name: /^amount/ }).click()
  await page.getByRole('button', { name: /^amount/ }).click()
  await expect(page.getByRole('row').nth(1)).toContainText('12000.50')
  await page.getByRole('button', { name: '次へ' }).click()
  await expect(page.getByText('51–100 / 120 件')).toBeVisible()

  // 再読み込みしても、ログインも表示も続く
  await page.reload()
  await expect(page.getByText('51–100 / 120 件')).toBeVisible()
  await expect(page.getByRole('row').nth(1)).toContainText('7000.50')

  // 英語とダークテーマ
  await page.getByRole('button', { name: `${ADMIN.email} のメニュー` }).click()
  await page.getByRole('menuitem', { name: 'English' }).click()
  await expect(page.getByText('51–100 of 120')).toBeVisible()
  await expect(page.locator('body')).not.toContainText(/[\u3040-\u30ff]/)
  await page.getByRole('button', { name: `Menu of ${ADMIN.email}` }).click()
  await page.getByRole('menuitem', { name: 'Use the dark theme' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await expectAccessible(page)

  // ログアウトすると、戻っても見えない
  const url = page.url()
  await page.getByRole('button', { name: `Menu of ${ADMIN.email}` }).click()
  await page.getByRole('menuitem', { name: 'Sign out' }).click()
  await expect(page).toHaveURL('/login')
  await page.goto(url)
  await expect(page).toHaveURL(/\/login\?next=/)
  expect(errors).toEqual([])
})
