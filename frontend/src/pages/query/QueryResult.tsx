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
import { Alert, Button } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import type { QueryResult as Result, ValueType } from '../../api/types'
import { CsvExport } from '../../components/CsvExport'
import { DataGrid } from '../../components/DataGrid'
import { ErrorAlert } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'
import { formatValue, isNumeric } from '../../components/value'

export interface QueryResultProps {
  connectionId: string
  first: Result
  timeZone: string
  /** CSV の名前に使う */
  name: string
}

/** 実行の結果（QRY-002）。続きのページは、同じ実行の続きとして読む。 */
export function QueryResult({ connectionId, first, timeZone, name }: QueryResultProps) {
  const { t, i18n } = useTranslation()
  const [result, setResult] = useState(first)
  const [exporting, setExporting] = useState(false)
  const { running, error, run } = useSubmit()
  const base = `/api/connections/${connectionId}/queries/executions/${first.executionId}`
  const show = (page: number) =>
    void run(async () => setResult(await call<Result>('POST', `${base}/rows`, { page, size: first.size })))
  const number = (value: number) => value.toLocaleString(i18n.language)
  const from = (result.page - 1) * result.size + 1

  return (
    <section className="stack" aria-label={t('query.result')}>
      <div className="query-result-head">
        <h2>{t('query.result')}</h2>
        <span className="muted" role="status">
          {result.rows.length === 0
            ? t('records.zero')
            : t(result.hasNext || result.limited ? 'query.rangeMore' : 'query.rangeAll', {
                from: number(from),
                to: number(from + result.rows.length - 1),
              })}
          {' ・ '}
          {t('query.seconds', { n: (result.elapsedMillis / 1000).toFixed(3) })}
        </span>
        <Button size="sm" variant="secondary" onClick={() => setExporting(true)}>
          {t('records.export')}
        </Button>
      </div>
      {error && <ErrorAlert error={error} />}
      <DataGrid
        aria-label={t('query.result')}
        columns={result.columns.map((column, index) => ({
          key: String(index),
          header: column.name,
          align: isNumeric(column.valueType) ? 'end' : 'start',
          render: (row: { values: (string | null)[] }) => (
            <ResultValue value={row.values[index] ?? null} type={column.valueType} timeZone={timeZone} />
          ),
        }))}
        rows={result.rows.map((values, index) => ({ id: String(from + index), values }))}
        rowId={(row) => row.id}
        emptyMessage={t('query.noRow')}
      />
      {result.limited && (
        <Alert variant="info">{t('query.limited', { n: number(from + result.rows.length - 1) })}</Alert>
      )}
      {(result.page > 1 || result.hasNext) && (
        <div className="button-row button-row--top">
          <Button
            size="sm"
            variant="secondary"
            disabled={result.page === 1 || running}
            onClick={() => show(result.page - 1)}
          >
            {t('records.previous')}
          </Button>
          <Button
            size="sm"
            variant="secondary"
            disabled={!result.hasNext || running}
            onClick={() => show(result.page + 1)}
          >
            {t('records.next')}
          </Button>
        </div>
      )}
      {exporting && (
        <CsvExport path={`${base}/export`} query={{}} name={name} onClose={() => setExporting(false)}>
          <p>{t('query.exportText')}</p>
        </CsvExport>
      )}
    </section>
  )
}

function ResultValue({ value, type, timeZone }: { value: string | null; type: ValueType; timeZone: string }) {
  const { t } = useTranslation()
  const note =
    value === null
      ? 'NULL'
      : type === 'BINARY'
        ? t('records.binary')
        : value === ''
          ? t('records.emptyString')
          : undefined
  return note === undefined ? (
    <>{formatValue(value ?? '', type, timeZone)}</>
  ) : (
    <span className="data-grid-null">{note}</span>
  )
}
