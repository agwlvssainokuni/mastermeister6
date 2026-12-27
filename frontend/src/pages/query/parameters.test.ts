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
import { describe, expect, it } from 'vitest'
import type { QueryParameter } from '../../api/types'
import { draftOf, NEW_DRAFT, toDrafts, toParameter } from './parameters'

const ZONE = 'Asia/Tokyo'

describe('パラメータの値（QRY-006）', () => {
  it('履歴の値を入力欄に戻し、もう一度送ると同じになる（QRY-042）', () => {
    const parameters: QueryParameter[] = [
      { name: 'a', type: 'STRING', multiple: false, value: '', values: null },
      { name: 'b', type: 'STRING', multiple: false, value: null, values: null },
      { name: 'c', type: 'INTEGER', multiple: true, value: null, values: ['1', '2'] },
      { name: 'd', type: 'DATETIME_TZ', multiple: false, value: '2026-12-27T00:30:00Z', values: null },
      { name: 'e', type: 'DATETIME', multiple: true, value: null, values: ['2026-12-27T09:30:00'] },
    ]
    const drafts = toDrafts(parameters, ZONE, true)
    expect(drafts['d']!.text).toBe('2026-12-27T09:30:00')
    expect(parameters.map(({ name }) => toParameter(name, drafts[name]!, ZONE))).toEqual(parameters)
  })

  it('保存クエリからは型だけを引き継ぎ、NULL とはみなさない', () => {
    const drafts = toDrafts([{ name: 'a', type: 'DATE', multiple: false, value: null, values: null }], ZONE, false)
    expect(drafts['a']).toEqual({ type: 'DATE', multiple: false, isNull: false, text: '', chosen: true })
  })

  it('SQL から分かった型は、自分で選んでいないものにだけ当てはめる', () => {
    const found = { name: 'a', type: 'INTEGER', multiple: true } as const
    expect(draftOf({}, found)).toMatchObject({ type: 'INTEGER', multiple: true })
    expect(draftOf({ a: { ...NEW_DRAFT, type: 'DATE', chosen: true } }, found)).toMatchObject({
      type: 'DATE',
      multiple: false,
    })
  })

  it('空の行は、並びの値に数えない', () => {
    const draft = { ...NEW_DRAFT, multiple: true, text: 'x\n\n y \n' }
    expect(toParameter('a', draft, ZONE).values).toEqual(['x', ' y '])
  })
})
