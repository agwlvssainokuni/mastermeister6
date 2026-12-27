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
import type { ColumnDefinition, ValueType } from '../api/types'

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

/** 比べ方が要る値の数。いくつでもよければ null */
export function valueCount(operator: Operator): number | null {
  if (NULLS.includes(operator)) return 0
  if (operator === 'IN') return null
  return operator === 'BETWEEN' ? 2 : 1
}

/** 比べ方の名前の一覧 */
export const OPERATORS = new Set<string>([...ORDERED, 'CONTAINS', 'NOT_CONTAINS', 'STARTS_WITH', 'ENDS_WITH'])
