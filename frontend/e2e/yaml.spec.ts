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
import { expect, test } from '@playwright/test'
import { ADMIN, createConnection, expectAccessible, login, resetPreferences, watchErrors } from './helpers'

test.beforeEach(({ request }) => resetPreferences(request))

test('グループに権限を付け、YAML で書き出し、誤りを直して取り込む', async ({ page, request }) => {
  const errors = watchErrors(page)
  const connection = await createConnection(request, 'YAML の確かめ')
  await page.goto('/admin/groups')
  await login(page)

  // グループを作り、自分を入れる
  await page.getByRole('button', { name: 'グループを作る' }).click()
  await page.getByRole('dialog').getByLabel('名前').fill('営業')
  await page.getByRole('dialog').getByRole('button', { name: '保存する' }).click()
  const group = page.getByRole('row', { name: /営業/ })
  await group.getByRole('button', { name: '利用者' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('氏名かメールアドレスで絞り込む').fill('ADMIN')
  await dialog.getByLabel(new RegExp(ADMIN.email)).check()
  await dialog.getByRole('button', { name: '選んだ 1 人を入れる' }).click()
  await expect(dialog.getByRole('button', { name: '外す' })).toBeVisible()
  await expectAccessible(page)
  await dialog.getByRole('button', { name: '閉じる' }).click()
  await expect(group).toContainText('1 人')

  // グループに権限を付ける。本人の実効の値に、グループから来たことが出る
  await page.goto(`/admin/permissions?connection=${connection}`)
  await page.getByLabel('だれの権限か').selectOption({ label: 'グループ: 営業' })
  await page.getByLabel('sales の設定', { exact: true }).selectOption('READ')
  await page.getByLabel('sales.orders の行の追加').selectOption('ALLOW')
  await expect(page.getByText('「sales.orders」の権限を保存しました。')).toBeVisible()
  await page.getByLabel('だれの権限か').selectOption({ label: `利用者: ${ADMIN.email}` })
  await expect(page.getByText('グループ「営業」の、スキーマ「sales」の設定').first()).toBeVisible()

  // 書き出す
  const downloading = page.waitForEvent('download')
  await page.getByRole('button', { name: 'YAML 出力' }).click()
  const download = await downloading
  expect(download.suggestedFilename()).toBe('permissions-YAML の確かめ.yaml')
  const yaml = await readFile(await download.path(), 'utf8')
  expect(yaml).toBe(`version: 1
users: []
groups:
  - name: 営業
    permissions:
      - {schema: sales, primary: READ}
      - {schema: sales, table: orders, create: true}
`)

  // 誤りのあるファイルは、場所と理由を出して止める
  const choose = async (text: string) => {
    await dialog.getByLabel('ファイル').setInputFiles({
      name: 'permissions.yaml',
      mimeType: 'application/yaml',
      buffer: Buffer.from(text),
    })
    await dialog.getByRole('button', { name: '調べる' }).click()
  }
  await page.getByRole('button', { name: 'YAML 取込' }).click()
  await choose(yaml.replace('READ', 'WRITE').replace('営業', '無いグループ'))
  await expect(dialog.getByText('ファイルに 2 件の誤りがあります。')).toBeVisible()
  await expect(dialog.getByRole('row', { name: /groups\[0\]\.permissions\[0\]\.primary/ })).toContainText(
    '正しい形で入力してください。',
  )
  await expectAccessible(page)

  // 直したファイルは、変わるところを見てから置き換える。無い名前は警告になる
  await choose(
    `${yaml.replace('primary: READ', 'primary: UPDATE')}      - {schema: sales, table: old_orders, primary: READ}\n`,
  )
  await expect(dialog.getByText('増える 1 件・変わる 1 件・消える 0 件（変わらない 1 件）')).toBeVisible()
  await expect(dialog.getByText('取り込んだ構造に無い名前が 1 件あります')).toBeVisible()
  await expect(dialog.getByRole('row', { name: /^変わる/ })).toContainText('設定: 変える')
  await expectAccessible(page)
  await dialog.getByRole('button', { name: 'すべて置き換える' }).click()
  await expect(page.getByText('権限を置き換えました。')).toBeVisible()
  await expect(page.getByRole('row', { name: /^sales\b/ }).first()).toContainText('変える')

  // 対象の無い設定を消す
  const orphans = page.getByRole('table', { name: '対象が無くなった権限' })
  await expect(orphans.getByText('sales.old_orders')).toBeVisible()
  await orphans.getByRole('checkbox').check()
  await page.getByRole('button', { name: '選んだ 1 件を消す' }).click()
  await page.getByRole('alertdialog').getByRole('button', { name: '消す' }).click()
  await expect(orphans).toHaveCount(0)

  // 構造を見て、外部キーの参照先へ移る
  await page.goto(`/c/${connection}/data/table?schema=sales&table=orders`)
  await page.getByRole('link', { name: '構造' }).click()
  await expect(page.getByRole('heading', { name: 'orders の構造' })).toBeVisible()
  await expect(page.getByRole('row', { name: /^amount/ })).toContainText(/\(12, 2\)/)
  await expectAccessible(page)
  await page.getByRole('table', { name: '外部キー' }).getByRole('link', { name: 'sales.customers' }).click()
  await expect(page.getByRole('heading', { name: 'customers の構造' })).toBeVisible()

  // グループを消すと、見えなくなる
  await page.goto('/admin/groups')
  await group.getByRole('button', { name: '消す' }).click()
  await expect(page.getByText('所属 1 人と、権限の設定 2 件も消えます。戻せません。')).toBeVisible()
  await page.getByRole('alertdialog').getByRole('button', { name: '消す' }).click()
  await expect(page.getByText('グループはまだありません。')).toBeVisible()
  await page.goto(`/c/${connection}/data`)
  await expect(page.getByText('対象が無いか、見る権限がありません。')).toBeVisible()
  expect(errors.filter((message) => !message.includes('404'))).toEqual([])
})
