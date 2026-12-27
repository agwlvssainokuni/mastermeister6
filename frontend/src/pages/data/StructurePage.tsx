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
import { useTranslation } from 'react-i18next'
import { Link, useParams, useSearchParams } from 'react-router'
import type { TableDefinition } from '../../api/types'
import { useApi } from '../../api/useApi'
import { Page } from '../../components/Page'
import { Loadable } from '../../components/Status'
import { NotFoundPage } from '../StatusPages'
import { structurePath, tablePath } from './TablesPage'

/** テーブルの構造（CON-024）。 */
export function StructurePage() {
  const { t } = useTranslation()
  const { connectionId = '' } = useParams()
  const [params] = useSearchParams()
  const schema = params.get('schema')
  const table = params.get('table')
  const definition = useApi<TableDefinition>(
    schema && table
      ? { method: 'POST', path: `/api/connections/${connectionId}/tables/definition`, body: { schema, table } }
      : null,
  )
  if (!schema || !table) return <NotFoundPage />
  return (
    <Page
      title={t('structure.title', { name: table })}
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
      actions={
        <Link className="link-button" to={tablePath(connectionId, schema, table)}>
          {t('structure.toRecords')}
        </Link>
      }
    >
      <Loadable state={definition}>
        {(def) => (
          <>
            <Columns definition={def} />
            <Constraints definition={def} connectionId={connectionId} />
            <p className="muted">{t('structure.hidden')}</p>
          </>
        )}
      </Loadable>
    </Page>
  )
}

function Columns({ definition }: { definition: TableDefinition }) {
  const { t } = useTranslation()
  return (
    <>
      <h2>{t('structure.columns')}</h2>
      <table className="list-table" aria-label={t('structure.columns')}>
        <thead>
          <tr>
            <th>{t('structure.name')}</th>
            <th>{t('structure.type')}</th>
            <th>{t('structure.nullable')}</th>
            <th>{t('structure.defaultValue')}</th>
            <th>{t('structure.remarks')}</th>
          </tr>
        </thead>
        <tbody>
          {definition.columns.map((column) => (
            <tr key={column.name}>
              <td className="mono nowrap">
                {column.name}{' '}
                {column.primaryKey && (
                  <span className="key-mark" title={t('structure.primaryKey')}>
                    PK
                  </span>
                )}
              </td>
              <td className="mono nowrap">{typeText(column)}</td>
              <td>{column.nullable ? t('structure.nullableYes') : t('structure.nullableNo')}</td>
              <td className="mono">
                {column.autoNumber ? <span className="muted">{t('structure.autoNumber')}</span> : column.defaultValue}
              </td>
              <td>{column.remarks}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}

/** DB の型の名前に、長さか桁数を付ける。名前にすでに入っていれば付けない。 */
export function typeText(
  column: Pick<TableDefinition['columns'][number], 'typeName' | 'maxLength' | 'precision' | 'scale'>,
) {
  if (column.typeName.includes('(')) return column.typeName
  const size =
    column.maxLength ??
    (column.precision === null ? null : [column.precision, column.scale].filter((value) => value !== null).join(', '))
  return size === null ? column.typeName : `${column.typeName}(${size})`
}

function Constraints({ definition, connectionId }: { definition: TableDefinition; connectionId: string }) {
  const { t } = useTranslation()
  const { primaryKey, uniques, foreignKeys } = definition
  return (
    <>
      {primaryKey.length > 0 && (
        <section className="structure-section">
          <h2>{t('structure.primaryKey')}</h2>
          <p className="mono">{primaryKey.join(', ')}</p>
        </section>
      )}
      {uniques.length > 0 && (
        <section className="structure-section">
          <h2>{t('structure.uniques')}</h2>
          <table className="list-table" aria-label={t('structure.uniques')}>
            <thead>
              <tr>
                <th>{t('structure.name')}</th>
                <th>{t('structure.columns')}</th>
              </tr>
            </thead>
            <tbody>
              {uniques.map((unique) => (
                <tr key={unique.name}>
                  <td className="mono">{unique.name}</td>
                  <td className="mono">{unique.columns.join(', ')}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      {foreignKeys.length > 0 && (
        <section className="structure-section">
          <h2>{t('structure.foreignKeys')}</h2>
          <table className="list-table" aria-label={t('structure.foreignKeys')}>
            <thead>
              <tr>
                <th>{t('structure.name')}</th>
                <th>{t('structure.columns')}</th>
                <th>{t('structure.references')}</th>
              </tr>
            </thead>
            <tbody>
              {foreignKeys.map((key) => (
                <tr key={key.name}>
                  <td className="mono">{key.name}</td>
                  <td className="mono">{key.columns.join(', ')}</td>
                  <td className="mono">
                    <Link className="link-button mono" to={structurePath(connectionId, key.refSchema, key.refTable)}>
                      {key.refSchema}.{key.refTable}
                    </Link>{' '}
                    ({key.refColumns.join(', ')})
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </>
  )
}
