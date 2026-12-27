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
import type { PermissionSchema, PermissionTable, PrimaryLevel, ScopeLevel, Effective } from '../../api/types'

export interface Scope {
  schema: string
  table: string | null
  column: string | null
}

/** 権限の木の1行 */
export interface PermissionRow {
  /** 行を見分ける値。名前に点が入っていても混ざらない */
  id: string
  scope: Scope
  level: ScopeLevel
  name: string
  remarks: string | null
  view: boolean
  marks: ('primaryKey' | 'foreignKey' | 'notNull')[]
  primary: PrimaryLevel | null
  /** 列では undefined（付けられない） */
  create: boolean | null | undefined
  delete: boolean | null | undefined
  effective: Effective
  /** 作成と削除の実効の値。列には無い */
  effectiveCreate?: Effective<'ALLOW' | 'DENY'>
  effectiveDelete?: Effective<'ALLOW' | 'DENY'>
  expandable: boolean
}

export function rowId(scope: Scope): string {
  return JSON.stringify([scope.schema, scope.table, scope.column])
}

export function scopeName({ schema, table, column }: Scope): string {
  return [schema, table, column].filter((part) => part !== null).join('.')
}

/** 絞り込みと開閉を当てて、見える行だけを上から並べる。 */
export function visibleRows(tree: PermissionSchema[], keyword: string, closed: Set<string>, opened: Set<string>) {
  const word = keyword.trim().toLowerCase()
  const matches = (table: PermissionTable) => `${table.name} ${table.remarks ?? ''}`.toLowerCase().includes(word)
  const rows: PermissionRow[] = []
  for (const schema of tree) {
    const tables = schema.tables.filter(matches)
    if (tables.length === 0) continue
    const schemaScope: Scope = { schema: schema.name, table: null, column: null }
    rows.push({
      id: rowId(schemaScope),
      scope: schemaScope,
      level: 'SCHEMA',
      name: schema.name,
      remarks: null,
      view: false,
      marks: [],
      primary: schema.primary,
      create: schema.create,
      delete: schema.delete,
      effective: schema.effective,
      effectiveCreate: schema.effectiveCreate,
      effectiveDelete: schema.effectiveDelete,
      expandable: true,
    })
    // スキーマは初めから開き、テーブルは初めは閉じておく
    if (closed.has(rowId(schemaScope))) continue
    for (const table of tables) {
      const tableScope: Scope = { schema: schema.name, table: table.name, column: null }
      rows.push({
        id: rowId(tableScope),
        scope: tableScope,
        level: 'TABLE',
        name: table.name,
        remarks: table.remarks,
        view: table.view,
        marks: [],
        primary: table.primary,
        create: table.create,
        delete: table.delete,
        effective: table.effective,
        effectiveCreate: table.effectiveCreate,
        effectiveDelete: table.effectiveDelete,
        expandable: true,
      })
      if (!opened.has(rowId(tableScope))) continue
      for (const column of table.columns) {
        const scope: Scope = { schema: schema.name, table: table.name, column: column.name }
        rows.push({
          id: rowId(scope),
          scope,
          level: 'COLUMN',
          name: column.name,
          remarks: column.remarks,
          view: false,
          marks: [
            ...(column.primaryKey ? (['primaryKey'] as const) : []),
            ...(column.foreignKey ? (['foreignKey'] as const) : []),
            ...(!column.nullable && !column.primaryKey ? (['notNull'] as const) : []),
          ],
          primary: column.primary,
          create: undefined,
          delete: undefined,
          effective: column.effective,
          expandable: false,
        })
      }
    }
  }
  return rows
}
