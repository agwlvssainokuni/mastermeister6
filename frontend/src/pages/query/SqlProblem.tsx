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
import type { ApiError, Problem } from '../../api/problem'
import { ErrorAlert } from '../../components/Status'

/** SQL の誤り（QRY-004・QRY-012）。どこのことかと、対象DB の文言も出す。 */
export function SqlProblem({ problem, tone = 'danger' }: { problem: Problem; tone?: 'danger' | 'warning' }) {
  const { t } = useTranslation()
  const place = [
    problem.token && `「${problem.token}」`,
    problem.line !== undefined && t('query.position', { line: problem.line, column: problem.column }),
  ].filter(Boolean)
  return (
    <Alert variant={tone} title={problem.title}>
      {problem.detail} {place.length > 0 && <span className="mono">{place.join(' ')}</span>}
      {problem.databaseMessage && <div className="query-message">{problem.databaseMessage}</div>}
    </Alert>
  )
}

export function QueryError({ error }: { error: ApiError }) {
  return ['SQL_REJECTED', 'SQL_FAILED'].includes(error.problem.code) ? (
    <SqlProblem problem={error.problem} />
  ) : (
    <ErrorAlert error={error} />
  )
}
