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
import type { ColumnDefinition, RowPage, TableDefinition } from '../api/types'
import { fakeApi, problem, USER, type Handler } from '../test/fakeApi'

const column = (name: string, changes: Partial<ColumnDefinition> = {}): ColumnDefinition => ({
  name,
  label: null,
  remarks: null,
  typeName: 'x',
  valueType: 'STRING',
  maxLength: null,
  precision: null,
  scale: null,
  nullable: true,
  hasDefault: false,
  autoNumber: false,
  primaryKey: false,
  required: false,
  widget: 'TEXT',
  options: [],
  validations: [],
  updateRestriction: null,
  insertRestriction: null,
  reference: null,
  ...changes,
})
const DEFINITION: TableDefinition = {
  version: 'v1',
  schema: 'sales',
  name: 'orders',
  label: null,
  remarks: '注文',
  view: false,
  createRestriction: null,
  requiredNotEditable: 0,
  deleteRestriction: null,
  columns: [
    column('id', {
      valueType: 'INTEGER',
      widget: 'NUMBER',
      primaryKey: true,
      autoNumber: true,
      nullable: false,
      updateRestriction: 'PRIMARY_KEY',
    }),
    column('note', { remarks: '備考' }),
    column('status', {
      widget: 'SELECT',
      label: { ja: '状態', en: 'Status' },
      options: [
        { value: 'NEW', label: { ja: '新規', en: 'New' } },
        { value: 'DONE', label: { ja: '完了', en: 'Done' } },
      ],
    }),
    column('at', { valueType: 'DATETIME_TZ', widget: 'DATETIME' }),
  ],
}
const ROWS: RowPage = {
  items: [
    {
      key: { id: '1' },
      rowVersion: 'r1',
      values: { id: '1', note: null, status: 'NEW', at: '2026-12-27T00:30:00Z' },
      truncated: [],
    },
    { key: { id: '2' }, rowVersion: 'r2', values: { id: '2', note: '', status: 'DONE', at: null }, truncated: [] },
  ],
  page: 1,
  size: 50,
  total: 120,
  definitionVersion: 'v1',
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
    case '/api/public-settings':
      return {
        status: 200,
        body: { passwordMinLength: 12, mailAvailable: true, appearance: { brand: 'green', fontFamily: 'sans' } },
      }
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
    conditions: [],
    where: '',
    orderBy: '',
    sort: [{ column: 'note', descending: true }],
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
  const press = async () => user.click(await screen.findByRole('button', { name: /^note ?備考/ }))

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

it('招待のリンクから登録すると、メールアドレスの入ったログインの画面へ移る（USR-014）', async () => {
  const user = userEvent.setup()
  let attempts = 0
  const sent = await open('/register#token=abc123', (request) => {
    if (request.path === '/api/registration/verify') {
      return { status: 200, body: { email: 'jiro@example.com', language: 'en' } }
    }
    if (request.path === '/api/registration/complete') {
      return attempts++ === 0
        ? problem(400, 'VALIDATION_FAILED', { fieldErrors: [{ field: 'password', reason: 'TOO_COMMON' }] })
        : { status: 204 }
    }
    return server(request)
  })

  // 招待の言語で出し、アドレス欄からトークンを消す
  await user.type(await screen.findByLabelText(/^Name/), 'Jiro')
  expect(window.location.hash).toBe('')
  await user.type(screen.getByLabelText(/^Password/), 'password1234')
  await user.type(screen.getByLabelText(/^Confirm/), 'password1234')
  await user.click(screen.getByRole('button', { name: 'Register' }))
  expect(await screen.findByText('Commonly used passwords are not allowed.')).toBeInstanceOf(HTMLElement)
  await user.click(screen.getByRole('button', { name: 'Register' }))

  expect(await screen.findByText('Your registration is complete. Sign in to continue.')).toBeInstanceOf(HTMLElement)
  expect(screen.getByLabelText<HTMLInputElement>('Email address').value).toBe('jiro@example.com')
  expect(sent.findLast((request) => request.path === '/api/registration/complete')?.body).toEqual({
    token: 'abc123',
    displayName: 'Jiro',
    password: 'password1234',
    passwordConfirmation: 'password1234',
    language: 'en',
  })
})

it('使えないリンクでは、入力欄を出さずに理由を伝える', async () => {
  await open('/password-reset#token=used', (request) =>
    request.path === '/api/password-reset/verify' ? problem(404, 'NOT_FOUND') : server(request),
  )

  expect(await screen.findByText('このリンクは使えません')).toBeInstanceOf(HTMLElement)
  expect(screen.queryByRole('button', { name: 'パスワードを変える' })).toBeNull()
})

it('保存してある言語とテーマで表示し、変えると保存する（USR-030）', async () => {
  const user = userEvent.setup()
  const saved = { ...USER, language: 'en' as const, theme: 'dark' as const }
  const sent = await open('/', (request) => {
    if (request.path === '/api/auth/session/refresh')
      return { status: 200, body: { accessToken: 'token', user: saved } }
    if (request.path === '/api/me/preferences') return { status: 200, body: { ...saved, ...(request.body as object) } }
    return server(request)
  })

  expect(await screen.findByRole('heading', { name: 'Home' })).toBeInstanceOf(HTMLElement)
  expect(document.documentElement.dataset['theme']).toBe('dark')
  await user.click(screen.getByRole('button', { name: 'Menu of 佐藤 花子' }))
  await user.click(screen.getByRole('menuitem', { name: '日本語' }))

  expect(await screen.findByRole('heading', { name: 'ホーム' })).toBeInstanceOf(HTMLElement)
  // 変えた項目だけを送る。別の端末で変えた値を、古い値に戻さないため
  expect(sent.find((request) => request.method === 'PUT')?.body).toEqual({ language: 'ja' })
})

const applied = (sent: { path: string; body: unknown }[]) =>
  sent.filter((request) => request.path.endsWith('/records/apply')).map((request) => request.body)

it('変えたセルだけを、読んだときの版を付けて反映し、断られたらセルに理由を出す（REC-020〜023）', async () => {
  const user = userEvent.setup()
  let attempts = 0
  const sent = await open(
    URL_ORDERS,
    signedIn(false, ({ path }) => {
      if (!path.endsWith('/records/apply')) return undefined
      return attempts++ === 0
        ? problem(400, 'VALIDATION_FAILED', {
            rowErrors: [{ index: 0, column: 'note', reason: 'TOO_LONG', current: null }],
          })
        : { status: 200, body: { created: 1, updated: 1, deleted: 1 } }
    }),
  )
  const table = await screen.findByRole('table', { name: 'orders の行' })
  const [first, second] = within(table).getAllByRole('row').slice(1) as [HTMLElement, HTMLElement]

  // NULL のセルを開いて閉じただけでは、変えたことにならない
  await user.click(within(first).getByRole('button', { name: /noteを編集/ }))
  await user.keyboard('{Enter}')
  expect(screen.queryByText(/^未反映/)).toBeNull()

  await user.click(within(first).getByRole('button', { name: /noteを編集/ }))
  await user.type(screen.getByLabelText('note'), 'abc{Enter}')
  await user.click(within(first).getByRole('button', { name: /状態を編集/ }))
  await user.selectOptions(screen.getByRole('combobox', { name: '状態' }), '完了')
  await user.click(within(second).getByRole('button', { name: '削除' }))
  await user.click(screen.getByRole('button', { name: '行を追加' }))
  expect(screen.getByText('未反映: 追加 1・変更 1・削除 1')).toBeInstanceOf(HTMLElement)

  await user.click(screen.getByRole('button', { name: '反映する' }))
  await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '反映する' }))
  expect(applied(sent)[0]).toEqual({
    schema: 'sales',
    table: 'orders',
    definitionVersion: 'v1',
    changes: [
      { operation: 'DELETE', key: { id: '2' }, rowVersion: 'r2', values: {} },
      { operation: 'UPDATE', key: { id: '1' }, rowVersion: 'r1', values: { note: 'abc', status: 'DONE' } },
      { operation: 'CREATE', values: {} },
    ],
  })
  // 番号 0 は、削除する行のこと
  expect(await screen.findByText('1 行に誤りがあり、反映できませんでした')).toBeInstanceOf(HTMLElement)
  expect(within(second).getByText('長すぎます。')).toBeInstanceOf(HTMLElement)

  await user.click(screen.getByRole('button', { name: '反映する' }))
  await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '反映する' }))
  expect(await screen.findByText('追加 1・変更 1・削除 1 を反映しました。')).toBeInstanceOf(HTMLElement)
  expect(screen.queryByText(/^未反映/)).toBeNull()
}, 60_000)

it('未反映の変更があると、ほかへ移る前に確かめる。並べ替えでは確かめず、変更も残る', async () => {
  const user = userEvent.setup()
  await open(URL_ORDERS, signedIn(false))
  const table = await screen.findByRole('table', { name: 'orders の行' })
  await user.click(within(table).getAllByRole('button', { name: '削除' })[0]!)

  await user.click(within(table).getByRole('button', { name: /^note ?備考/ }))
  expect(window.location.search).toContain('sort=note')
  expect(screen.getByText('未反映: 追加 0・変更 0・削除 1')).toBeInstanceOf(HTMLElement)

  await user.click(screen.getByRole('link', { name: 'テーブルの一覧' }))
  await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: 'とどまる' }))
  expect(window.location.pathname).toBe('/c/7/data/table')

  // ログアウトでも確かめる
  await user.click(screen.getByRole('button', { name: '佐藤 花子 のメニュー' }))
  await user.click(screen.getByRole('menuitem', { name: 'ログアウト' }))
  await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '捨てて移る' }))
  await vi.waitFor(() => expect(window.location.pathname).toBe('/logout'))
}, 60_000)

it('条件の誤りは、どの条件かを示し、入力欄は残す（REC-011・REC-013）', async () => {
  const user = userEvent.setup()
  const sent = await open(
    URL_ORDERS,
    signedIn(false, ({ path, body }) =>
      path.endsWith('/records/search') && (body as { where: string }).where !== ''
        ? problem(400, 'SQL_REJECTED', { reason: 'UNKNOWN_COLUMN', token: 'salary' })
        : undefined,
    ),
  )
  await screen.findByRole('table', { name: 'orders の行' })
  await user.click(screen.getByRole('button', { name: '手入力の条件を使う' }))
  await user.type(screen.getByLabelText('手入力の条件'), 'salary > 1')
  expect(sent.filter((request) => request.path.endsWith('/records/search'))).toHaveLength(1)
  await user.click(screen.getByRole('button', { name: '絞り込む' }))

  expect(await screen.findByText(/SQL_REJECTED の説明 \(salary\)/)).toBeInstanceOf(HTMLElement)
  expect(screen.getByLabelText<HTMLInputElement>('手入力の条件').value).toBe('salary > 1')
  await user.click(screen.getByRole('button', { name: '「手入力の条件」の条件を外す' }))
  expect(await screen.findByRole('table', { name: 'orders の行' })).toBeInstanceOf(HTMLElement)
}, 60_000)

it('参照先から検索して選ぶと、いっしょに入る列にも値が入る。変えられない列は、今の値で絞る（REC-030・REC-031）', async () => {
  const user = userEvent.setup()
  const reference = { columns: ['region', 'customer'], schema: 'sales', table: 'customers', label: null, remarks: null }
  const definition: TableDefinition = {
    ...DEFINITION,
    columns: [
      DEFINITION.columns[0]!,
      column('region', { updateRestriction: 'NO_PERMISSION', reference }),
      column('customer', { reference }),
    ],
  }
  const row = {
    key: { id: '1' },
    rowVersion: 'r1',
    values: { id: '1', region: 'JP', customer: 'C001' },
    truncated: [],
  }
  const sent = await open(
    URL_ORDERS,
    signedIn(false, ({ path }) => {
      if (path.endsWith('/tables/definition')) return { status: 200, body: definition }
      if (path.endsWith('/records/search')) return { status: 200, body: { ...ROWS, items: [row], total: 1 } }
      if (path.endsWith('/references/search')) {
        const shown = { label: null, remarks: null, valueType: 'STRING' }
        return {
          status: 200,
          body: {
            columns: [
              { ...shown, name: 'region', sets: 'region' },
              { ...shown, name: 'code', sets: 'customer' },
              { ...shown, name: 'name', sets: null },
            ],
            rows: [
              ['JP', 'C001', '山田商店'],
              ['JP', 'C014', '鈴木工業'],
            ],
            page: 1,
            hasNext: false,
          },
        }
      }
      return undefined
    }),
  )
  const table = await screen.findByRole('table', { name: 'orders の行' })
  await user.click(within(table).getByRole('button', { name: /customerを編集/ }))
  await user.clear(screen.getByRole('textbox', { name: 'customer' }))
  await user.type(screen.getByRole('textbox', { name: 'customer' }), '鈴木')
  await user.click(screen.getByRole('button', { name: 'customerを選ぶ' }))

  const dialog = await screen.findByRole('dialog')
  // 打っていた文字を、検索に引き継ぐ
  expect(within(dialog).getByLabelText<HTMLInputElement>('検索').value).toBe('鈴木')
  await user.click(await within(dialog).findByRole('button', { name: 'C014 を選ぶ' }))
  expect(sent.find((request) => request.path.endsWith('/references/search'))?.body).toEqual({
    schema: 'sales',
    table: 'orders',
    column: 'customer',
    fixed: { region: 'JP' },
    text: '鈴木',
    page: 1,
  })
  expect(within(table).getByText('鈴木工業')).toBeInstanceOf(HTMLElement)

  await user.click(screen.getByRole('button', { name: '反映する' }))
  await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: '反映する' }))
  expect((applied(sent)[0] as { changes: unknown[] }).changes).toEqual([
    { operation: 'UPDATE', key: { id: '1' }, rowVersion: 'r1', values: { customer: 'C014' } },
  ])
}, 60_000)

const CONNECTIONS = [
  { id: 7, name: '販売管理' },
  { id: 8, name: '在庫管理' },
]
const twoConnections: Handler = ({ path }) =>
  path === '/api/connections' ? { status: 200, body: CONNECTIONS } : undefined

it('未反映の変更があると、接続を切り替える前に確かめ、やめると元のまま（UI-002）', async () => {
  const user = userEvent.setup()
  await open(URL_ORDERS, signedIn(false, twoConnections))
  const table = await screen.findByRole('table', { name: 'orders の行' })
  await user.click(within(table).getAllByRole('button', { name: '削除' })[0]!)
  await user.click(screen.getByRole('button', { name: /販売管理/ }))
  await user.click(screen.getByRole('menuitem', { name: '在庫管理' }))
  await user.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: 'とどまる' }))

  expect(window.location.pathname).toBe('/c/7/data/table')
  expect(screen.getByText('未反映: 追加 0・変更 0・削除 1')).toBeInstanceOf(HTMLElement)
}, 60_000)

it('変えたまま別のテーブルを開こうとすると確かめ、捨てずには移れない（REC-020）', async () => {
  const user = userEvent.setup()
  await open(
    '/c/7/data/table?schema=sales&table=customers',
    signedIn(false, ({ path }) =>
      path === '/api/connections/7/tables'
        ? {
            status: 200,
            body: [{ schema: 'sales', name: 'orders', label: null, remarks: null, view: false, operations: [] }],
          }
        : undefined,
    ),
  )
  await screen.findByRole('table', { name: 'orders の行' })
  await user.click(screen.getByRole('link', { name: 'テーブルの一覧' }))
  await user.click(await screen.findByRole('link', { name: 'orders' }))
  const table = await screen.findByRole('table', { name: 'orders の行' })
  await user.click(within(table).getAllByRole('button', { name: '削除' })[0]!)

  // 「戻る」で、前に見ていた別のテーブルへ
  window.history.go(-2)
  const dialog = await screen.findByRole('alertdialog')
  await user.click(within(dialog).getByRole('button', { name: 'とどまる' }))
  await vi.waitFor(() => expect(window.location.search).toContain('table=orders'))
  expect(screen.getByText('未反映: 追加 0・変更 0・削除 1')).toBeInstanceOf(HTMLElement)
}, 60_000)

it('見る権限だけのテーブルでは、足す・消す・直すができず、理由が分かる（UI-005）', async () => {
  const definition: TableDefinition = {
    ...DEFINITION,
    createRestriction: 'NO_PERMISSION',
    deleteRestriction: 'NO_PERMISSION',
    columns: DEFINITION.columns.map((entry) => ({ ...entry, updateRestriction: 'NO_PERMISSION' as const })),
  }
  await open(
    URL_ORDERS,
    signedIn(false, ({ path }) =>
      path.endsWith('/tables/definition') ? { status: 200, body: definition } : undefined,
    ),
  )
  const table = await screen.findByRole('table', { name: 'orders の行' })

  expect(screen.getByRole<HTMLButtonElement>('button', { name: '行を追加' }).disabled).toBe(true)
  for (const button of within(table).getAllByRole<HTMLButtonElement>('button', { name: '削除' })) {
    expect(button.disabled).toBe(true)
    expect(button.title).toBe('権限が無いため')
  }
  expect(within(table).queryAllByRole('button', { name: /を編集/ })).toEqual([])
  expect(screen.getByText(/行は追加できません.*権限が無いため|権限が無いため.*追加/)).toBeInstanceOf(HTMLElement)
})

it('英語の画面では、カスタマイズ定義の英語の表示名を出す（REC-052）', async () => {
  await open(URL_ORDERS, (request) =>
    request.path === '/api/auth/session/refresh'
      ? { status: 200, body: { accessToken: 'token', user: { ...USER, language: 'en' } } }
      : server(request),
  )
  const table = await screen.findByRole('table', { name: /orders/ })

  expect(within(table).getByRole('columnheader', { name: /Status/ })).toBeInstanceOf(HTMLElement)
  expect(within(table).getByText('New')).toBeInstanceOf(HTMLElement)
  expect(within(table).queryByText('新規')).toBeNull()
})

it('接続を切り替えると、同じ種類の画面へ移る（UI-002）', async () => {
  const user = userEvent.setup()
  await open('/c/7/history', signedIn(false, twoConnections))
  await user.click(await screen.findByRole('button', { name: /販売管理/ }))
  await user.click(screen.getByRole('menuitem', { name: '在庫管理' }))
  await vi.waitFor(() => expect(window.location.pathname).toBe('/c/8/history'))
}, 60_000)
