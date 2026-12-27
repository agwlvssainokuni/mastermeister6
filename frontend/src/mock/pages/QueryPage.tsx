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

import './QueryPage.css'
import {
  Alert,
  Button,
  Checkbox,
  FormField,
  Icon,
  Modal,
  RadioGroup,
  Select,
  Tabs,
  Textarea,
  TextInput,
  useToast,
} from 'make-you-chic-ui'
import { useMemo, useState, type ReactNode } from 'react'
import { DataGrid } from '../../components/DataGrid'

const TABLES: Record<string, { label: string; columns: string[] }> = {
  orders: {
    label: '注文',
    columns: ['id', 'status', 'customer_code', 'amount', 'ordered_at', 'delivery_date', 'express', 'note'],
  },
  customers: { label: '顧客', columns: ['code', 'name', 'city', 'phone'] },
  order_items: { label: '注文の明細', columns: ['order_id', 'line_no', 'product_id', 'quantity', 'price'] },
  products: { label: '商品', columns: ['id', 'name', 'category', 'price'] },
}
const FOREIGN_KEYS: Record<string, string> = {
  'orders.customer_code': 'customers.code',
  'order_items.order_id': 'orders.id',
  'order_items.product_id': 'products.id',
}
const OPERATORS = ['=', '<>', '<', '<=', '>', '>=', 'LIKE', 'IN', 'BETWEEN', 'IS NULL', 'IS NOT NULL']
const OPERATOR_LABEL: Record<string, string> = {
  '=': '等しい',
  '<>': '等しくない',
  '<': 'より小さい',
  '<=': '以下',
  '>': 'より大きい',
  '>=': '以上',
  LIKE: '含む',
  IN: 'どれか',
  BETWEEN: '範囲',
  'IS NULL': '空（NULL）',
  'IS NOT NULL': '空でない',
}
const FUNCTIONS = ['', 'COUNT', 'SUM', 'AVG', 'MIN', 'MAX']

interface TableRef {
  id: number
  join: 'INNER' | 'LEFT' | 'RIGHT' | null
  table: string
  alias: string
  left: string
  right: string
}
interface Item {
  id: number
  fn: string
  column: string
  as: string
}
interface Cond {
  id: number
  fn: string
  column: string
  op: string
  kind: 'literal' | 'param'
  value: string
}
interface Order {
  id: number
  fn: string
  column: string
  direction: 'ASC' | 'DESC'
}

let seq = 100
const nextId = () => ++seq
const expr = (fn: string, column: string) => (fn ? `${fn}(${column})` : column)

function literal(value: string) {
  return /^-?\d+(\.\d+)?$/.test(value) ? value : `'${value.replaceAll("'", "''")}'`
}
function condition(c: Cond) {
  const left = expr(c.fn, c.column)
  if (c.op.startsWith('IS')) return `${left} ${c.op}`
  if (c.op === 'BETWEEN')
    return `${left} BETWEEN ${c.kind === 'param' ? `:${c.value}_from AND :${c.value}_to` : '1 AND 10'}`
  const value = c.kind === 'param' ? `:${c.value}` : literal(c.value)
  if (c.op === 'IN')
    return `${left} IN (${
      c.kind === 'param'
        ? value
        : c.value
            .split(',')
            .map((v) => literal(v.trim()))
            .join(', ')
    })`
  if (c.op === 'LIKE') return `${left} LIKE ${c.kind === 'param' ? value : `'%${c.value}%'`}`
  return `${left} ${c.op} ${value}`
}

/** 1行の中の欄。size で幅を決める。 */
function Cell({ size, children }: { size?: 'name' | 'fn' | 'join' | 'alias' | 'free'; children: ReactNode }) {
  return <div className={`query-cell${size ? ` query-cell--${size}` : ''}`}>{children}</div>
}

/** 1項目1行の並び。順番を入れ替え、外すことができる。 */
function Rows<T extends { id: number }>(props: {
  items: T[]
  onChange: (items: T[]) => void
  render: (item: T, update: (patch: Partial<T>) => void) => ReactNode
  addLabel: string
  onAdd: () => void
  extra?: ReactNode
  empty: string
}) {
  const move = (index: number, by: number) => {
    const next = [...props.items]
    const [item] = next.splice(index, 1)
    next.splice(index + by, 0, item!)
    props.onChange(next)
  }
  return (
    <div className="query-items">
      {props.items.length === 0 && <span className="mock-muted">{props.empty}</span>}
      {props.items.map((item, index) => (
        <div key={item.id} className="query-item">
          {props.render(item, (patch) =>
            props.onChange(props.items.map((x) => (x.id === item.id ? { ...x, ...patch } : x))),
          )}
          <div className="query-item-actions">
            <Button size="sm" variant="ghost" aria-label="上へ" disabled={index === 0} onClick={() => move(index, -1)}>
              <Icon name="chevron-up" size={14} />
            </Button>
            <Button
              size="sm"
              variant="ghost"
              aria-label="下へ"
              disabled={index === props.items.length - 1}
              onClick={() => move(index, 1)}
            >
              <Icon name="chevron-down" size={14} />
            </Button>
            <Button
              size="sm"
              variant="ghost"
              aria-label="外す"
              onClick={() => props.onChange(props.items.filter((x) => x.id !== item.id))}
            >
              <Icon name="close" size={14} />
            </Button>
          </div>
        </div>
      ))}
      <div className="query-item query-item--add">
        <Button size="sm" variant="secondary" onClick={props.onAdd}>
          {props.addLabel}
        </Button>
        {props.extra}
      </div>
    </div>
  )
}

export function QueryPage() {
  const toast = useToast()
  const [mode, setMode] = useState(0)
  const [tables, setTables] = useState<TableRef[]>([
    { id: 1, join: null, table: 'orders', alias: 'o', left: '', right: '' },
    { id: 2, join: 'INNER', table: 'customers', alias: 'c', left: 'o.customer_code', right: 'c.code' },
  ])
  const [select, setSelect] = useState<Item[]>([
    { id: 3, fn: '', column: 'c.city', as: '' },
    { id: 4, fn: 'COUNT', column: 'o.id', as: '件数' },
    { id: 5, fn: 'SUM', column: 'o.amount', as: '合計' },
  ])
  const [distinct, setDistinct] = useState(false)
  const [where, setWhere] = useState<Cond[]>([
    { id: 6, fn: '', column: 'o.status', op: '<>', kind: 'literal', value: 'CANCELLED' },
    { id: 7, fn: '', column: 'o.ordered_at', op: '>=', kind: 'param', value: 'from' },
  ])
  const [groupBy, setGroupBy] = useState<{ id: number; column: string }[]>([{ id: 8, column: 'c.city' }])
  const [having, setHaving] = useState<Cond[]>([])
  const [orderBy, setOrderBy] = useState<Order[]>([{ id: 9, fn: 'SUM', column: 'o.amount', direction: 'DESC' }])
  const [limit, setLimit] = useState('')
  const [offset, setOffset] = useState('')
  const [handSql, setHandSql] = useState<string | null>(null)
  const [refused, setRefused] = useState<string | null>(null)
  const [schema, setSchema] = useState('sales')
  const [params, setParams] = useState<Record<string, { type: string; value: string }>>({
    from: { type: 'DATETIME', value: '2026-10-01 00:00:00' },
  })
  const [ran, setRan] = useState(false)
  const [saving, setSaving] = useState(false)
  const [visibility, setVisibility] = useState('PRIVATE')

  const columns = useMemo(() => tables.flatMap((t) => TABLES[t.table]!.columns.map((c) => `${t.alias}.${c}`)), [tables])
  const columnOptions = columns.map((c) => ({ value: c, label: c }))
  const functionOptions = FUNCTIONS.map((f) => ({ value: f, label: f || '（そのまま）' }))
  const aggregated = select.some((s) => s.fn) || groupBy.length > 0
  const missing = aggregated
    ? [...new Set(select.filter((s) => !s.fn).map((s) => s.column))].filter((c) => !groupBy.some((g) => g.column === c))
    : []

  const builtSql = useMemo(() => {
    const lines = [`SELECT${distinct ? ' DISTINCT' : ''}`]
    lines.push(
      select.map((s) => `  ${expr(s.fn, s.column)}${s.as ? ` AS "${s.as}"` : ''}`).join(',\n') ||
        '  （列を選んでください）',
    )
    for (const t of tables) {
      lines.push(
        t.join ? `${t.join} JOIN ${t.table} ${t.alias} ON ${t.left} = ${t.right}` : `FROM ${t.table} ${t.alias}`,
      )
    }
    if (where.length) lines.push(`WHERE ${where.map(condition).join('\n  AND ')}`)
    if (groupBy.length) lines.push(`GROUP BY ${groupBy.map((g) => g.column).join(', ')}`)
    if (having.length) lines.push(`HAVING ${having.map(condition).join('\n  AND ')}`)
    if (orderBy.length)
      lines.push(`ORDER BY ${orderBy.map((o) => `${expr(o.fn, o.column)} ${o.direction}`).join(', ')}`)
    if (limit) lines.push(`LIMIT ${limit}`)
    if (offset) lines.push(`OFFSET ${offset}`)
    return lines.join('\n')
  }, [tables, select, distinct, where, groupBy, having, orderBy, limit, offset])
  const sql = handSql ?? builtSql
  const names = [
    ...new Set([...sql.replace(/'(?:[^']|'')*'/g, '').matchAll(/(?<!:):([A-Za-z_][A-Za-z0-9_]*)/g)].map((m) => m[1]!)),
  ]

  const addTable = () => {
    const used = new Set(tables.map((t) => t.table))
    for (const [from, to] of Object.entries(FOREIGN_KEYS)) {
      const [fromTable, fromColumn] = from.split('.') as [string, string]
      const [toTable, toColumn] = to.split('.') as [string, string]
      const add =
        used.has(toTable) && !used.has(fromTable)
          ? fromTable
          : used.has(fromTable) && !used.has(toTable)
            ? toTable
            : null
      if (!add) continue
      const base = tables.find((t) => t.table === (add === fromTable ? toTable : fromTable))!
      const alias = { orders: 'o', customers: 'c', order_items: 'i', products: 'p' }[add]!
      setTables([
        ...tables,
        {
          id: nextId(),
          join: 'INNER',
          table: add,
          alias,
          left: `${base.alias}.${add === fromTable ? toColumn : fromColumn}`,
          right: `${alias}.${add === fromTable ? fromColumn : toColumn}`,
        },
      ])
      return
    }
    toast.show({ message: '外部キーでつなげるテーブルは、もうありません。' })
  }
  const openInBuilder = () => {
    const found = (['UNION', 'WITH', 'OR', 'CASE', 'OVER'] as const).find((word) =>
      new RegExp(`\\b${word}\\b`, 'i').test(sql),
    )
    if (found) {
      setRefused(found)
      return
    }
    setRefused(null)
    setHandSql(null)
    setMode(0)
    if (handSql !== null) toast.show({ message: 'モックでは、手で直した内容は読み取らず、前の組み立てに戻します。' })
  }
  const cell = (name: string, row: number) => {
    const city = ['東京', '大阪', '名古屋', '福岡', '札幌'][row]!
    if (/COUNT/.test(name)) return String(31 - row * 4)
    if (/SUM/.test(name)) return (1840200 - row * 231050).toLocaleString('ja-JP')
    if (/city/.test(name)) return city
    return `${name.split('.').pop()} ${row + 1}`
  }
  const resultColumns = select.map((s) => ({
    id: s.id,
    title: s.as || expr(s.fn, s.column),
    source: expr(s.fn, s.column),
    number: s.fn !== '',
  }))

  const conditionRow = (withFunction: boolean) => (c: Cond, update: (patch: Partial<Cond>) => void) => (
    <>
      {withFunction && (
        <Cell size="fn">
          <Select aria-label="集計" value={c.fn} options={functionOptions.slice(1)} onChange={(fn) => update({ fn })} />
        </Cell>
      )}
      <Cell size="name">
        <Select aria-label="列" value={c.column} options={columnOptions} onChange={(column) => update({ column })} />
      </Cell>
      <Cell>
        <Select
          aria-label="演算子"
          value={c.op}
          options={OPERATORS.map((o) => ({ value: o, label: OPERATOR_LABEL[o]! }))}
          onChange={(op) => update({ op })}
        />
      </Cell>
      {!c.op.startsWith('IS') && (
        <>
          <Cell size="name">
            <Select
              aria-label="値の種類"
              value={c.kind}
              options={[
                { value: 'literal', label: '決まった値' },
                { value: 'param', label: '実行のときに入れる' },
              ]}
              onChange={(kind) => update({ kind: kind as Cond['kind'], value: '' })}
            />
          </Cell>
          <Cell size="name">
            <TextInput
              aria-label={c.kind === 'param' ? 'パラメータの名前' : '値'}
              placeholder={c.kind === 'param' ? '名前' : '値'}
              value={c.value}
              onChange={(value) => update({ value })}
            />
          </Cell>
        </>
      )}
    </>
  )

  const builder = (
    <Tabs
      aria-label="組み立てる項目"
      items={[
        {
          label: 'テーブル',
          content: (
            <Rows
              items={tables}
              onChange={(items) =>
                setTables(items.map((t, i) => (i === 0 ? { ...t, join: null } : { ...t, join: t.join ?? 'INNER' })))
              }
              addLabel="＋ テーブルをつなぐ"
              onAdd={addTable}
              empty="テーブルを選んでください。"
              extra={
                <span className="mock-muted">
                  外部キーから、つなぐ条件の候補を入れます。「社員」は、読めない列があるためクエリでは使えません。
                </span>
              }
              render={(t, update) => (
                <>
                  {t.join ? (
                    <Cell size="join">
                      <Select
                        aria-label="つなぎ方"
                        value={t.join}
                        options={[
                          { value: 'INNER', label: '両方にある行' },
                          { value: 'LEFT', label: '左をすべて残す' },
                          { value: 'RIGHT', label: '右をすべて残す' },
                        ]}
                        onChange={(join) => update({ join: join as TableRef['join'] })}
                      />
                    </Cell>
                  ) : (
                    <span className="query-item-caption">はじめのテーブル</span>
                  )}
                  <Cell size="name">
                    <Select
                      aria-label="テーブル"
                      value={t.table}
                      options={Object.entries(TABLES).map(([name, d]) => ({
                        value: name,
                        label: `${d.label} (${name})`,
                      }))}
                      onChange={(table) => update({ table })}
                    />
                  </Cell>
                  <Cell size="alias">
                    <TextInput aria-label="別名" value={t.alias} onChange={(alias) => update({ alias })} />
                  </Cell>
                  {t.join ? (
                    <>
                      <Cell size="name">
                        <Select
                          aria-label="左の列"
                          value={t.left}
                          options={columnOptions}
                          onChange={(left) => update({ left })}
                        />
                      </Cell>
                      <span>=</span>
                      <Cell>
                        <Select
                          aria-label="右の列"
                          value={t.right}
                          options={columnOptions}
                          onChange={(right) => update({ right })}
                        />
                      </Cell>
                    </>
                  ) : (
                    <Cell size="free">{null}</Cell>
                  )}
                </>
              )}
            />
          ),
        },
        {
          label: `列 (${select.length})`,
          content: (
            <Rows
              items={select}
              onChange={setSelect}
              addLabel="＋ 列"
              onAdd={() => setSelect([...select, { id: nextId(), fn: '', column: columns[0]!, as: '' }])}
              empty="出す列を選んでください。"
              extra={
                <>
                  {tables.map((t) => (
                    <Button
                      key={t.id}
                      size="sm"
                      variant="ghost"
                      onClick={() => {
                        const have = new Set(select.filter((s) => !s.fn).map((s) => s.column))
                        setSelect([
                          ...select,
                          ...TABLES[t.table]!.columns.map((c) => `${t.alias}.${c}`)
                            .filter((c) => !have.has(c))
                            .map((column) => ({ id: nextId(), fn: '', column, as: '' })),
                        ])
                      }}
                    >
                      {TABLES[t.table]!.label}の全列を追加
                    </Button>
                  ))}
                  <Checkbox label="重複を除く" checked={distinct} onChange={setDistinct} />
                </>
              }
              render={(s, update) => (
                <>
                  <Cell size="join">
                    <Select
                      aria-label="集計"
                      value={s.fn}
                      options={functionOptions}
                      onChange={(fn) => update({ fn })}
                    />
                  </Cell>
                  <Cell size="name">
                    <Select
                      aria-label="列"
                      value={s.column}
                      options={columnOptions}
                      onChange={(column) => update({ column })}
                    />
                  </Cell>
                  <Cell size="name">
                    <TextInput
                      aria-label="見出し"
                      placeholder="見出し（省略可）"
                      value={s.as}
                      onChange={(as) => update({ as })}
                    />
                  </Cell>
                </>
              )}
            />
          ),
        },
        {
          label: `条件 (${where.length})`,
          content: (
            <Rows
              items={where}
              onChange={setWhere}
              addLabel="＋ 条件"
              onAdd={() =>
                setWhere([...where, { id: nextId(), fn: '', column: columns[0]!, op: '=', kind: 'literal', value: '' }])
              }
              empty="条件はありません。"
              extra={<span className="mock-muted">すべての条件を満たす行を出します。</span>}
              render={conditionRow(false)}
            />
          ),
        },
        {
          label: `集計 (${groupBy.length})`,
          content: (
            <Rows
              items={groupBy}
              onChange={setGroupBy}
              addLabel="＋ まとめる列"
              onAdd={() => setGroupBy([...groupBy, { id: nextId(), column: columns[0]! }])}
              empty="まとめる列はありません。"
              render={(g, update) => (
                <>
                  <Cell>
                    <Select
                      aria-label="まとめる列"
                      value={g.column}
                      options={columnOptions}
                      onChange={(column) => update({ column })}
                    />
                  </Cell>
                  <Cell size="free">{null}</Cell>
                </>
              )}
            />
          ),
        },
        {
          label: `集計の条件 (${having.length})`,
          content: (
            <Rows
              items={having}
              onChange={setHaving}
              addLabel="＋ 条件"
              onAdd={() =>
                setHaving([
                  ...having,
                  { id: nextId(), fn: 'COUNT', column: columns[0]!, op: '>=', kind: 'literal', value: '10' },
                ])
              }
              empty="集計の結果に対する条件はありません。"
              render={conditionRow(true)}
            />
          ),
        },
        {
          label: `並び (${orderBy.length})`,
          content: (
            <Rows
              items={orderBy}
              onChange={setOrderBy}
              addLabel="＋ 並び"
              onAdd={() => setOrderBy([...orderBy, { id: nextId(), fn: '', column: columns[0]!, direction: 'ASC' }])}
              empty="並びの指定はありません。"
              render={(o, update) => (
                <>
                  <Cell size="join">
                    <Select
                      aria-label="集計"
                      value={o.fn}
                      options={functionOptions}
                      onChange={(fn) => update({ fn })}
                    />
                  </Cell>
                  <Cell size="name">
                    <Select
                      aria-label="列"
                      value={o.column}
                      options={columnOptions}
                      onChange={(column) => update({ column })}
                    />
                  </Cell>
                  <Cell>
                    <Select
                      aria-label="向き"
                      value={o.direction}
                      options={[
                        { value: 'ASC', label: '小さい順' },
                        { value: 'DESC', label: '大きい順' },
                      ]}
                      onChange={(direction) => update({ direction: direction as Order['direction'] })}
                    />
                  </Cell>
                </>
              )}
            />
          ),
        },
        {
          label: '件数',
          content: (
            <div className="query-items">
              <div className="query-item">
                <span className="query-item-caption">出す件数</span>
                <TextInput
                  aria-label="出す件数"
                  inputMode="numeric"
                  value={limit}
                  onChange={setLimit}
                  placeholder="指定なし"
                />
              </div>
              <div className="query-item">
                <span className="query-item-caption">飛ばす件数</span>
                <TextInput
                  aria-label="飛ばす件数"
                  inputMode="numeric"
                  value={offset}
                  onChange={setOffset}
                  placeholder="指定なし"
                />
              </div>
            </div>
          ),
        },
      ]}
    />
  )

  return (
    <div className="mock-page">
      <div className="mock-page-header">
        <h1>クエリ</h1>
        <div className="mock-page-header-actions">
          <Button size="sm" variant="secondary" onClick={() => setSaving(true)}>
            名前を付けて保存
          </Button>
        </div>
      </div>

      <Tabs
        aria-label="作り方"
        activeIndex={mode}
        onChange={(index) => {
          setMode(index)
          setRefused(null)
        }}
        items={[
          {
            label: 'ビルダー',
            content: (
              <div className="query-items">
                {handSql !== null && (
                  <Alert
                    variant="warning"
                    title="SQL を手で直しています"
                    action={{ label: 'ビルダーの内容に戻す', onClick: () => setHandSql(null) }}
                  >
                    実行するのは手で直した SQL
                    です。ビルダーで変えるには、「SQL」から「ビルダーで開く」を選ぶか、元に戻してください。
                  </Alert>
                )}
                <div className="query-layout">
                  <div className="query-panel">
                    {builder}
                    {missing.length > 0 && (
                      <Alert
                        variant="warning"
                        title="まとめる列が足りません"
                        action={{
                          label: 'まとめて足す',
                          onClick: () =>
                            setGroupBy([...groupBy, ...missing.map((column) => ({ id: nextId(), column }))]),
                        }}
                      >
                        集計していない列（{missing.join('、')}）を「集計」に入れてください。
                      </Alert>
                    )}
                  </div>
                  <div className="query-panel">
                    <strong>作られる SQL</strong>
                    <pre className="query-sql">{builtSql}</pre>
                  </div>
                </div>
              </div>
            ),
          },
          {
            label: 'SQL',
            content: (
              <div className="query-items query-sql-editor">
                <Textarea aria-label="SQL" rows={12} value={sql} onChange={setHandSql} />
                {refused && (
                  <Alert variant="danger" title="ビルダーでは表せません" onDismiss={() => setRefused(null)}>
                    「{refused}」は、ビルダーで表せない書き方です。一部だけを取り込むことはしません。このまま SQL
                    として実行できます。
                  </Alert>
                )}
                <div>
                  <Button size="sm" variant="secondary" onClick={openInBuilder}>
                    ビルダーで開く
                  </Button>{' '}
                  <span className="mock-muted">「OR」を入れてから押すと、断られるときの表示を確かめられます。</span>
                </div>
              </div>
            ),
          },
        ]}
      />

      <section className="query-panel" aria-label="実行">
        {names.length > 0 && (
          <div className="query-params">
            {names.map((name) => {
              const value = params[name] ?? { type: 'STRING', value: '' }
              const update = (patch: Partial<typeof value>) => setParams({ ...params, [name]: { ...value, ...patch } })
              return [
                <span key={`${name}-n`} className="mock-mono">
                  :{name}
                </span>,
                <Select
                  key={`${name}-t`}
                  aria-label={`${name}の型`}
                  value={value.type}
                  options={[
                    { value: 'STRING', label: '文字' },
                    { value: 'INTEGER', label: '整数' },
                    { value: 'DECIMAL', label: '小数' },
                    { value: 'DATE', label: '日付' },
                    { value: 'DATETIME', label: '日時' },
                    { value: 'BOOLEAN', label: '真偽' },
                    { value: 'LIST', label: '複数' },
                    { value: 'NULL', label: 'NULL' },
                  ]}
                  onChange={(type) => update({ type })}
                />,
                <TextInput
                  key={`${name}-v`}
                  aria-label={`${name}の値`}
                  value={value.value}
                  disabled={value.type === 'NULL'}
                  onChange={(v) => update({ value: v })}
                />,
              ]
            })}
          </div>
        )}
        <div className="query-run-bar">
          <FormField label="スキーマ">
            <Select
              value={schema}
              options={[
                { value: 'sales', label: 'sales' },
                { value: 'sales_archive', label: 'sales_archive' },
              ]}
              onChange={setSchema}
            />
          </FormField>
          <Button onClick={() => setRan(true)} disabled={select.length === 0 || (mode === 0 && missing.length > 0)}>
            実行
          </Button>
        </div>
      </section>

      {ran && (
        <section className="mock-page">
          <div className="mock-page-header">
            <h2>結果</h2>
            <span className="mock-muted">1–5 行目（これで全部）・0.042 秒</span>
            <div className="mock-page-header-actions">
              <Button
                size="sm"
                variant="secondary"
                onClick={() => toast.show({ message: '結果を CSV で出力します。' })}
              >
                CSV 出力
              </Button>
            </div>
          </div>
          <DataGrid
            aria-label="クエリの結果"
            columns={resultColumns.map((c) => ({
              key: String(c.id),
              header: c.title,
              align: c.number ? 'end' : undefined,
              render: (row: number) => cell(c.source, row),
            }))}
            rows={[0, 1, 2, 3, 4]}
            rowId={(row) => String(row)}
            emptyMessage="結果は 0 件です。"
          />
        </section>
      )}

      <Modal open={saving} onClose={() => setSaving(false)} title="名前を付けて保存">
        <div className="mock-modal-body">
          <FormField label="名前" required>
            <TextInput defaultValue="地域ごとの売上" />
          </FormField>
          <FormField label="説明">
            <TextInput defaultValue="取り消しを除く。指定した日から後" />
          </FormField>
          <RadioGroup
            name="visibility"
            legend="見られる人"
            value={visibility}
            onChange={setVisibility}
            options={[
              { value: 'PRIVATE', label: '自分だけ' },
              { value: 'PUBLIC', label: '全員' },
            ]}
          />
          <p className="mock-muted">スキーマは保存しません。実行するたびに選びます。</p>
        </div>
        <div className="mock-button-row">
          <Button variant="secondary" onClick={() => setSaving(false)}>
            やめる
          </Button>
          <Button
            onClick={() => {
              setSaving(false)
              toast.show({ message: '「地域ごとの売上」を保存しました。', variant: 'success' })
            }}
          >
            保存
          </Button>
        </div>
      </Modal>
    </div>
  )
}
