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
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import type { TableSummary } from '../../api/types'
import { useApi } from '../../api/useApi'
import { labelText } from '../../components/labels'
import { Page } from '../../components/Page'
import { Loadable } from '../../components/Status'

export function structurePath(connectionId: string | number, schema: string, table: string): string {
  return `/c/${connectionId}/data/structure?${new URLSearchParams({ schema, table })}`
}

export function tablePath(connectionId: string | number, schema: string, table: string): string {
  return `/c/${connectionId}/data/table?${new URLSearchParams({ schema, table })}`
}

/** テーブルの一覧（REC-001）。 */
export function TablesPage() {
  const { t } = useTranslation()
  const { connectionId = '' } = useParams()
  const [text, setText] = useState('')
  const tables = useApi<TableSummary[]>({ method: 'POST', path: `/api/connections/${connectionId}/tables` })
  return (
    <Page title={t('tables.title')}>
      <Loadable state={tables}>
        {(all) => {
          const keyword = text.trim().toLowerCase()
          const rows = all.filter((table) =>
            `${table.schema}.${table.name} ${table.label?.ja ?? ''} ${table.label?.en ?? ''} ${table.remarks ?? ''}`
              .toLowerCase()
              .includes(keyword),
          )
          const schemas = [...new Set(rows.map((table) => table.schema))]
          return (
            <>
              <div className="tables-search">
                <FormField label={t('tables.search')} helperText={t('tables.searchHelp')}>
                  <TextInput value={text} onChange={setText} placeholder={t('tables.searchPlaceholder')} />
                </FormField>
              </div>
              {schemas.map((schema) => (
                <section key={schema} className="tables-section">
                  <h2>{schema}</h2>
                  <TableList
                    connectionId={connectionId}
                    label={schema}
                    tables={rows.filter((table) => table.schema === schema)}
                  />
                </section>
              ))}
              {rows.length === 0 && (
                <p className="muted">{all.length === 0 ? t('tables.empty') : t('tables.noMatch', { text })}</p>
              )}
            </>
          )
        }}
      </Loadable>
    </Page>
  )
}

function TableList(props: { connectionId: string; label: string; tables: TableSummary[] }) {
  const { t, i18n } = useTranslation()
  const can = (table: TableSummary) =>
    [
      t('tables.read'),
      table.canCreate && t('tables.create'),
      table.canUpdate && t('tables.update'),
      table.canDelete && t('tables.delete'),
    ]
      .filter(Boolean)
      .join(' / ')
  return (
    <table className="list-table" aria-label={props.label}>
      <colgroup>
        <col style={{ width: '32%' }} />
        <col />
        <col style={{ width: 110 }} />
        <col style={{ width: 220 }} />
      </colgroup>
      <thead>
        <tr>
          <th>{t('tables.name')}</th>
          <th>{t('tables.remarks')}</th>
          <th>{t('tables.kind')}</th>
          <th>{t('tables.can')}</th>
        </tr>
      </thead>
      <tbody>
        {props.tables.map((table) => (
          <tr key={table.name}>
            <td>
              <Link
                className={`link-button${table.label ? '' : ' mono'}`}
                to={tablePath(props.connectionId, table.schema, table.name)}
              >
                {labelText(table.label, i18n.language) ?? table.name}
              </Link>
              {table.label && <span className="mono muted"> {table.name}</span>}
            </td>
            <td>{table.remarks}</td>
            <td>{table.view ? <Badge variant="secondary">{t('tables.view')}</Badge> : t('tables.table')}</td>
            <td>{can(table)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
