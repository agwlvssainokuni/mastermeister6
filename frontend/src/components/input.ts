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
import type { ColumnDefinition, ValueType, Widget } from '../api/types'
import { formatInstant, toInstant } from './value'

/** 入力欄を決めるのに要る、列の性質 */
export type InputColumn = Pick<ColumnDefinition, 'valueType' | 'widget'>

/** カスタマイズの無い値（クエリの条件など）の、型だけで決まる入力部品 */
export function inputColumn(valueType: ValueType): InputColumn {
  const widgets: Partial<Record<ValueType, Widget>> = {
    INTEGER: 'NUMBER',
    DECIMAL: 'NUMBER',
    BOOLEAN: 'CHECKBOX',
    DATE: 'DATE',
    TIME: 'TIME',
    DATETIME: 'DATETIME',
    DATETIME_TZ: 'DATETIME',
  }
  return { valueType, widget: widgets[valueType] ?? 'TEXT' }
}

/** 入力欄の種類。小数のある秒は、ブラウザの日時の欄では落ちるため、文字で入れてもらう */
export function inputTypeOf(column: InputColumn, value: string | null | undefined): string {
  if (value !== null && value !== undefined && /\.\d*[1-9]/.test(value) && column.valueType !== 'DECIMAL') return 'text'
  switch (column.widget) {
    case 'DATE':
      return 'date'
    case 'TIME':
      return 'time'
    case 'DATETIME':
      return 'datetime-local'
    default:
      return 'text'
  }
}

/** API の形の値を、入力欄に入れる形にする。 */
export function toInput(column: InputColumn, value: string | null | undefined, timeZone: string): string {
  if (value === null || value === undefined) return ''
  const text = column.valueType === 'DATETIME_TZ' ? formatInstant(value, timeZone) : value
  if (column.valueType !== 'DATETIME' && column.valueType !== 'DATETIME_TZ') return text
  return inputTypeOf(column, value) === 'text' ? text.replace('T', ' ') : text.replace(' ', 'T').replace(/\.0*$/, '')
}

/** 入力欄の文字を、API の形の値にする。形の誤りはサーバーが返すので、読めないものはそのまま渡す。 */
export function fromInput(column: InputColumn, text: string, timeZone: string): string | null {
  switch (column.valueType) {
    case 'STRING':
      return text
    case 'DATETIME':
      return text === '' ? null : text.trim().replace(' ', 'T')
    case 'DATETIME_TZ':
      return text === '' ? null : toInstant(text.trim(), timeZone)
    default:
      return text.trim() === '' ? null : text.trim()
  }
}
