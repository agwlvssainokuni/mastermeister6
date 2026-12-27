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
import type { DataGridSort } from '../../../components/DataGrid'
import { OPERATORS, valueCount, type Operator } from '../../../components/operators'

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
