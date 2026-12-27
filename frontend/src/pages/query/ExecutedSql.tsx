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
import { useTranslation } from 'react-i18next'
import type { QueryExecution } from '../../api/types'
import { formatValue } from '../../components/value'
import type { ParameterType } from './parameters'

/** 実行した SQL と、そのときのパラメータの値 */
export function ExecutedSql({ execution, timeZone }: { execution: QueryExecution; timeZone: string }) {
  const { t } = useTranslation()
  return (
    <>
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
    </>
  )
}
