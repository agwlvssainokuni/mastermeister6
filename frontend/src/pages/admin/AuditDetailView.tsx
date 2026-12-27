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
import './AuditPage.css'
import { useTranslation } from 'react-i18next'
import type { PermissionValues, QueryExecution } from '../../api/types'
import { useApi } from '../../api/useApi'
import { Loadable } from '../../components/Status'
import { ExecutedSql } from '../query/ExecutedSql'
import { detailName, valueText } from './auditText'
import { permissionText } from './permissionText'

export interface AuditDetailViewProps {
  type: string
  detail: Record<string, unknown>
  timeZone: string
}

interface AppliedRow {
  operation: 'CREATE' | 'UPDATE' | 'DELETE'
  key: Record<string, string>
  columns?: string[]
}

interface ImportedChange {
  kind: 'ADDED' | 'CHANGED' | 'REMOVED'
  // 権限の取込
  subjectType?: 'USER' | 'GROUP'
  subject?: string
  scope?: string
  before?: PermissionValues | null
  after?: PermissionValues | null
  // 表示の調整の取込
  table?: string
  columns?: string[]
}

/** 並べ方を別に決めている項目と、画面に出さない番号 */
const SPECIAL = new Set(['before', 'after', 'rows', 'changes', 'executionId', 'savedQueryId'])

/** 監査の種類ごとの項目。変える前と後は並べ、行の一覧は表にする（UI-030）。 */
export function AuditDetailView({ type, detail, timeZone }: AuditDetailViewProps) {
  const { t } = useTranslation()
  const { before, after, rows, changes, executionId } = detail
  const plain = Object.entries(detail).filter(
    ([name, value]) => !SPECIAL.has(name) || ((name === 'rows' || name === 'changes') && !Array.isArray(value)),
  )
  return (
    <>
      {plain.length > 0 && (
        <dl className="audit-detail">
          {plain.map(([name, value]) => (
            <div key={name}>
              <dt>{detailName(name, value, t)}</dt>
              <dd>{valueText(type, name, value, t)}</dd>
            </div>
          ))}
        </dl>
      )}
      {(before !== undefined || after !== undefined) && (
        <table className="list-table" aria-label={t('audit.change')}>
          <thead>
            <tr>
              <th>{t('audit.details.before')}</th>
              <th>{t('audit.details.after')}</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td>{valueText(type, 'before', before ?? '–', t)}</td>
              <td>
                <strong>{valueText(type, 'after', after ?? '–', t)}</strong>
              </td>
            </tr>
          </tbody>
        </table>
      )}
      {Array.isArray(rows) && <AppliedRows rows={rows as AppliedRow[]} />}
      {Array.isArray(changes) && changes.length > 0 && <ImportedChanges changes={changes as ImportedChange[]} />}
      {typeof executionId === 'number' && <Executed id={executionId} timeZone={timeZone} />}
    </>
  )
}

function AppliedRows({ rows }: { rows: AppliedRow[] }) {
  const { t } = useTranslation()
  const operations = { CREATE: 'added', UPDATE: 'changed', DELETE: 'deleted' } as const
  return (
    <div className="scroll-list">
      <table className="list-table" aria-label={t('records.row')}>
        <thead>
          <tr>
            <th>{t('records.operation')}</th>
            <th>{t('audit.key')}</th>
            <th>{t('audit.columns')}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={`${row.operation}/${JSON.stringify(row.key)}`}>
              <td className="nowrap">{t(`records.states.${operations[row.operation]}`)}</td>
              <td className="mono">
                {Object.entries(row.key)
                  .map(([name, value]) => `${name}=${value}`)
                  .join(', ')}
              </td>
              <td className="mono">{row.columns?.join(', ')}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function ImportedChanges({ changes }: { changes: ImportedChange[] }) {
  const { t } = useTranslation()
  const permissions = changes[0]?.scope !== undefined
  return (
    <div className="scroll-list">
      <table className="list-table" aria-label={t('yaml.kind')}>
        <thead>
          <tr>
            <th>{t('yaml.kind')}</th>
            {permissions && <th>{t('yaml.subject')}</th>}
            <th>{t('yaml.target')}</th>
            <th>{t(permissions ? 'yaml.before' : 'audit.columns')}</th>
            {permissions && <th>{t('yaml.after')}</th>}
          </tr>
        </thead>
        <tbody>
          {changes.map((change) => (
            <tr key={`${change.subjectType}/${change.subject}/${change.scope ?? change.table}`}>
              <td className="nowrap">{t(`yaml.kinds.${change.kind}`)}</td>
              {permissions && (
                <td>
                  {t('permissions.subjectLabel', {
                    kind: t(change.subjectType === 'USER' ? 'permissions.user' : 'permissions.group'),
                    name: change.subject,
                  })}
                </td>
              )}
              <td className="mono">{change.scope ?? change.table}</td>
              <td>{permissions ? permissionText(change.before ?? null, t) : change.columns?.join(', ')}</td>
              {permissions && <td>{permissionText(change.after ?? null, t)}</td>}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** 実行した SQL。監査には番号だけを残してあるので、履歴から読む */
function Executed({ id, timeZone }: { id: number; timeZone: string }) {
  const found = useApi<QueryExecution>({ method: 'GET', path: `/api/query-history/${id}` })
  return <Loadable state={found}>{(execution) => <ExecutedSql execution={execution} timeZone={timeZone} />}</Loadable>
}
