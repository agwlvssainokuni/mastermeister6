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

import './TablesPage.css'
import { Badge, FormField, TextInput } from 'make-you-chic-ui'
import { useState } from 'react'
import { TABLES } from '../data'

export function TablesPage({ onOpen }: { onOpen: (schema: string, name: string) => void }) {
  const [text, setText] = useState('')
  const rows = TABLES.filter((t) =>
    `${t.schema}.${t.name} ${t.label} ${t.comment}`.toLowerCase().includes(text.trim().toLowerCase()),
  )
  const schemas = [...new Set(rows.map((t) => t.schema))]
  return (
    <div className="mock-page">
      <h1>データ</h1>
      <div className="tables-search">
        <FormField label="テーブルを探す" helperText="名前・表示名・コメントの一部で絞り込みます。">
          <TextInput value={text} onChange={setText} placeholder="例: 顧客" />
        </FormField>
      </div>
      {schemas.map((schema) => (
        <section key={schema}>
          <h2>{schema}</h2>
          <table className="mock-list-table">
            <thead>
              <tr>
                <th>表示名</th>
                <th>テーブル</th>
                <th>コメント</th>
                <th>種類</th>
                <th>できること</th>
              </tr>
            </thead>
            <tbody>
              {rows
                .filter((t) => t.schema === schema)
                .map((t) => (
                  <tr key={t.name}>
                    <td>
                      <button type="button" className="mock-link-button" onClick={() => onOpen(t.schema, t.name)}>
                        {t.label}
                      </button>
                    </td>
                    <td className="mock-mono">{t.name}</td>
                    <td>{t.comment}</td>
                    <td>{t.kind === 'ビュー' ? <Badge variant="secondary">ビュー</Badge> : t.kind}</td>
                    <td>{t.can}</td>
                  </tr>
                ))}
            </tbody>
          </table>
        </section>
      ))}
      {rows.length === 0 && <p className="mock-muted">「{text}」に当たるテーブルはありません。</p>}
    </div>
  )
}
