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
import { formatInstant, formatValue } from './value'

it.each([
  ['2026-12-27T00:30:00Z', 'Asia/Tokyo', '2026-12-27 09:30:00'],
  ['2026-12-27T00:30:00.123456Z', 'Asia/Tokyo', '2026-12-27 09:30:00.123456'],
  ['2026-12-27T00:30:00Z', 'America/New_York', '2026-12-26 19:30:00'],
  ['2026-12-26T15:00:00Z', 'Asia/Tokyo', '2026-12-27 00:00:00'],
  ['0000-00-00 00:00:00', 'Asia/Tokyo', '0000-00-00 00:00:00'],
])('時点を、利用者のタイムゾーンで出す: %s（%s）', (value, zone, expected) => {
  expect(formatInstant(value, zone)).toBe(expected)
})

it('時差の無い日時は、DB の値のまま出す', () => {
  expect(formatValue('2026-12-27T09:30:00.5', 'DATETIME', 'America/New_York')).toBe('2026-12-27 09:30:00.5')
  expect(formatValue('9223372036854775807', 'INTEGER', 'UTC')).toBe('9223372036854775807')
})
