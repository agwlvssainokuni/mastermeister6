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
import { useMemo } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams, useSearchParams } from 'react-router'
import type { ColumnDefinition, PageOf, Row, TableDefinition } from '../../api/types'
import { useApi } from '../../api/useApi'
import { useUser } from '../../app/session'
import { DataGrid, type DataGridColumn, type DataGridSort } from '../../components/DataGrid'
import { Page } from '../../components/Page'
import { Pager } from '../../components/Pager'
import { Loadable } from '../../components/Status'
import { browserTimeZone, formatValue, isNumeric } from '../../components/value'
import { NotFoundPage } from '../StatusPages'
import { structurePath } from './TablesPage'

const SIZES = [20, 50, 100, 200]
const DEFAULT_SIZE = 50

/** 行の一覧（REC-003）。並びとページは URL に含め、再読み込みや共有で同じ表示にする。 */
export function RecordsPage() {
  const { connectionId = '' } = useParams()
  const [params] = useSearchParams()
  const schema = params.get('schema')
  const table = params.get('table')
  if (!schema || !table) return <NotFoundPage />
  // テーブルが変わったら、前のテーブルの表示を残さない
  return (
    <Records
      key={JSON.stringify([connectionId, schema, table])}
      connectionId={connectionId}
      schema={schema}
      table={table}
    />
  )
}

function positive(text: string | null, fallback: number): number {
  const value = Number(text)
  return Number.isInteger(value) && value >= 1 ? value : fallback
}

function Records({ connectionId, schema, table }: { connectionId: string; schema: string; table: string }) {
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const page = positive(params.get('page'), 1)
  const wanted = positive(params.get('size'), DEFAULT_SIZE)
  const size = SIZES.includes(wanted) ? wanted : DEFAULT_SIZE
  const sortKey = params.get('sort')
  const sort: DataGridSort | null =
    sortKey === null ? null : { key: sortKey, direction: params.get('dir') === 'desc' ? 'desc' : 'asc' }

  const base = `/api/connections/${connectionId}`
  const definition = useApi<TableDefinition>({
    method: 'POST',
    path: `${base}/tables/definition`,
    body: { schema, table },
  })
  const rows = useApi<PageOf<Row>>({
    method: 'POST',
    path: `${base}/records/search`,
    body: {
      schema,
      table,
      sort: sort === null ? [] : [{ column: sort.key, direction: sort.direction.toUpperCase() }],
      page,
      size,
    },
  })

  const update = (changes: Record<string, string | null>) =>
    setParams((previous) => {
      const next = new URLSearchParams(previous)
      for (const [name, value] of Object.entries(changes)) {
        if (value === null) next.delete(name)
        else next.set(name, value)
      }
      return next
    })
  /** 昇順 → 降順 → 並べ替えなし、の順に切り替える。 */
  const onSort = (key: string) => {
    if (sort?.key !== key) update({ sort: key, dir: null, page: null })
    else if (sort.direction === 'asc') update({ dir: 'desc', page: null })
    else update({ sort: null, dir: null, page: null })
  }

  return (
    <Page
      title={table}
      fill
      actions={
        <Link className="link-button" to={structurePath(connectionId, schema, table)}>
          {t('records.structure')}
        </Link>
      }
      before={
        <Link className="link-button" to={`/c/${connectionId}/data`}>
          {t('records.back')}
        </Link>
      }
      note={
        <span className="muted">
          {schema}
          {definition.data?.remarks && ` – ${definition.data.remarks}`}
        </span>
      }
    >
      <Loadable state={definition}>
        {(def) => (
          <Loadable state={rows}>
            {(result) => (
              <>
                <Rows definition={def} rows={result.items} sort={sort} onSort={onSort} />
                <Pager
                  page={page}
                  size={size}
                  total={result.total}
                  sizes={SIZES}
                  onChange={(nextPage, nextSize) =>
                    update({
                      page: nextPage === 1 ? null : String(nextPage),
                      size: nextSize === DEFAULT_SIZE ? null : String(nextSize),
                    })
                  }
                />
              </>
            )}
          </Loadable>
        )}
      </Loadable>
    </Page>
  )
}

interface RowsProps {
  definition: TableDefinition
  rows: Row[]
  sort: DataGridSort | null
  onSort: (key: string) => void
}

function Rows({ definition, rows, sort, onSort }: RowsProps) {
  const { t } = useTranslation()
  const timeZone = useUser().timeZone ?? browserTimeZone()
  const columns = useMemo(
    () =>
      definition.columns.map((column): DataGridColumn<Row> => ({
        key: column.name,
        header: column.name,
        subHeader: column.remarks ?? undefined,
        primaryKey: column.primaryKey,
        align: isNumeric(column.valueType) ? 'end' : 'start',
        sortable: column.valueType !== 'BINARY' && column.valueType !== 'OTHER',
        render: (row) => <Value row={row} column={column} timeZone={timeZone} />,
      })),
    [definition, timeZone],
  )
  // 主キーの無いテーブルでは、行を見分けるものが無いため、並びの番号を使う
  const ids = new Map(rows.map((row, index) => [row, row.key === null ? `#${index}` : JSON.stringify(row.key)]))
  return (
    <DataGrid
      aria-label={t('records.list', { name: definition.name })}
      columns={columns}
      rows={rows}
      rowId={(row) => ids.get(row) ?? ''}
      sort={sort}
      onSort={onSort}
      emptyMessage={t('records.empty')}
      fill
    />
  )
}

function Value({ row, column, timeZone }: { row: Row; column: ColumnDefinition; timeZone: string }) {
  const { t } = useTranslation()
  const value = row.values[column.name]
  if (value === null || value === undefined) return <span className="data-grid-null">NULL</span>
  if (column.valueType === 'BINARY') return <span className="data-grid-null">{t('records.binary')}</span>
  if (value === '') return <span className="data-grid-null">{t('records.emptyString')}</span>
  return (
    <>
      {formatValue(value, column.valueType, timeZone)}
      {row.truncated.includes(column.name) && <span title={t('records.truncated')}>…</span>}
    </>
  )
}
