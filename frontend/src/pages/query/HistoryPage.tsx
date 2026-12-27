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
import { Badge, Button, FormField, Modal, Select, TextInput } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import type { HistoryOptions, PageOf, QueryExecution } from '../../api/types'
import { useApi } from '../../api/useApi'
import { useConnections } from '../../app/connections'
import { useUser } from '../../app/session'
import { Page } from '../../components/Page'
import { Pager } from '../../components/Pager'
import { Loadable } from '../../components/Status'
import { useDateTime } from '../../components/useDateTime'
import { useDebounced } from '../../components/useDebounced'
import { browserTimeZone, formatValue, toInstant } from '../../components/value'
import type { ParameterType } from './parameters'

/** 絞り込みの欄。空の文字は、絞り込まないこと */
interface Filter {
  from: string
  to: string
  connectionId: string
  schema: string
  text: string
  kind: string
  success: string
  userId: string
}

const orNull = (value: string) => (value === '' ? null : value)

const named = (entries: { id: number; name: string }[] | undefined) =>
  (entries ?? []).map((entry) => ({ value: String(entry.id), label: entry.name }))

/** 実行の履歴（QRY-040〜042）。 */
export function HistoryPage() {
  const { t } = useTranslation()
  const user = useUser()
  const timeZone = user.timeZone ?? browserTimeZone()
  const { connectionId = '' } = useParams()
  const [filter, setFilter] = useState<Filter>({
    from: '',
    to: '',
    connectionId,
    schema: '',
    text: '',
    kind: '',
    success: '',
    userId: '',
  })
  const [page, setPage] = useState(1)
  const [detail, setDetail] = useState<QueryExecution | null>(null)
  const used = useDebounced(filter)
  const options = useApi<HistoryOptions>({ method: 'GET', path: '/api/query-history/options' })
  const found = useApi<PageOf<QueryExecution>>({
    method: 'POST',
    path: '/api/query-history/search',
    body: {
      from: used.from === '' ? null : toInstant(used.from, timeZone),
      to: used.to === '' ? null : toInstant(used.to, timeZone),
      connectionId: orNull(used.connectionId),
      schema: orNull(used.schema),
      text: orNull(used.text),
      kind: orNull(used.kind),
      success: used.success === '' ? null : used.success === 'true',
      userId: orNull(used.userId),
      page,
    },
  })
  const set = (patch: Partial<Filter>) => {
    setFilter((previous) => ({ ...previous, ...patch }))
    setPage(1)
  }
  const all = { value: '', label: t('history.all') }
  const select = (name: keyof Filter, choices: { value: string; label: string }[]) => (
    <FormField label={t(`history.${name}`)}>
      <Select value={filter[name]} options={[all, ...choices]} onChange={(value) => set({ [name]: value })} />
    </FormField>
  )
  const connections = named(options.latest?.connections)
  const { current } = useConnections()
  if (!connections.some((entry) => entry.value === connectionId) && current) {
    // まだ1度も実行していない接続でも、現在の接続は選んだままにする
    connections.push({ value: connectionId, label: current.name })
  }

  return (
    <Page title={t('history.title')}>
      <div className="query-filter">
        <FormField label={t('history.from')}>
          <TextInput type="datetime-local" value={filter.from} onChange={(from) => set({ from })} />
        </FormField>
        <FormField label={t('history.to')}>
          <TextInput type="datetime-local" value={filter.to} onChange={(to) => set({ to })} />
        </FormField>
        {select('connectionId', connections)}
        {select(
          'schema',
          (options.latest?.schemas ?? []).map((name) => ({ value: name, label: name })),
        )}
        {select('kind', [
          { value: 'SAVED', label: t('history.saved') },
          { value: 'DIRECT', label: t('history.direct') },
        ])}
        {select('success', [
          { value: 'true', label: t('history.succeeded') },
          { value: 'false', label: t('history.failed') },
        ])}
        {user.admin && select('userId', named(options.latest?.users))}
        <FormField label={t('history.text')}>
          <TextInput value={filter.text} onChange={(text) => set({ text })} />
        </FormField>
      </div>
      <Loadable state={found}>
        {(result) =>
          result.total === 0 ? (
            <p className="muted">{t('history.empty')}</p>
          ) : (
            <>
              <HistoryTable executions={result.items} showUser={user.admin} onDetail={setDetail} />
              <Pager page={page} size={result.size} total={result.total} onChange={setPage} />
            </>
          )
        }
      </Loadable>
      {detail && <HistoryDetail execution={detail} timeZone={timeZone} onClose={() => setDetail(null)} />}
    </Page>
  )
}

function useResultText() {
  const { t, i18n } = useTranslation()
  return (execution: QueryExecution) =>
    execution.rowCount === null
      ? '–'
      : t(execution.moreRows ? 'history.rowsMore' : 'history.rows', {
          n: execution.rowCount.toLocaleString(i18n.language),
        })
}

/** もう一度開くための道。実行したときの接続で開く。使えなくなった接続なら無い */
function ReopenLink({ execution }: { execution: QueryExecution }) {
  const { t } = useTranslation()
  const { connections } = useConnections()
  const usable = connections.latest?.some((connection) => connection.id === execution.connectionId)
  return usable ? (
    <Link className="link-button nowrap" to={`/c/${execution.connectionId}/query?history=${execution.id}`}>
      {t('history.reopen')}
    </Link>
  ) : (
    <span className="muted">{t('history.notUsable')}</span>
  )
}

function Outcome({ execution }: { execution: QueryExecution }) {
  const { t } = useTranslation()
  const known = ['SQL_FAILED', 'TARGET_DB_TIMEOUT', 'TARGET_DB_UNAVAILABLE'] as const
  const reason = known.find((code) => code === execution.result)
  return execution.result === 'SUCCESS' ? (
    <Badge variant="success">{t('history.succeeded')}</Badge>
  ) : (
    <Badge variant="danger">{reason ? t(`history.failures.${reason}`) : t('history.failed')}</Badge>
  )
}

function HistoryTable(props: {
  executions: QueryExecution[]
  showUser: boolean
  onDetail: (execution: QueryExecution) => void
}) {
  const { t } = useTranslation()
  const dateTime = useDateTime()
  const rowsText = useResultText()
  return (
    <table className="list-table" aria-label={t('history.title')}>
      <thead>
        <tr>
          <th>{t('history.executedAt')}</th>
          {props.showUser && <th>{t('history.userId')}</th>}
          <th>{t('history.target')}</th>
          <th>SQL</th>
          <th>{t('history.success')}</th>
          <th aria-label={t('grid.actions')} />
        </tr>
      </thead>
      <tbody>
        {props.executions.map((execution) => (
          <tr key={execution.id}>
            <td className="nowrap">{dateTime(execution.executedAt)}</td>
            {props.showUser && <td>{execution.userName}</td>}
            <td>
              {execution.connectionName}
              <div className="muted mono">{execution.schema}</div>
            </td>
            <td>
              {execution.savedQueryName && <strong>{execution.savedQueryName}</strong>}
              <div className="query-sql query-sql--short">{execution.sql.replace(/\s+/g, ' ')}</div>
            </td>
            <td className="nowrap">
              <Outcome execution={execution} />
              <div className="muted">
                {rowsText(execution)} ・ {t('query.seconds', { n: (execution.elapsedMillis / 1000).toFixed(3) })}
              </div>
            </td>
            <td>
              <div className="list-table-actions">
                <Button size="sm" variant="ghost" onClick={() => props.onDetail(execution)}>
                  {t('records.detail')}
                </Button>
                <ReopenLink execution={execution} />
              </div>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function HistoryDetail(props: { execution: QueryExecution; timeZone: string; onClose: () => void }) {
  const { t } = useTranslation()
  const dateTime = useDateTime()
  const { execution, timeZone } = props
  return (
    <Modal open onClose={props.onClose} title={t('history.detailTitle')} size="lg" closeLabel={t('common.close')}>
      <div className="stack">
        <p className="muted">
          {dateTime(execution.executedAt)} ・ {execution.userName} ・ {execution.connectionName} / {execution.schema}
        </p>
        {execution.savedQueryName && <p>{t('history.wasSaved', { name: execution.savedQueryName })}</p>}
        <pre className="query-sql">{execution.sql}</pre>
        {execution.parameters.length > 0 && (
          <table className="list-table" aria-label={t('history.parameters')}>
            <thead>
              <tr>
                <th>{t('history.parameters')}</th>
                <th>{t('history.type')}</th>
                <th>{t('filter.value')}</th>
              </tr>
            </thead>
            <tbody>
              {execution.parameters.map((parameter) => (
                <tr key={parameter.name}>
                  <td className="mono">:{parameter.name}</td>
                  <td>{t(`query.types.${parameter.type as ParameterType}`)}</td>
                  <td>
                    {parameter.multiple
                      ? (parameter.values ?? []).map((value) => formatValue(value, parameter.type, timeZone)).join(', ')
                      : parameter.value === null
                        ? 'NULL'
                        : parameter.value === ''
                          ? t('records.emptyString')
                          : formatValue(parameter.value, parameter.type, timeZone)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <div className="button-row">
        <ReopenLink execution={execution} />
        <Button variant="secondary" onClick={props.onClose}>
          {t('common.close')}
        </Button>
      </div>
    </Modal>
  )
}
