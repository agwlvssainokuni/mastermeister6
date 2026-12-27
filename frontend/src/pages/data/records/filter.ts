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
import type { ColumnDefinition, ValueType } from '../../../api/types'
import type { DataGridSort } from '../../../components/DataGrid'

export type Operator =
  | 'EQ'
  | 'NE'
  | 'LT'
  | 'LE'
  | 'GT'
  | 'GE'
  | 'BETWEEN'
  | 'IN'
  | 'CONTAINS'
  | 'NOT_CONTAINS'
  | 'STARTS_WITH'
  | 'ENDS_WITH'
  | 'IS_NULL'
  | 'IS_NOT_NULL'

export interface Condition {
  column: string
  operator: Operator
  values: string[]
}

/** 使っている絞り込みと並び。URL に含める（UI-003） */
export interface Filter {
  conditions: Condition[]
  where: string
  sort: DataGridSort | null
  orderBy: string
}

const NULLS: Operator[] = ['IS_NULL', 'IS_NOT_NULL']
const ORDERED: Operator[] = ['EQ', 'NE', 'GE', 'LE', 'GT', 'LT', 'BETWEEN', 'IN', ...NULLS]

/** 使える演算子（REC-011）。先頭が、列を選んだときの初めの値 */
export function operatorsOf(column: Pick<ColumnDefinition, 'valueType' | 'options'>): Operator[] {
  const byType: Record<ValueType, Operator[]> = {
    STRING: ['CONTAINS', 'EQ', 'NE', 'NOT_CONTAINS', 'STARTS_WITH', 'ENDS_WITH', 'IN', ...NULLS],
    INTEGER: ORDERED,
    DECIMAL: ORDERED,
    DATE: ORDERED,
    TIME: ORDERED,
    // 日時の並びは、文字で書くと形を間違えやすいため、選べるようにしない（範囲か、手入力の条件を使う）
    DATETIME: ORDERED.filter((operator) => operator !== 'IN'),
    DATETIME_TZ: ORDERED.filter((operator) => operator !== 'IN'),
    BOOLEAN: ['EQ', ...NULLS],
    UUID: ['EQ', 'NE', 'IN', ...NULLS],
    BINARY: NULLS,
    OTHER: NULLS,
  }
  const operators = byType[column.valueType]
  // 選択肢のある列は、選んで比べるのがいちばん多い
  return column.options.length > 0 ? ['EQ', ...operators.filter((operator) => operator !== 'EQ')] : operators
}

/** 演算子が要る値の数。いくつでもよければ null */
export function valueCount(operator: Operator): number | null {
  if (NULLS.includes(operator)) return 0
  if (operator === 'IN') return null
  return operator === 'BETWEEN' ? 2 : 1
}

const OPERATORS = new Set<string>([...ORDERED, 'CONTAINS', 'NOT_CONTAINS', 'STARTS_WITH', 'ENDS_WITH'])

function parseCondition(text: string): Condition | undefined {
  try {
    const parsed: unknown = JSON.parse(text)
    if (!Array.isArray(parsed) || !parsed.every((item) => typeof item === 'string')) return undefined
    const [column, operator, ...values] = parsed as string[]
    return column !== undefined && operator !== undefined && OPERATORS.has(operator)
      ? { column, operator: operator as Operator, values }
      : undefined
  } catch {
    return undefined
  }
}

/** URL から読む。読めない条件は無いものとする。 */
export function readFilter(params: URLSearchParams): Filter {
  const sort = params.get('sort')
  return {
    conditions: params.getAll('f').flatMap((text) => parseCondition(text) ?? []),
    where: params.get('where') ?? '',
    sort: sort === null ? null : { key: sort, direction: params.get('dir') === 'desc' ? 'desc' : 'asc' },
    orderBy: params.get('orderBy') ?? '',
  }
}

/** 絞り込みを URL に書く。条件が変わったら、最初のページに戻す。 */
export function writeFilter(params: URLSearchParams, filter: Filter): URLSearchParams {
  const next = new URLSearchParams(params)
  for (const name of ['f', 'where', 'sort', 'dir', 'orderBy', 'page']) next.delete(name)
  for (const { column, operator, values } of filter.conditions) {
    next.append('f', JSON.stringify([column, operator, ...values]))
  }
  if (filter.where.trim() !== '') next.set('where', filter.where.trim())
  if (filter.orderBy.trim() !== '') next.set('orderBy', filter.orderBy.trim())
  if (filter.sort) {
    next.set('sort', filter.sort.key)
    if (filter.sort.direction === 'desc') next.set('dir', 'desc')
  }
  return next
}

/** 値を入れていない条件は、使わない。 */
export function isComplete({ operator, values }: Condition): boolean {
  const count = valueCount(operator)
  const filled = values.filter((value) => value !== '')
  return count === null ? filled.length > 0 : filled.length >= count
}
