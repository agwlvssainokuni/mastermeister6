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
import type { PermissionSchema } from '../../api/types'
import { rowId, visibleRows } from './permissionRows'

const none = { value: 'NONE', scope: null, level: null, group: null } as const
const column = {
  name: 'id',
  typeName: 'bigint',
  primaryKey: true,
  foreignKey: false,
  nullable: false,
  remarks: null,
  primary: null,
  effective: none,
}
const table = (name: string, remarks: string | null = null) => ({
  name,
  view: false,
  remarks,
  primary: null,
  create: null,
  delete: null,
  effective: none,
  effectiveCreate: { ...none, value: 'DENY' as const },
  effectiveDelete: { ...none, value: 'DENY' as const },
  columns: [column],
})
const TREE: PermissionSchema[] = [
  { ...table('sales'), tables: [table('customers', '顧客'), table('orders')] },
  { ...table('hr'), tables: [table('customers')] },
]
const names = (keyword: string, closed: string[] = [], opened: string[] = []) =>
  visibleRows(TREE, keyword, new Set(closed), new Set(opened)).map((row) => row.name)

describe('権限の木で見える行', () => {
  it('スキーマは開き、テーブルは閉じて始まる', () => {
    expect(names('')).toEqual(['sales', 'customers', 'orders', 'hr', 'customers'])
  })

  it('コメントでも絞り込め、当たるものの無いスキーマは出さない', () => {
    expect(names('顧客')).toEqual(['sales', 'customers'])
  })

  it('同じ名前のテーブルがあっても、開くのは片方だけ', () => {
    const id = rowId({ schema: 'hr', table: 'customers', column: null })
    expect(names('customers', [], [id])).toEqual(['sales', 'customers', 'hr', 'customers', 'id'])
  })

  it('名前に点が入っていても、別の行として見分ける', () => {
    expect(rowId({ schema: 'a.b', table: 'c', column: null })).not.toBe(
      rowId({ schema: 'a', table: 'b.c', column: null }),
    )
  })
})
