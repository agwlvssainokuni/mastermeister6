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
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, expect, it, vi } from 'vitest'
import { fakeApi, problem, USER, type Handler } from '../test/fakeApi'

const DEFINITION = {
  schema: 'sales',
  name: 'orders',
  remarks: '注文',
  view: false,
  createRestriction: null,
  deleteRestriction: null,
  columns: [
    { name: 'id', valueType: 'INTEGER', primaryKey: true, remarks: null },
    { name: 'note', valueType: 'STRING', primaryKey: false, remarks: '備考' },
    { name: 'at', valueType: 'DATETIME_TZ', primaryKey: false, remarks: null },
  ],
}
const ROWS = {
  items: [
    { key: { id: '1' }, values: { id: '1', note: null, at: '2026-12-27T00:30:00Z' }, truncated: [] },
    { key: { id: '2' }, values: { id: '2', note: '', at: null }, truncated: [] },
  ],
  page: 1,
  size: 50,
  total: 120,
}

let password = ''
const server: Handler = ({ path, body }) => {
  switch (path) {
    case '/api/auth/session/refresh':
      return problem(401, 'REFRESH_FAILED')
    case '/api/auth/login':
      password = (body as { password: string }).password
      return password === 'correct'
        ? { status: 200, body: { accessToken: 'token', user: USER } }
        : problem(401, 'AUTHENTICATION_FAILED')
    case '/api/connections':
      return { status: 200, body: [{ id: 7, name: '販売管理' }] }
    case '/api/connections/7/tables/definition':
      return { status: 200, body: DEFINITION }
    case '/api/connections/7/records/search':
      return { status: 200, body: ROWS }
    default:
      return undefined
  }
}

/** ログインの状態を引き継がないよう、アプリごと読み込み直す */
async function open(url: string, handler: Handler = server) {
  window.history.replaceState(null, '', url)
  const sent = fakeApi(handler)
  const { startSession } = await import('../api/client')
  const { App } = await import('./App')
  void startSession()
  render(<App />)
  return sent
}

beforeEach(() => {
  vi.resetModules()
  vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener() {}, removeEventListener() {} }))
})

const URL_ORDERS = '/c/7/data/table?schema=sales&table=orders'

it('共有された URL を開くと、ログインの後に同じ画面が出る（UI-042）', async () => {
  const user = userEvent.setup()
  const sent = await open(`${URL_ORDERS}&sort=note&dir=desc&page=2`)

  await user.type(await screen.findByLabelText('メールアドレス'), 'hanako@example.com')
  await user.type(screen.getByLabelText('パスワード'), 'wrong')
  await user.click(screen.getByRole('button', { name: 'ログイン' }))
  expect(await screen.findByText('AUTHENTICATION_FAILED の説明')).toBeInstanceOf(HTMLElement)
  expect(screen.getByLabelText<HTMLInputElement>('パスワード').value).toBe('')

  await user.type(screen.getByLabelText('パスワード'), 'correct')
  await user.click(screen.getByRole('button', { name: 'ログイン' }))

  const table = await screen.findByRole('table', { name: 'orders の行' })
  expect(window.location.search).toBe('?schema=sales&table=orders&sort=note&dir=desc&page=2')
  expect(sent.findLast((request) => request.path.endsWith('/records/search'))?.body).toEqual({
    schema: 'sales',
    table: 'orders',
    sort: [{ column: 'note', direction: 'DESC' }],
    page: 2,
    size: 50,
  })
  expect(within(table).getAllByText('NULL')).toHaveLength(2)
  expect(within(table).getByText('（空の文字）')).toBeInstanceOf(HTMLElement)
  // USER のタイムゾーン（Asia/Tokyo）で出す
  expect(within(table).getByText('2026-12-27 09:30:00')).toBeInstanceOf(HTMLElement)
})

const signedIn =
  (admin: boolean, extra: Handler = () => undefined): Handler =>
  (request) =>
    extra(request) ??
    (request.path === '/api/auth/session/refresh'
      ? { status: 200, body: { accessToken: 'token', user: { ...USER, admin } } }
      : server(request))

it('列の見出しを押すたびに、昇順・降順・並べ替えなしの順に変わる', async () => {
  const user = userEvent.setup()
  await open(URL_ORDERS, signedIn(false))
  const press = async () => user.click(await screen.findByRole('button', { name: /^note/ }))

  await press()
  expect(window.location.search).toContain('&sort=note')
  await press()
  expect(window.location.search).toContain('&sort=note&dir=desc')
  await press()
  expect(window.location.search).toBe('?schema=sales&table=orders')
})

it('管理者でなければ、管理のメニューも画面も出さない', async () => {
  await open('/admin/connections', signedIn(false))

  expect(await screen.findByRole('heading', { name: '画面が見つかりません' })).toBeInstanceOf(HTMLElement)
  expect(screen.queryByText('管理')).toBeNull()
})

it('使える接続が無いときは、管理者に頼むよう案内する', async () => {
  await open(
    '/',
    signedIn(false, ({ path }) => (path === '/api/connections' ? { status: 200, body: [] } : undefined)),
  )

  expect(await screen.findByText('使える接続がありません')).toBeInstanceOf(HTMLElement)
  expect(screen.queryByRole('link', { name: 'データ' })).toBeNull()
})

it('一覧を読めなかったら、理由と「もう一度」を出す', async () => {
  const user = userEvent.setup()
  let broken = true
  await open(
    URL_ORDERS,
    signedIn(false, ({ path }) =>
      broken && path.endsWith('/records/search')
        ? problem(503, 'TARGET_DB_UNAVAILABLE', { traceId: 'abc' })
        : undefined,
    ),
  )

  expect(await screen.findByText('番号: abc')).toBeInstanceOf(HTMLElement)
  broken = false
  await user.click(screen.getByRole('button', { name: 'もう一度' }))

  expect(await screen.findByRole('table', { name: 'orders の行' })).toBeInstanceOf(HTMLElement)
})
