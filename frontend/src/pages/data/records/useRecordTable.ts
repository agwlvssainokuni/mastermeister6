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
import type { ColumnDefinition, TableDefinition } from '../../../api/types'
import { useUser } from '../../../app/session'
import { labelText } from '../../../components/labels'
import { reasonText } from '../../../components/problemText'
import { browserTimeZone } from '../../../components/value'
import type { CellProblem, Edits } from './edits'

/** 行の画面の部品が共通で使う、名前・理由・タイムゾーン */
export interface RecordTexts {
  timeZone: string
  nameOf: (column: ColumnDefinition) => string
  /** 誤りの文言。カスタマイズ定義の文言があれば、それを使う */
  problemOf: (problem: CellProblem) => string
  /** 行を見分けるための、主キーの表示 */
  keyText: (id: string) => string
}

export function useRecordTexts(definition: TableDefinition): RecordTexts {
  const { t, i18n } = useTranslation()
  const timeZone = useUser().timeZone ?? browserTimeZone()
  const nameOf = (column: ColumnDefinition) => labelText(column.label, i18n.language) ?? column.name
  return {
    timeZone,
    nameOf,
    problemOf: ({ column, reason }) => {
      const type = { PATTERN_MISMATCH: 'PATTERN', OUT_OF_RANGE: 'RANGE' }[reason]
      const message = definition.columns
        .find((entry) => entry.name === column)
        ?.validations.find((validation) => validation.type === type)?.message
      return labelText(message, i18n.language) ?? reasonText(reason, t)
    },
    keyText: (id) => {
      if (id.startsWith('new-')) return t('records.newRow')
      const key = JSON.parse(id) as [string, string][]
      return key.map(([name, value]) => (key.length === 1 ? value : `${name}=${value}`)).join(', ')
    },
  }
}

/** その行の、今の値（元の値に、変えた分を重ねたもの） */
export function currentValues(edits: Edits, id: string) {
  const updated = edits.updated.get(id)
  if (updated) return { ...updated.base.values, ...updated.values }
  return edits.deleted.get(id)?.values ?? edits.added.find((row) => row.id === id)?.values
}
