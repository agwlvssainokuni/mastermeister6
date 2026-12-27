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
import { expect, type APIRequestContext, type Page } from '@playwright/test'

export const ADMIN = { email: 'admin@example.com', password: 'e2e-admin-passphrase' }

/** 画面の誤りと、CSP に止められた読み込みを見逃さない */
export function watchErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    // API の 400・409・401 は、入力の誤りとログインの前に出るもので、画面の誤りではない
    const expected = message.location().url.includes('/api/') && /status of (400|401|409)/.test(message.text())
    if (message.type() === 'error' && !expected) {
      errors.push(`${message.text()} ${message.location().url}`)
    }
  })
  return errors
}

export async function login(page: Page, { email, password } = ADMIN) {
  await page.getByLabel('メールアドレス').fill(email)
  await page.getByLabel('パスワード').fill(password)
  await page.getByRole('button', { name: 'ログイン' }).click()
}

export async function expectAccessible(page: Page) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa'])
    .analyze()
  expect(violations.map(({ id, nodes }) => ({ id, targets: nodes.map((node) => node.target) }))).toEqual([])
}

async function authorize(request: APIRequestContext) {
  const login = await request.post('/api/auth/login', { data: ADMIN })
  const { accessToken } = (await login.json()) as { accessToken: string }
  return { Authorization: `Bearer ${accessToken}` }
}

/** 言語やテーマはサーバーに残るため、前のテストが変えたものを戻す。 */
export async function resetPreferences(
  request: APIRequestContext,
  changes: { theme?: 'light' | 'dark'; language?: 'ja' | 'en' } = {},
): Promise<void> {
  const response = await request.put('/api/me/preferences', {
    headers: await authorize(request),
    data: { displayName: ADMIN.email, language: 'ja', theme: 'light', fontSize: 'md', timeZone: '', ...changes },
  })
  expect(response.ok()).toBe(true)
}

/** 対象DB の見本（e2e/seed.sql）を接続として登録し、取り込む。画面の操作を確かめたいもの以外の用意に使う。 */
export async function createConnection(request: APIRequestContext, name: string): Promise<number> {
  const headers = await authorize(request)
  const created = await request.post('/api/admin/connections', {
    headers,
    data: {
      name,
      type: 'H2',
      host: 'localhost',
      port: 19092,
      database: 'mem:sales',
      schemas: [],
      parameters: [],
      username: 'sa',
      password: 'test',
    },
  })
  expect(created.status()).toBe(201)
  const { id } = (await created.json()) as { id: number }
  expect((await request.post(`/api/admin/connections/${id}/import`, { headers })).ok()).toBe(true)
  return id
}

/** 管理者自身に、sales のすべての権限を付ける。 */
export async function grantAll(request: APIRequestContext, connection: number): Promise<void> {
  const headers = await authorize(request)
  const subjects = (await (await request.get('/api/admin/permission-subjects', { headers })).json()) as {
    type: string
    id: number
    email: string | null
  }[]
  const admin = subjects.find((subject) => subject.email === ADMIN.email)
  for (const [field, value] of [
    ['PRIMARY', 'UPDATE'],
    ['CREATE', 'ALLOW'],
    ['DELETE', 'ALLOW'],
  ]) {
    const response = await request.put(`/api/admin/connections/${connection}/permissions`, {
      headers,
      data: { subject: { type: 'USER', id: admin?.id }, scopes: [{ schema: 'sales' }], field, value },
    })
    expect(response.status()).toBe(204)
  }
}

/** すべての接続を無効にし、使える接続が無い状態にする。ほかのテストは自分の接続を作るので、困らない */
export async function deactivateAll(request: APIRequestContext): Promise<void> {
  const headers = await authorize(request)
  const connections = (await (await request.get('/api/admin/connections', { headers })).json()) as {
    id: number
    active: boolean
  }[]
  for (const { id } of connections.filter((connection) => connection.active)) {
    // oxlint-disable-next-line no-await-in-loop
    expect((await request.post(`/api/admin/connections/${id}/deactivate`, { headers })).ok()).toBe(true)
  }
}

/** アプリ全体の外観を変える。変えたテストは、必ず元に戻す */
export async function setAppearance(request: APIRequestContext, brand: string, fontFamily: string): Promise<void> {
  const response = await request.put('/api/admin/appearance', {
    headers: await authorize(request),
    data: { brand, fontFamily },
  })
  expect(response.ok()).toBe(true)
}
