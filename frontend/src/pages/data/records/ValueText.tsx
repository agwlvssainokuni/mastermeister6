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
import { useTranslation } from 'react-i18next'
import type { ColumnDefinition } from '../../../api/types'
import { labelText } from '../../../components/labels'
import { optionOf } from '../../../components/options'
import { formatValue } from '../../../components/value'

export interface ValueTextProps {
  column: ColumnDefinition
  /** 追加する行で、まだ入れていなければ undefined */
  value: string | null | undefined
  timeZone: string
  truncated?: boolean
}

const note = (text: string) => <span className="data-grid-null">{text}</span>

/** 1つの値。NULL・空の文字・まだ入れていないことを、値と見分けられるように出す。 */
export function ValueText({ column, value, timeZone, truncated }: ValueTextProps) {
  const { t, i18n } = useTranslation()
  if (value === undefined) {
    if (column.autoNumber) return note(t('records.autoNumber'))
    if (column.hasDefault) return note(t('records.default'))
    return note(column.required ? t('records.notEntered') : 'NULL')
  }
  if (value === null) return note('NULL')
  if (column.valueType === 'BINARY') return note(t('records.binary'))
  if (value === '') return note(t('records.emptyString'))
  const option = optionOf(column, value)
  return (
    <>
      {labelText(option?.label, i18n.language) ?? formatValue(value, column.valueType, timeZone)}
      {truncated && <span title={t('records.truncated')}>…</span>}
    </>
  )
}
