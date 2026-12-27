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
import { Alert } from 'make-you-chic-ui'
import { useTranslation } from 'react-i18next'
import type { LocatedError } from '../api/problem'
import { reasonText } from './problemText'

/** 送ったファイルの中の誤りを、行と場所を付けてすべて出す（PRM-031・REC-052）。 */
export function LocatedErrors({ errors }: { errors: LocatedError[] }) {
  const { t } = useTranslation()
  return (
    <>
      <Alert variant="danger">{t('yaml.errorTitle', { n: errors.length })}</Alert>
      <div className="scroll-list">
        <table className="list-table" aria-label={t('yaml.reason')}>
          <thead>
            <tr>
              <th>{t('yaml.line')}</th>
              <th>{t('yaml.location')}</th>
              <th>{t('yaml.reason')}</th>
            </tr>
          </thead>
          <tbody>
            {errors.map((error) => (
              <tr key={`${error.line}/${error.location}/${error.reason}`}>
                <td>{error.line}</td>
                <td className="mono">{error.location}</td>
                <td>{reasonText(error.reason, t)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  )
}
