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
import type { BuilderTable, ColumnRef } from '../../api/types'
import { labelText } from '../../components/labels'
import type { Builder } from './builder'

/** 選択の欄の値にする形。列の名前には、どんな文字も入りうる */
export const refKey = (ref: ColumnRef | null) => (ref === null ? '' : JSON.stringify([ref.alias, ref.column]))

export function parseRef(key: string): ColumnRef | null {
  if (key === '') return null
  const [alias, column] = JSON.parse(key) as [string, string]
  return { alias, column }
}

export function tableText(table: BuilderTable, language: string): string {
  const label = labelText(table.label, language) ?? table.remarks
  return label ? `${table.name}（${label}）` : table.name
}

/** 使っているテーブルのすべての列。表示は「別名.列」 */
export function columnOptions(builder: Builder, catalog: BuilderTable[], language: string) {
  return builder.tables.flatMap((source) =>
    (catalog.find((table) => table.name === source.table)?.columns ?? []).map((column) => {
      const label = labelText(column.label, language) ?? column.remarks
      return {
        value: refKey({ alias: source.alias, column: column.name }),
        label: `${source.alias}.${column.name}${label ? `（${label}）` : ''}`,
      }
    }),
  )
}
