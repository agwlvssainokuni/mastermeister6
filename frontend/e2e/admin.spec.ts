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
import { expect, test } from '@playwright/test'
import {
  createConnection,
  expectAccessible,
  grantAll,
  login,
  resetPreferences,
  setAppearance,
  watchErrors,
} from './helpers'

test.beforeEach(({ request }) => resetPreferences(request))
test.afterEach(async ({ request }) => {
  await setAppearance(request, 'blue', 'sans')
  await resetPreferences(request)
})

test('監査の記録を絞り込み、変える前と後を見る', async ({ page, request }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, '監査の確かめ')
  await grantAll(request, connection)
  await page.goto('/admin/audit')
  await login(page)
  const list = page.getByRole('table', { name: '監査' })
  await expect(list.getByRole('row').nth(1)).toContainText('ログイン')
  await expectAccessible(page)

  await page.getByRole('combobox', { name: '接続' }).selectOption('監査の確かめ')
  await page.getByRole('combobox', { name: '種類' }).selectOption('権限の変更')
  await expect(list.getByRole('row')).toHaveCount(4)
  await list.getByRole('row').last().getByRole('button', { name: '詳細' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('table', { name: '変更' }).getByRole('row').last()).toHaveText('未設定変える')
  await expect(dialog.getByText('admin@example.com').first()).toBeVisible()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '閉じる' }).last().click()

  // 実行したクエリは、SQL も読める
  await page.goto(`/c/${connection}/query`)
  await page.getByRole('tab', { name: 'SQL' }).click()
  await page.getByRole('textbox', { name: 'SQL' }).fill('SELECT 42 AS answer')
  await page.getByRole('button', { name: '実行', exact: true }).click()
  await expect(page.getByRole('table', { name: '結果' })).toContainText('42')
  await page.getByRole('link', { name: '監査' }).click()
  await page.getByRole('combobox', { name: '種類' }).selectOption('クエリの実行')
  await list.getByRole('row').nth(1).getByRole('button', { name: '詳細' }).click()
  await expect(dialog.getByText('SELECT 42 AS answer')).toBeVisible()
  expect(errors).toEqual([])
})

test('外観を選ぶとその場で試せ、保存すると、ログインの前の画面にも効く', async ({ page, request }) => {
  const errors = watchErrors(page)
  const html = page.locator('html')
  await page.goto('/admin/appearance')
  await login(page)
  await page.getByLabel('緑').check()
  await expect(html).toHaveAttribute('data-brand', 'green')
  // 保存しないで離れると、元に戻る
  await page.getByRole('link', { name: 'ホーム' }).click()
  await expect(html).toHaveAttribute('data-brand', 'blue')

  await page.getByRole('link', { name: '外観' }).click()
  await page.getByLabel('紫').check()
  await page.getByLabel('明朝').check()
  await page.getByRole('button', { name: '保存する' }).click()
  await expect(page.getByText('外観を保存しました。')).toBeVisible()
  await page.goto('/logout')
  await expect(page.getByRole('button', { name: 'ログイン' })).toBeVisible()
  await expect(html).toHaveAttribute('data-brand', 'purple')
  await expect(html).toHaveAttribute('data-font-family', 'serif')

  // どの色とテーマの組み合わせでも、文字が読める
  await login(page)
  for (const theme of ['light', 'dark'] as const) {
    // oxlint-disable-next-line no-await-in-loop
    await resetPreferences(request, { theme })
    // oxlint-disable-next-line no-await-in-loop
    await page.goto('/admin/appearance')
    for (const brand of ['青', '緑', '紫', '橙']) {
      // oxlint-disable-next-line no-await-in-loop
      await page.getByLabel(brand).check()
      // oxlint-disable-next-line no-await-in-loop
      await expectAccessible(page)
    }
  }
  expect(errors).toEqual([])
})

test('ダークテーマで、すべての主な画面の文字が読める（UI-042）', async ({ page, request }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, 'ダークテーマの確かめ')
  await grantAll(request, connection)
  await resetPreferences(request, { theme: 'dark' })
  await page.goto('/login')
  await login(page)
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  const table = 'schema=sales&table=tasks'
  for (const path of [
    '/',
    `/c/${connection}/data`,
    `/c/${connection}/data/table?${table}`,
    `/c/${connection}/data/structure?${table}`,
    `/c/${connection}/query`,
    `/c/${connection}/saved-queries`,
    `/c/${connection}/history`,
    '/me/preferences',
    '/me/password',
    '/admin/users',
    '/admin/invitations',
    '/admin/groups',
    '/admin/connections',
    `/admin/permissions?connection=${connection}`,
    `/admin/customization?connection=${connection}`,
    '/admin/audit',
  ]) {
    // oxlint-disable-next-line no-await-in-loop
    await page.goto(path)
    // oxlint-disable-next-line no-await-in-loop
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
    // oxlint-disable-next-line no-await-in-loop
    await expect(page.getByText('読み込んでいます')).toHaveCount(0)
    // oxlint-disable-next-line no-await-in-loop
    await expectAccessible(page)
  }
  expect(errors).toEqual([])
})
