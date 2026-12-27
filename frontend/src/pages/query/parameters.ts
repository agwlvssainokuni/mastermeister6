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
import type { QueryParameter, ValueType } from '../../api/types'
import { fromInput, inputColumn, toInput } from '../../components/input'

/** 画面で入れているパラメータ1つ。text は入力欄の文字で、複数なら1行に1つ */
export interface ParameterDraft {
  type: ValueType
  multiple: boolean
  isNull: boolean
  text: string
  /** 型を自分で選んだか。選んでいなければ、SQL から分かった型に合わせる */
  chosen: boolean
}

export const PARAMETER_TYPES = [
  'STRING',
  'INTEGER',
  'DECIMAL',
  'BOOLEAN',
  'DATE',
  'TIME',
  'DATETIME',
  'DATETIME_TZ',
] as const satisfies readonly ValueType[]
export type ParameterType = (typeof PARAMETER_TYPES)[number]

export type Drafts = Record<string, ParameterDraft>

export const NEW_DRAFT: ParameterDraft = { type: 'STRING', multiple: false, isNull: false, text: '', chosen: false }

/** 入力欄に出す内容。SQL から分かった型を、自分で選んでいないものに当てはめる。 */
export function draftOf(drafts: Drafts, found: { name: string; type: ValueType; multiple: boolean }): ParameterDraft {
  const draft = drafts[found.name] ?? NEW_DRAFT
  return draft.chosen ? draft : { ...draft, type: found.type, multiple: found.multiple }
}

/** 実行の要求にする。形の誤りはサーバーが返す。 */
export function toParameter(name: string, draft: ParameterDraft, timeZone: string): QueryParameter {
  const convert = (text: string) => fromInput(inputColumn(draft.type), text, timeZone) ?? ''
  const { type, multiple } = draft
  if (multiple) {
    const lines = draft.text.split('\n').filter((line) => line.trim() !== '')
    return { name, type, multiple, value: null, values: lines.map(convert) }
  }
  return { name, type, multiple, value: draft.isNull ? null : convert(draft.text), values: null }
}

/** 保存クエリと履歴のパラメータを、入力欄の内容にする。保存クエリは値を持たないので、空になる。 */
export function toDrafts(parameters: QueryParameter[], timeZone: string, withValues: boolean): Drafts {
  return Object.fromEntries(
    parameters.map(({ name, type, multiple, value, values }): [string, ParameterDraft] => {
      const show = (text: string | null) => toInput(inputColumn(type), text, timeZone)
      return [
        name,
        {
          type,
          multiple,
          isNull: withValues && !multiple && value === null,
          text: multiple ? (values ?? []).map(show).join('\n') : show(value),
          chosen: true,
        },
      ]
    }),
  )
}
