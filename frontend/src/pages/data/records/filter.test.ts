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
import { expect, it } from 'vitest'
import { operatorsOf } from '../../../components/operators'
import { isComplete, readFilter, writeFilter, type Filter } from './filter'

const FILTER: Filter = {
  conditions: [
    { column: 'status', operator: 'EQ', values: ['NEW'] },
    { column: 'a,b "c"', operator: 'BETWEEN', values: ['1', '&x=2'] },
    { column: 'note', operator: 'IS_NULL', values: [] },
  ],
  where: "amount > 1000 AND note LIKE '%前%'",
  sort: { key: 'amount', direction: 'desc' },
  orderBy: '',
}

it('URL に書いて読むと、元に戻る（UI-003）', () => {
  const url = writeFilter(new URLSearchParams('schema=sales&table=orders&page=3'), FILTER).toString()
  const params = new URLSearchParams(url)
  expect(readFilter(params)).toEqual(FILTER)
  expect(params.get('table')).toBe('orders')
  // 条件が変わったら、最初のページに戻す
  expect(params.get('page')).toBeNull()
})

it('壊れた条件は、無いものとする', () => {
  const params = new URLSearchParams([
    ['f', 'x'],
    ['f', '["a"]'],
    ['f', '["a","DROP"]'],
    ['f', '["a","EQ",1]'],
    ['f', '["a","EQ","1"]'],
  ])
  expect(readFilter(params).conditions).toEqual([{ column: 'a', operator: 'EQ', values: ['1'] }])
})

it('値を入れていない条件は使わない', () => {
  expect(isComplete({ column: 'a', operator: 'EQ', values: [''] })).toBe(false)
  expect(isComplete({ column: 'a', operator: 'BETWEEN', values: ['1', ''] })).toBe(false)
  expect(isComplete({ column: 'a', operator: 'IS_NULL', values: [] })).toBe(true)
  expect(isComplete({ column: 'a', operator: 'IN', values: ['1'] })).toBe(true)
})

it('選択肢のある列は、「等しい」から始める', () => {
  expect(operatorsOf({ valueType: 'STRING', options: [] })[0]).toBe('CONTAINS')
  expect(operatorsOf({ valueType: 'STRING', options: [{ value: 'a', label: null }] })[0]).toBe('EQ')
})
