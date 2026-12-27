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

import './PermissionsPage.css'
import { Alert, Button, Checkbox, FormField, Icon, Modal, Select, TextInput, useToast } from 'make-you-chic-ui'
import { useState } from 'react'

type Level = 'NONE' | 'READ' | 'UPDATE'
interface Setting {
  primary?: Level
  create?: boolean
  remove?: boolean
}
type Settings = Record<string, Setting>

const TREE = [
  {
    schema: 'sales',
    tables: [
      {
        name: 'orders',
        label: '注文',
        columns: ['id PK', 'status NN', 'customer_code FK NN', 'amount NN', 'ordered_at NN', 'note'],
      },
      { name: 'customers', label: '顧客', columns: ['code PK', 'name NN', 'city', 'phone', 'memo'] },
      { name: 'products', label: '商品', columns: ['id PK', 'name NN', 'category', 'price NN'] },
    ],
  },
  {
    schema: 'hr',
    tables: [{ name: 'employees', label: '社員', columns: ['id PK', 'name NN', 'dept_id FK', 'salary', 'joined_on'] }],
  },
]
const SUBJECTS = [
  { id: 'u1', kind: '利用者', name: '佐藤 花子', groups: ['g1', 'g2'] },
  { id: 'g1', kind: 'グループ', name: '営業', groups: [] },
  { id: 'g2', kind: 'グループ', name: '経理', groups: [] },
]
const INITIAL: Record<string, Settings> = {
  u1: { 'sales.customers.phone': { primary: 'NONE' } },
  g1: { sales: { primary: 'READ' }, 'sales.orders': { primary: 'UPDATE', create: true, remove: false } },
  g2: {
    'sales.orders.note': { primary: 'NONE' },
    'hr.employees': { primary: 'READ' },
    'hr.employees.salary': { primary: 'NONE' },
  },
}
const RANK: Record<Level, number> = { NONE: 0, READ: 1, UPDATE: 2 }
const LEVEL_LABEL: Record<Level, string> = { NONE: '見せない', READ: '読む', UPDATE: '変える' }
const scopeName = (path: string) => (['スキーマ', 'テーブル', '列'] as const)[path.split('.').length - 1]!

/** 自分の階層から上へ順に見て、最初に見つかった設定を返す。 */
function find<K extends keyof Setting>(settings: Settings | undefined, path: string, key: K) {
  for (let parts = path.split('.'); parts.length > 0; parts = parts.slice(0, -1)) {
    const value = settings?.[parts.join('.')]?.[key]
    if (value !== undefined) return { value, path: parts.join('.') }
  }
  return undefined
}

export function PermissionsPage() {
  const toast = useToast()
  const [subjectId, setSubjectId] = useState('u1')
  const [all, setAll] = useState(INITIAL)
  const [text, setText] = useState('')
  const [open, setOpen] = useState(new Set(['sales', 'sales.orders', 'sales.customers']))
  const [checked, setChecked] = useState(new Set<string>())
  const [bulk, setBulk] = useState<string>('READ')
  const [orphans, setOrphans] = useState([
    'sales.old_orders（主権限: 読む）',
    'sales.customers.fax（主権限: 見せない）',
  ])
  const [importing, setImporting] = useState(false)
  const subject = SUBJECTS.find((s) => s.id === subjectId)!
  const settings = all[subjectId] ?? {}

  const change = (paths: string[], patch: Setting) => {
    setAll((prev) => {
      const next = { ...prev[subjectId] }
      for (const path of paths) next[path] = { ...next[path], ...patch }
      return { ...prev, [subjectId]: next }
    })
    toast.show({
      message: `${paths.length === 1 ? paths[0] : `${paths.length} 件`}の権限を保存しました。`,
      variant: 'success',
    })
  }
  const effective = (path: string): { level: Level; source: string } => {
    const own = find(settings, path, 'primary')
    if (own)
      return {
        level: own.value!,
        source: own.path === path ? 'この行の設定' : `${scopeName(own.path)}「${own.path}」の設定`,
      }
    const candidates = subject.groups
      .map((id) => ({ group: SUBJECTS.find((s) => s.id === id)!, found: find(all[id], path, 'primary') }))
      .filter((c) => c.found)
      .sort((a, b) => RANK[b.found!.value!] - RANK[a.found!.value!])
    const best = candidates[0]
    if (best)
      return {
        level: best.found!.value!,
        source: `グループ「${best.group.name}」の${scopeName(best.found!.path)}の設定`,
      }
    return { level: 'NONE', source: '設定が無い' }
  }
  const toggle = (path: string) =>
    setOpen((prev) => {
      const next = new Set(prev)
      if (!next.delete(path)) next.add(path)
      return next
    })

  const row = (path: string, label: string, depth: number, marks: string[], expandable: boolean) => {
    const { level, source } = effective(path)
    const setting = settings[path]
    const aux = (key: 'create' | 'remove') =>
      depth < 2 && (
        <Select
          aria-label={`${path}の${key === 'create' ? '追加' : '削除'}`}
          value={setting?.[key] === undefined ? '' : String(setting[key])}
          options={[
            { value: '', label: '未設定' },
            { value: 'true', label: '許可' },
            { value: 'false', label: '不許可' },
          ]}
          onChange={(value) => change([path], { [key]: value === '' ? undefined : value === 'true' })}
        />
      )
    return (
      <tr key={path} className={depth === 0 ? 'permissions-schema' : undefined}>
        <td>
          {depth > 0 && (
            <Checkbox
              aria-label={`${path}を選ぶ`}
              checked={checked.has(path)}
              onChange={(on) =>
                setChecked((prev) => {
                  const next = new Set(prev)
                  if (on) next.add(path)
                  else next.delete(path)
                  return next
                })
              }
            />
          )}
        </td>
        <td>
          <div className="permissions-name" style={{ paddingLeft: depth * 20 }}>
            {expandable ? (
              <button
                type="button"
                className="permissions-toggle"
                aria-expanded={open.has(path)}
                aria-label={`${path}を開閉`}
                onClick={() => toggle(path)}
              >
                <Icon name="chevron-down" size={14} />
              </button>
            ) : (
              <span style={{ width: 18 }} />
            )}
            <span className="mock-mono">{path.split('.').pop()}</span>
            {label && <span className="mock-muted">{label}</span>}
            {marks.map((m) => (
              <span key={m} className="permissions-mark" title={{ PK: '主キー', FK: '外部キー', NN: 'NULL 不可' }[m]}>
                {m}
              </span>
            ))}
          </div>
        </td>
        <td>
          <Select
            aria-label={`${path}の主権限`}
            value={setting?.primary ?? ''}
            options={[
              { value: '', label: '未設定（引き継ぐ）' },
              ...(['NONE', 'READ', 'UPDATE'] as const).map((l) => ({ value: l, label: LEVEL_LABEL[l] })),
            ]}
            onChange={(value) => change([path], { primary: (value || undefined) as Level | undefined })}
          />
        </td>
        <td>
          <span className={`permissions-level permissions-level--${level}`}>{LEVEL_LABEL[level]}</span>
        </td>
        <td className="mock-muted">{source}</td>
        <td>{aux('create')}</td>
        <td>{aux('remove')}</td>
      </tr>
    )
  }

  const keyword = text.trim().toLowerCase()
  return (
    <div className="mock-page">
      <div className="mock-page-header">
        <h1>権限</h1>
        <div className="mock-page-header-actions">
          <Button
            size="sm"
            variant="secondary"
            onClick={() => toast.show({ message: 'この接続の権限を YAML で出力します。' })}
          >
            YAML 出力
          </Button>
          <Button size="sm" variant="secondary" onClick={() => setImporting(true)}>
            YAML 取込
          </Button>
        </div>
      </div>

      <div className="permissions-subject">
        <FormField label="だれの権限か">
          <Select
            value={subjectId}
            options={SUBJECTS.map((s) => ({ value: s.id, label: `${s.kind}: ${s.name}` }))}
            onChange={(id) => {
              setSubjectId(id)
              setChecked(new Set())
            }}
          />
        </FormField>
        <FormField label="テーブルを絞り込む">
          <TextInput value={text} onChange={setText} placeholder="名前かコメント" />
        </FormField>
        {subject.groups.length > 0 && (
          <span className="mock-muted">
            入っているグループ: {subject.groups.map((id) => SUBJECTS.find((s) => s.id === id)!.name).join('、')}
            。本人の設定が、グループの設定より先に効きます。
          </span>
        )}
      </div>

      <div className="permissions-tree">
        <table>
          <colgroup>
            <col style={{ width: 40 }} />
            <col />
            <col style={{ width: 180 }} />
            <col style={{ width: 90 }} />
            <col style={{ width: 230 }} />
            <col style={{ width: 110 }} />
            <col style={{ width: 110 }} />
          </colgroup>
          <thead>
            <tr>
              <th />
              <th>対象</th>
              <th>設定</th>
              <th>実効</th>
              <th>どこから来たか</th>
              <th>行の追加</th>
              <th>行の削除</th>
            </tr>
          </thead>
          <tbody>
            {TREE.map((s) => {
              const tables = s.tables.filter((t) => !keyword || `${t.name} ${t.label}`.toLowerCase().includes(keyword))
              if (keyword && tables.length === 0) return null
              return [
                row(s.schema, 'スキーマ', 0, [], true),
                open.has(s.schema) &&
                  tables.map((t) => [
                    row(`${s.schema}.${t.name}`, t.label, 1, [], true),
                    open.has(`${s.schema}.${t.name}`) &&
                      t.columns.map((c) => {
                        const [name, ...marks] = c.split(' ')
                        return row(`${s.schema}.${t.name}.${name}`, '', 2, marks, false)
                      }),
                  ]),
              ]
            })}
          </tbody>
        </table>
      </div>

      {orphans.length > 0 && (
        <section className="mock-page">
          <h2>対象なし</h2>
          <p className="mock-muted">
            取り込んだ構造に無い名前の権限です。同じ名前のテーブルや列が戻ると、また効きます。
          </p>
          <table className="mock-list-table">
            <tbody>
              {orphans.map((name) => (
                <tr key={name}>
                  <td className="mock-mono">{name}</td>
                  <td>
                    <Button size="sm" variant="ghost" onClick={() => setOrphans(orphans.filter((o) => o !== name))}>
                      消す
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      {checked.size > 0 && (
        <div className="permissions-bulk">
          <strong>{checked.size} 件を選んでいます</strong>
          <div className="permissions-bulk-select">
            <Select
              aria-label="まとめて付ける主権限"
              value={bulk}
              options={[
                { value: 'READ', label: '主権限を「読む」にする' },
                { value: 'UPDATE', label: '主権限を「変える」にする' },
                { value: 'NONE', label: '主権限を「見せない」にする' },
                { value: '', label: '主権限を「未設定」に戻す' },
              ]}
              onChange={setBulk}
            />
          </div>
          <Button
            size="sm"
            onClick={() => {
              change([...checked], { primary: (bulk || undefined) as Level | undefined })
              setChecked(new Set())
            }}
          >
            まとめて付ける
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setChecked(new Set())}>
            選択を外す
          </Button>
        </div>
      )}

      <Modal open={importing} onClose={() => setImporting(false)} title="YAML 取込: 内容の確認" size="lg">
        <div className="mock-modal-body">
          <Alert variant="warning" title="この接続の権限を、すべて置き換えます">
            permissions-dev.yaml の内容にします。まだ何も変えていません。
          </Alert>
          <p>増える設定 2 件・変わる設定 1 件・消える設定 1 件（変わらない設定 5 件）</p>
          <table className="mock-list-table">
            <thead>
              <tr>
                <th>変化</th>
                <th>だれの</th>
                <th>対象</th>
                <th>今</th>
                <th>取込の後</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td>増える</td>
                <td>グループ 営業</td>
                <td className="mock-mono">sales.products.price</td>
                <td>未設定</td>
                <td>変える</td>
              </tr>
              <tr>
                <td>増える</td>
                <td>グループ 経理</td>
                <td className="mock-mono">sales</td>
                <td>未設定</td>
                <td>読む</td>
              </tr>
              <tr>
                <td>変わる</td>
                <td>グループ 営業</td>
                <td className="mock-mono">sales.orders</td>
                <td>行の削除: 不許可</td>
                <td>行の削除: 許可</td>
              </tr>
              <tr>
                <td>消える</td>
                <td>利用者 佐藤 花子</td>
                <td className="mock-mono">sales.customers.phone</td>
                <td>見せない</td>
                <td>未設定</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div className="mock-button-row">
          <Button variant="secondary" onClick={() => setImporting(false)}>
            やめる
          </Button>
          <Button
            variant="danger"
            onClick={() => {
              setImporting(false)
              toast.show({ message: 'モックでは取り込みません。', variant: 'info' })
            }}
          >
            すべて置き換える
          </Button>
        </div>
      </Modal>
    </div>
  )
}
