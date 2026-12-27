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
import type { ColumnDefinition, ValueType, Widget } from '../../../api/types'
import { fromInput, inputTypeOf, toInput } from './input'

const column = (valueType: ValueType, widget: Widget) => ({ valueType, widget }) as ColumnDefinition

it.each([
  ['DATETIME_TZ', 'DATETIME', '2026-12-27T00:30:00Z', 'datetime-local', '2026-12-27T09:30:00'],
  ['DATETIME_TZ', 'DATETIME', '2026-12-27T00:30:00.123456Z', 'text', '2026-12-27 09:30:00.123456'],
  ['DATETIME', 'DATETIME', '2026-12-27T09:30:00', 'datetime-local', '2026-12-27T09:30:00'],
  ['DATETIME', 'DATETIME', '2026-12-27T09:30:00.5', 'text', '2026-12-27 09:30:00.5'],
  ['DATE', 'DATE', '2026-12-27', 'date', '2026-12-27'],
  ['DECIMAL', 'NUMBER', '1.50', 'text', '1.50'],
  ['STRING', 'TEXT', 'v1.5', 'text', 'v1.5'],
] as const)('入力欄に入れて戻すと、同じ値になる: %s %s %s', (valueType, widget, value, type, text) => {
  const target = column(valueType, widget)
  expect(inputTypeOf(target, value)).toBe(type)
  expect(toInput(target, value, 'Asia/Tokyo')).toBe(text)
  expect(fromInput(target, text, 'Asia/Tokyo')).toBe(value)
})

it('空にした欄は、文字の列だけ空の文字になる', () => {
  expect(fromInput(column('STRING', 'TEXT'), '', 'UTC')).toBe('')
  expect(fromInput(column('STRING', 'TEXT'), ' a ', 'UTC')).toBe(' a ')
  expect(fromInput(column('INTEGER', 'NUMBER'), ' ', 'UTC')).toBeNull()
  expect(fromInput(column('DATE', 'DATE'), '', 'UTC')).toBeNull()
})
