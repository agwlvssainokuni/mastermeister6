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
import type { ValueType } from '../api/types'

const INSTANT = /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(\.\d+)?Z$/
const LOCAL = /^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2}:\d{2}(?:\.\d+)?)$/

const formatters = new Map<string, Intl.DateTimeFormat>()

function formatterOf(timeZone: string): Intl.DateTimeFormat {
  let formatter = formatters.get(timeZone)
  if (formatter === undefined) {
    formatter = new Intl.DateTimeFormat('en-US', {
      timeZone,
      calendar: 'gregory',
      numberingSystem: 'latn',
      hourCycle: 'h23',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    })
    formatters.set(timeZone, formatter)
  }
  return formatter
}

export function browserTimeZone(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone
}

/** UTC の時点を、利用者のタイムゾーンの 2026-12-27 09:30:00 の形にする。秒より下は桁を落とさない。 */
export function formatInstant(value: string, timeZone: string): string {
  const match = INSTANT.exec(value)
  if (!match) return value
  const parts = new Map(
    formatterOf(timeZone)
      .formatToParts(new Date(`${match[1]}Z`))
      .map((part) => [part.type, part.value]),
  )
  const get = (type: Intl.DateTimeFormatPartTypes) => parts.get(type) ?? ''
  const year = get('year').padStart(4, '0')
  return `${year}-${get('month')}-${get('day')} ${get('hour')}:${get('minute')}:${get('second')}${match[2] ?? ''}`
}

/** API の形（REC-004）の値を、画面で見せる形にする。知らない形の値は、そのまま出す。 */
export function formatValue(value: string, type: ValueType, timeZone: string): string {
  switch (type) {
    case 'DATETIME':
      return value.replace(LOCAL, '$1 $2')
    case 'DATETIME_TZ':
      return formatInstant(value, timeZone)
    default:
      return value
  }
}

export function isNumeric(type: ValueType): boolean {
  return type === 'INTEGER' || type === 'DECIMAL'
}
