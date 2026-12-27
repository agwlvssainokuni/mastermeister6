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

import './RecordsPage.css'
import { Alert, Button, Checkbox, FormField, Icon, Modal, Select, TextInput, useToast } from 'make-you-chic-ui'
import { useEffect, useMemo, useState } from 'react'
import { useParams } from 'react-router'
import { DataGrid, type DataGridColumn, type DataGridSort, type RowState } from '../../components/DataGrid'
import { CUSTOMERS, ORDER_COLUMNS, ORDERS, TABLES, type ColumnDef, type Row } from '../data'
import { CellEditor } from './CellEditor'

type Operator = 'eq' | 'ne' | 'contains' | 'ge' | 'le' | 'null' | 'notNull'
interface Condition {
  id: number
  column: string
  operator: Operator
  value: string
}
interface GridRow {
  id: string
  added: boolean
  values: Row
}

const OPERATOR_LABEL: Record<Operator, string> = {
  eq: '等しい',
  ne: '等しくない',
  contains: '含む',
  ge: '以上',
  le: '以下',
  null: '空（NULL）',
  notNull: '空でない',
}
const operatorsFor = (column: ColumnDef): Operator[] => {
  if (column.type === 'BOOLEAN') return ['eq', 'null', 'notNull']
  if (column.type === 'STRING')
    return column.widget === 'SELECT' ? ['eq', 'ne', 'null', 'notNull'] : ['contains', 'eq', 'ne', 'null', 'notNull']
  return ['eq', 'ne', 'ge', 'le', 'null', 'notNull']
}
const columnOf = (name: string) => ORDER_COLUMNS.find((c) => c.name === name)!
const customerName = (code: string | null) => CUSTOMERS.find((c) => c.code === code)?.name
const numeric = (column: ColumnDef) => column.type === 'INTEGER' || column.type === 'DECIMAL'

function matches(row: Row, condition: Condition) {
  const value = row[condition.column] ?? null
  if (condition.operator === 'null') return value === null
  if (condition.operator === 'notNull') return value !== null
  if (condition.value === '') return true
  if (value === null) return false
  if (condition.operator === 'contains') return value.includes(condition.value)
  const [a, b] = numeric(columnOf(condition.column))
    ? [Number(value), Number(condition.value)]
    : [value, condition.value]
  if (condition.operator === 'eq') return a === b
  if (condition.operator === 'ne') return a !== b
  return condition.operator === 'ge' ? a >= b : a <= b
}

function display(column: ColumnDef, value: string | null) {
  if (value === null) return <span className="data-grid-null">NULL</span>
  if (value === '') return <span className="data-grid-null">（空の文字）</span>
  if (column.widget === 'SELECT') return column.options?.find((o) => o.value === value)?.label ?? value
  if (column.type === 'BOOLEAN') return value === 'true' ? '✓ はい' : 'いいえ'
  if (column.type === 'DECIMAL') return Number(value).toLocaleString('ja-JP', { minimumFractionDigits: 2 })
  return value
}

export function RecordsPage(props: { onDirtyChange: (dirty: boolean) => void; onBack: () => void }) {
  const { onDirtyChange } = props
  const params = useParams()
  const toast = useToast()
  const table = TABLES.find((t) => t.name === params.table) ?? TABLES[0]!

  const [records, setRecords] = useState(ORDERS)
  const [draft, setDraft] = useState<Condition[]>([{ id: 1, column: 'status', operator: 'eq', value: '' }])
  const [rawDraft, setRawDraft] = useState('')
  const [applied, setApplied] = useState<{ conditions: Condition[]; raw: string }>({ conditions: [], raw: '' })
  const [sort, setSort] = useState<DataGridSort | null>(null)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState('20')

  const [updates, setUpdates] = useState<Map<string, Row>>(new Map())
  const [deletes, setDeletes] = useState<Set<string>>(new Set())
  const [added, setAdded] = useState<GridRow[]>([])
  const [errors, setErrors] = useState<Map<string, string>>(new Map())
  const [editing, setEditing] = useState<{ rowId: string; columnKey: string } | null>(null)
  const [picker, setPicker] = useState<GridRow | null>(null)
  const [pickerText, setPickerText] = useState('')
  const [detail, setDetail] = useState<string | null>(null)
  const [dialog, setDialog] = useState<'apply' | 'list' | 'discard' | 'conflict' | null>(null)
  const [conflictDone, setConflictDone] = useState(false)
  const [hint, setHint] = useState(true)

  const pendingCount = updates.size + deletes.size + added.length
  useEffect(() => onDirtyChange(pendingCount > 0), [onDirtyChange, pendingCount])
  useEffect(() => () => onDirtyChange(false), [onDirtyChange])

  const filtered = useMemo(() => {
    const rows = records.filter((row) => applied.conditions.every((c) => matches(row, c)))
    if (!sort) return rows
    const column = columnOf(sort.key)
    const direction = sort.direction === 'asc' ? 1 : -1
    return [...rows].sort((a, b) => {
      const [x, y] = [a[sort.key] ?? null, b[sort.key] ?? null]
      if (x === y) return 0
      if (x === null) return direction
      if (y === null) return -direction
      return (numeric(column) ? Number(x) - Number(y) : x < y ? -1 : 1) * direction
    })
  }, [records, applied, sort])
  const pageSize = Number(size)
  const pages = Math.max(1, Math.ceil(filtered.length / pageSize))
  const current = Math.min(page, pages)
  const pageRows: GridRow[] = filtered
    .slice((current - 1) * pageSize, current * pageSize)
    .map((values) => ({ id: values.id!, added: false, values: { ...values, ...updates.get(values.id!) } }))
  const rows = [...added, ...pageRows]
  const original = (id: string) => records.find((r) => r.id === id)
  const findRow = (id: string): GridRow | undefined => {
    const base = original(id)
    return added.find((r) => r.id === id) ?? (base && { id, added: false, values: { ...base, ...updates.get(id) } })
  }

  const setValue = (row: GridRow, name: string, value: string | null) => {
    setErrors((prev) => {
      const next = new Map(prev)
      next.delete(`${row.id}/${name}`)
      return next
    })
    if (row.added) {
      setAdded((prev) => prev.map((r) => (r.id === row.id ? { ...r, values: { ...r.values, [name]: value } } : r)))
      return
    }
    setUpdates((prev) => {
      const next = new Map(prev)
      const values = { ...next.get(row.id), [name]: value }
      if (original(row.id)?.[name] === value) delete values[name]
      if (Object.keys(values).length === 0) next.delete(row.id)
      else next.set(row.id, values)
      return next
    })
  }
  const isEditable = (row: GridRow, name: string) => {
    const column = columnOf(name)
    if (deletes.has(row.id) || column.lockedReason) return false
    return row.added ? !column.autoNumber : !column.primaryKey
  }
  const startEdit = (row: GridRow, name: string) => {
    const column = columnOf(name)
    if (column.widget === 'CHECKBOX') setValue(row, name, row.values[name] === 'true' ? 'false' : 'true')
    else if (column.widget === 'REFERENCE') {
      setPickerText('')
      setPicker(row)
    } else setEditing({ rowId: row.id, columnKey: name })
  }
  const addRow = () => {
    const values: Row = Object.fromEntries(ORDER_COLUMNS.map((c) => [c.name, null]))
    Object.assign(values, { status: 'NEW', express: 'false' })
    setAdded((prev) => [{ id: `new-${Date.now()}`, added: true, values }, ...prev])
  }
  const revert = (row: GridRow) => {
    setAdded((prev) => prev.filter((r) => r.id !== row.id))
    setDeletes((prev) => new Set([...prev].filter((id) => id !== row.id)))
    setUpdates((prev) => new Map([...prev].filter(([id]) => id !== row.id)))
    setErrors((prev) => new Map([...prev].filter(([key]) => !key.startsWith(`${row.id}/`))))
  }
  const discard = () => {
    setUpdates(new Map())
    setDeletes(new Set())
    setAdded([])
    setErrors(new Map())
    setDialog(null)
  }
  const apply = () => {
    const found = new Map<string, string>()
    for (const row of added) {
      for (const column of ORDER_COLUMNS) {
        if (!column.nullable && !column.autoNumber && !column.lockedReason && row.values[column.name] === null) {
          found.set(`${row.id}/${column.name}`, '必ず入れてください')
        }
      }
    }
    for (const [id, values] of [...updates, ...added.map((r) => [r.id, r.values] as const)]) {
      const amount = values.amount
      if (amount != null && !/^[+-]?\d+(\.\d{1,2})?$/.test(amount))
        found.set(`${id}/amount`, '数で入れてください（小数は2桁まで）')
      else if (amount != null && Number(amount) < 0) found.set(`${id}/amount`, '0 以上にしてください')
    }
    setErrors(found)
    if (found.size > 0) {
      setDialog(null)
      toast.show({ message: `${found.size} か所に誤りがあります。何も反映していません。`, variant: 'danger' })
      return
    }
    if (!conflictDone && updates.has('1132')) {
      setDialog('conflict')
      return
    }
    let next = Number(records[0]!.id)
    setRecords((prev) => [
      ...added.map((r) => ({ ...r.values, id: String(++next), updated_at: '2026-12-27 10:00:00' })),
      ...prev.filter((r) => !deletes.has(r.id!)).map((r) => ({ ...r, ...updates.get(r.id!) })),
    ])
    toast.show({
      message: `追加 ${added.length}・変更 ${updates.size}・削除 ${deletes.size} を反映しました。`,
      variant: 'success',
    })
    discard()
  }

  const gridColumns: DataGridColumn<GridRow>[] = ORDER_COLUMNS.map((column) => ({
    key: column.name,
    header: column.label,
    primaryKey: column.primaryKey,
    width: column.primaryKey ? 84 : undefined,
    align: numeric(column) ? 'end' : undefined,
    sortable: true,
    lockedReason: column.lockedReason,
    render: (row) => {
      const value = row.values[column.name] ?? null
      if (column.autoNumber && row.added) return <span className="data-grid-null">自動</span>
      if (column.widget === 'REFERENCE' && row.values[column.name] !== original(row.id)?.[column.name] && value) {
        return `${value} ${customerName(value)}`
      }
      return display(column, value)
    },
  }))
  const stateOf = (row: GridRow): RowState | undefined => {
    if ([...errors.keys()].some((key) => key.startsWith(`${row.id}/`))) return 'error'
    if (row.added) return 'added'
    if (deletes.has(row.id)) return 'deleted'
    return updates.has(row.id) ? 'changed' : undefined
  }
  const detailRow = detail ? findRow(detail) : undefined
  const pickerRows = CUSTOMERS.filter((c) => `${c.code} ${c.name} ${c.city}`.includes(pickerText)).slice(0, 8)

  return (
    <div className="mock-page mock-page--fill">
      <div className="mock-page-header">
        <Button variant="ghost" size="sm" onClick={props.onBack}>
          ← テーブルの一覧
        </Button>
        <h1>{table.label}</h1>
        <span className="mock-mono mock-muted">
          {table.schema}.{table.name}
        </span>
        <span className="mock-muted">{table.comment}</span>
        <div className="mock-page-header-actions">
          <Button
            variant="secondary"
            size="sm"
            onClick={() => toast.show({ message: 'テーブルの構造の画面のモックはありません。' })}
          >
            構造
          </Button>
          <Button
            variant="secondary"
            size="sm"
            onClick={() => toast.show({ message: `絞り込んだ ${filtered.length} 件を CSV で出力します。` })}
          >
            CSV 出力
          </Button>
          <Button
            variant="secondary"
            size="sm"
            onClick={() => toast.show({ message: 'CSV の内容を、未反映の変更として取り込みます。' })}
          >
            CSV 取込
          </Button>
          <Button size="sm" onClick={addRow}>
            行を追加
          </Button>
        </div>
      </div>

      {hint && (
        <Alert variant="info" title="モックで試せること" onDismiss={() => setHint(false)}>
          セルを押すと編集できます。金額を負の数にして反映すると誤りの表示、ID 1132
          の行を変えて反映すると同時編集の表示になります。変更を残したままページや並びを変えても、変更は残ります。
        </Alert>
      )}

      <section className="records-filter" aria-label="絞り込み">
        {draft.map((condition, index) => {
          const column = columnOf(condition.column)
          const update = (patch: Partial<Condition>) =>
            setDraft((prev) => prev.map((c) => (c.id === condition.id ? { ...c, ...patch } : c)))
          const noValue = condition.operator === 'null' || condition.operator === 'notNull'
          return (
            <div key={condition.id} className="records-filter-row">
              <span>{index === 0 ? '条件' : 'かつ'}</span>
              <Select
                aria-label="列"
                value={condition.column}
                options={ORDER_COLUMNS.map((c) => ({ value: c.name, label: c.label }))}
                onChange={(name) => update({ column: name, operator: operatorsFor(columnOf(name))[0]!, value: '' })}
              />
              <Select
                aria-label="演算子"
                value={condition.operator}
                options={operatorsFor(column).map((o) => ({ value: o, label: OPERATOR_LABEL[o] }))}
                onChange={(operator) => update({ operator: operator as Operator })}
              />
              {noValue ? (
                <span />
              ) : column.widget === 'SELECT' || column.type === 'BOOLEAN' ? (
                <Select
                  aria-label="値"
                  value={condition.value}
                  options={[
                    { value: '', label: '（選んでください）' },
                    ...(column.options ?? [
                      { value: 'true', label: 'はい' },
                      { value: 'false', label: 'いいえ' },
                    ]),
                  ]}
                  onChange={(value) => update({ value })}
                />
              ) : (
                <TextInput
                  aria-label="値"
                  type={column.type === 'DATE' ? 'date' : 'text'}
                  value={condition.value}
                  onChange={(value) => update({ value })}
                />
              )}
              <Button
                variant="ghost"
                size="sm"
                aria-label="この条件を外す"
                onClick={() => setDraft((prev) => prev.filter((c) => c.id !== condition.id))}
              >
                <Icon name="close" size={16} />
              </Button>
            </div>
          )
        })}
        <div className="records-filter-raw">
          <span>手入力の条件</span>
          <TextInput
            aria-label="手入力の条件"
            className="mock-mono"
            placeholder="例: amount > 1000 AND note IS NOT NULL（モックでは絞り込みません）"
            value={rawDraft}
            onChange={setRawDraft}
          />
          <span />
        </div>
        <div className="records-chips">
          <Button
            variant="secondary"
            size="sm"
            onClick={() =>
              setDraft((prev) => [...prev, { id: Date.now(), column: 'amount', operator: 'ge', value: '' }])
            }
          >
            ＋ 条件を足す
          </Button>
          <Button
            size="sm"
            onClick={() => {
              const conditions = draft.filter(
                (c) => c.value !== '' || c.operator === 'null' || c.operator === 'notNull',
              )
              setApplied({ conditions, raw: rawDraft.trim() })
              setPage(1)
            }}
          >
            絞り込む
          </Button>
          {applied.conditions.length + (applied.raw ? 1 : 0) > 0 && <span className="mock-muted">使用中:</span>}
          {applied.conditions.map((c) => {
            const column = columnOf(c.column)
            const value = column.options?.find((o) => o.value === c.value)?.label ?? c.value
            return (
              <span key={c.id} className="records-chip">
                {column.label} {OPERATOR_LABEL[c.operator]} {value}
                <button
                  type="button"
                  aria-label={`${column.label}の条件を外す`}
                  onClick={() =>
                    setApplied((prev) => ({ ...prev, conditions: prev.conditions.filter((x) => x.id !== c.id) }))
                  }
                >
                  <Icon name="close" size={12} />
                </button>
              </span>
            )
          })}
          {applied.raw && (
            <span className="records-chip mock-mono">
              {applied.raw}
              <button
                type="button"
                aria-label="手入力の条件を外す"
                onClick={() => setApplied((prev) => ({ ...prev, raw: '' }))}
              >
                <Icon name="close" size={12} />
              </button>
            </span>
          )}
        </div>
      </section>

      <DataGrid
        fill
        aria-label={table.label}
        columns={gridColumns}
        rows={rows}
        rowId={(row) => row.id}
        rowState={stateOf}
        rowStateLabel={(state) =>
          ({ added: '追加', changed: '変更あり', deleted: '削除する', error: '誤りあり' })[state]
        }
        cellState={(row, name) => {
          const message = errors.get(`${row.id}/${name}`)
          if (message) return { state: 'error', message }
          return updates.get(row.id)?.[name] !== undefined ? { state: 'changed' } : undefined
        }}
        isEditable={isEditable}
        editing={editing}
        onEdit={startEdit}
        renderEditor={(row, name) => (
          <CellEditor
            column={columnOf(name)}
            value={row.values[name] ?? null}
            onCommit={(value) => {
              setValue(row, name, value)
              setEditing(null)
            }}
            onCancel={() => setEditing(null)}
          />
        )}
        renderActions={(row) => (
          <div className="records-row-actions">
            <Button size="sm" variant="ghost" onClick={() => setDetail(row.id)}>
              詳細
            </Button>
            {stateOf(row) ? (
              <Button size="sm" variant="ghost" onClick={() => revert(row)}>
                取り消す
              </Button>
            ) : (
              <Button size="sm" variant="ghost" onClick={() => setDeletes((prev) => new Set(prev).add(row.id))}>
                削除
              </Button>
            )}
          </div>
        )}
        sort={sort}
        onSort={(key) =>
          setSort((prev) =>
            prev?.key !== key
              ? { key, direction: 'asc' }
              : prev.direction === 'asc'
                ? { key, direction: 'desc' }
                : null,
          )
        }
        emptyMessage="条件に当たる行はありません。"
      />

      <div className="records-footer">
        <span>
          {filtered.length === 0 ? 0 : (current - 1) * pageSize + 1}–{Math.min(current * pageSize, filtered.length)} /{' '}
          {filtered.length} 件
        </span>
        <div className="records-pager">
          <Select
            aria-label="1ページの件数"
            value={size}
            options={['20', '50', '100', '200'].map((n) => ({ value: n, label: `${n} 件ずつ` }))}
            onChange={(value) => {
              setSize(value)
              setPage(1)
            }}
          />
          <Button size="sm" variant="secondary" disabled={current <= 1} onClick={() => setPage(current - 1)}>
            前へ
          </Button>
          <span>
            {current} / {pages}
          </span>
          <Button size="sm" variant="secondary" disabled={current >= pages} onClick={() => setPage(current + 1)}>
            次へ
          </Button>
        </div>
        {pendingCount > 0 && (
          <div className="records-pending" role="status">
            <strong>
              未反映: 追加 {added.length}・変更 {updates.size}・削除 {deletes.size}
            </strong>
            {errors.size > 0 && <span>誤り {errors.size} か所</span>}
            <button type="button" className="mock-link-button" onClick={() => setDialog('list')}>
              一覧を見る
            </button>
            <div className="records-pending-actions">
              <Button size="sm" variant="secondary" onClick={() => setDialog('discard')}>
                すべて捨てる
              </Button>
              <Button size="sm" onClick={() => setDialog('apply')}>
                反映する
              </Button>
            </div>
          </div>
        )}
      </div>

      <Modal open={dialog === 'apply'} onClose={() => setDialog(null)} title="変更を反映しますか" role="alertdialog">
        <div className="mock-modal-body">
          <p>
            「{table.label}」に、追加 {added.length} 件・変更 {updates.size} 件・削除 {deletes.size} 件を反映します。
          </p>
          <p className="mock-muted">1件でも失敗したときは、全部を取り消します。見えていないページの変更も含みます。</p>
        </div>
        <div className="mock-button-row">
          <Button variant="secondary" onClick={() => setDialog(null)}>
            やめる
          </Button>
          <Button onClick={apply}>反映する</Button>
        </div>
      </Modal>

      <Modal
        open={dialog === 'discard'}
        onClose={() => setDialog(null)}
        title="変更をすべて捨てますか"
        role="alertdialog"
      >
        <p>未反映の {pendingCount} 件を捨てます。元には戻せません。</p>
        <div className="mock-button-row">
          <Button variant="secondary" onClick={() => setDialog(null)}>
            やめる
          </Button>
          <Button variant="danger" onClick={discard}>
            捨てる
          </Button>
        </div>
      </Modal>

      <Modal open={dialog === 'list'} onClose={() => setDialog(null)} title="未反映の変更" size="lg">
        <table className="mock-list-table">
          <thead>
            <tr>
              <th>操作</th>
              <th>ID</th>
              <th>内容</th>
            </tr>
          </thead>
          <tbody>
            {added.map((row) => (
              <tr key={row.id}>
                <td>追加</td>
                <td>自動</td>
                <td>
                  {ORDER_COLUMNS.filter((c) => row.values[c.name] !== null).map((c) => (
                    <div key={c.name}>
                      {c.label}: {display(c, row.values[c.name] ?? null)}
                    </div>
                  ))}
                </td>
              </tr>
            ))}
            {[...updates].map(([id, values]) => (
              <tr key={id}>
                <td>変更</td>
                <td>{id}</td>
                <td>
                  {Object.entries(values).map(([name, value]) => (
                    <div key={name}>
                      {columnOf(name).label}:{' '}
                      <span className="records-diff-old">{display(columnOf(name), original(id)?.[name] ?? null)}</span>{' '}
                      → <strong>{display(columnOf(name), value)}</strong>
                    </div>
                  ))}
                </td>
              </tr>
            ))}
            {[...deletes].map((id) => (
              <tr key={id}>
                <td>削除</td>
                <td>{id}</td>
                <td className="mock-muted">行を消します</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Modal>

      <Modal
        open={dialog === 'conflict'}
        onClose={() => setDialog(null)}
        title="ほかの人が先に変えています"
        size="lg"
        role="alertdialog"
      >
        <div className="mock-modal-body">
          <p>ID 1132 の行は、画面を開いた後に変わりました。何も反映していません。</p>
          <table className="mock-list-table">
            <thead>
              <tr>
                <th>列</th>
                <th>開いたとき</th>
                <th>今の値</th>
                <th>自分の変更</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td>備考</td>
                <td>{display(columnOf('note'), original('1132')?.note ?? null)}</td>
                <td>
                  <strong>夕方に変更</strong>
                </td>
                <td>
                  {updates.get('1132')?.note !== undefined
                    ? display(columnOf('note'), updates.get('1132')!.note!)
                    : '（変えていない）'}
                </td>
              </tr>
              {Object.entries(updates.get('1132') ?? {})
                .filter(([name]) => name !== 'note')
                .map(([name, value]) => (
                  <tr key={name}>
                    <td>{columnOf(name).label}</td>
                    <td>{display(columnOf(name), original('1132')?.[name] ?? null)}</td>
                    <td>{display(columnOf(name), original('1132')?.[name] ?? null)}</td>
                    <td>{display(columnOf(name), value)}</td>
                  </tr>
                ))}
            </tbody>
          </table>
        </div>
        <div className="mock-button-row">
          <Button
            variant="secondary"
            onClick={() => {
              setUpdates((prev) => new Map([...prev].filter(([id]) => id !== '1132')))
              setRecords((prev) => prev.map((r) => (r.id === '1132' ? { ...r, note: '夕方に変更' } : r)))
              setConflictDone(true)
              setDialog(null)
            }}
          >
            自分の変更を捨てる
          </Button>
          <Button
            onClick={() => {
              setRecords((prev) => prev.map((r) => (r.id === '1132' ? { ...r, note: '夕方に変更' } : r)))
              setConflictDone(true)
              setDialog(null)
              toast.show({ message: '今の値の上に自分の変更を重ねました。確かめてから、もう一度反映してください。' })
            }}
          >
            今の値に自分の変更を重ねる
          </Button>
        </div>
      </Modal>

      <Modal open={picker !== null} onClose={() => setPicker(null)} title="顧客を選ぶ" size="lg">
        <div className="mock-modal-body">
          <FormField label="探す" helperText="コード・名前・所在地の一部で探します。">
            <TextInput value={pickerText} onChange={setPickerText} />
          </FormField>
          <table className="mock-list-table">
            <thead>
              <tr>
                <th>コード</th>
                <th>名前</th>
                <th>所在地</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {pickerRows.map((c) => (
                <tr key={c.code}>
                  <td className="mock-mono">{c.code}</td>
                  <td>{c.name}</td>
                  <td>{c.city}</td>
                  <td>
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={() => {
                        setValue(picker!, 'customer_code', c.code)
                        setPicker(null)
                      }}
                    >
                      選ぶ
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Modal>

      <Modal
        open={detailRow !== undefined}
        onClose={() => setDetail(null)}
        title={detailRow?.added ? '追加する行' : `ID ${detail} の詳細`}
        size="lg"
      >
        {detailRow && (
          <div className="records-detail">
            {ORDER_COLUMNS.map((column) => {
              const value = detailRow.values[column.name] ?? null
              const editable = isEditable(detailRow, column.name)
              return [
                <span key={`${column.name}-label`}>
                  {column.label}
                  {!column.nullable && editable && <span aria-label="必須"> *</span>}
                </span>,
                <span key={`${column.name}-value`}>
                  {!editable ? (
                    display(column, value)
                  ) : column.widget === 'CHECKBOX' ? (
                    <Checkbox
                      label="はい"
                      checked={value === 'true'}
                      onChange={(checked) => setValue(detailRow, column.name, String(checked))}
                    />
                  ) : column.widget === 'SELECT' ? (
                    <Select
                      aria-label={column.label}
                      options={column.options ?? []}
                      value={value ?? ''}
                      onChange={(v) => setValue(detailRow, column.name, v)}
                    />
                  ) : (
                    <TextInput
                      aria-label={column.label}
                      type={column.widget === 'DATE' ? 'date' : 'text'}
                      value={value ?? ''}
                      placeholder={value === null ? 'NULL' : ''}
                      onChange={(v) => setValue(detailRow, column.name, v)}
                    />
                  )}
                </span>,
                <span key={`${column.name}-note`} className="mock-muted">
                  {column.widget === 'REFERENCE'
                    ? customerName(value)
                    : (column.lockedReason ?? (column.primaryKey && !detailRow.added ? '主キーは変えられません' : ''))}
                </span>,
              ]
            })}
          </div>
        )}
        <div className="mock-button-row">
          <span className="mock-muted">変えた内容は「未反映の変更」になります。</span>
          <Button onClick={() => setDetail(null)}>閉じる</Button>
        </div>
      </Modal>
    </div>
  )
}
