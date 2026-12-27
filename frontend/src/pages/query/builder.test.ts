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
import type { BuilderTable, QueryModel, Term } from '../../api/types'
import {
  addTable,
  aliasProblem,
  aliasFor,
  changeTable,
  EMPTY,
  fromModel,
  missingGroups,
  operatorsFor,
  removeTable,
  renameAlias,
  toModel,
  typeOf,
  withOperator,
} from './builder'

const table = (name: string, foreignKeys: BuilderTable['foreignKeys'] = [], available = true): BuilderTable => ({
  name,
  label: null,
  remarks: null,
  available,
  columns: [
    { name: 'id', label: null, remarks: null, valueType: 'INTEGER' },
    { name: 'name', label: null, remarks: null, valueType: 'STRING' },
  ],
  foreignKeys,
})
const CATALOG = [
  table('customers'),
  table('employees', [], false),
  table('order_items', [{ columns: ['order_id'], refTable: 'orders', refColumns: ['id'] }]),
  table('orders', [{ columns: ['customer_code'], refTable: 'customers', refColumns: ['code'] }]),
]
const col = (alias: string, column: string, fn: Term['function'] = null): Term => ({
  function: fn,
  distinct: false,
  column: { alias, column },
})
const MODEL: QueryModel = {
  tables: [
    { table: 'orders', alias: 'o', join: null, on: [] },
    {
      table: 'customers',
      alias: 'c',
      join: 'LEFT',
      on: [{ left: { alias: 'o', column: 'customer_code' }, right: { alias: 'c', column: 'code' } }],
    },
  ],
  distinct: false,
  columns: [
    { term: col('c', 'name'), label: null },
    { term: { function: 'COUNT', distinct: false, column: null }, label: '件数' },
  ],
  where: [{ term: col('o', 'id'), operator: 'GT', values: [{ parameter: true, text: 'min' }] }],
  groupBy: [{ alias: 'c', column: 'name' }],
  having: [],
  orderBy: [{ term: col('c', 'name'), descending: true }],
  limit: 10,
  offset: null,
}

describe('ビルダーの内容（QRY-020）', () => {
  it('API の形にして戻すと同じになる', () => {
    expect(toModel(fromModel(MODEL))).toEqual(MODEL)
  })

  it('別名は頭文字から作り、重なりと SQL の語を避ける', () => {
    expect(aliasFor('order_items', [])).toBe('oi')
    expect(aliasFor('orders', ['O'])).toBe('o1')
    expect(aliasFor('order_records', [])).toBe('or1')
    expect(aliasFor('商品マスタ', [])).toBe('t1')
    expect(aliasFor('商品マスタ', ['t1'])).toBe('t2')
  })

  it('テーブルを足すと、外部キーでつなげるものを選び、条件を入れる', () => {
    const one = addTable({ ...EMPTY, tables: [] }, CATALOG)
    expect(one.tables[0]).toMatchObject({ table: 'customers', alias: 'c', join: null, on: [] })

    const two = addTable(one, CATALOG)
    expect(two.tables[1]).toMatchObject({
      table: 'orders',
      join: 'INNER',
      on: [{ left: { alias: 'c', column: 'code' }, right: { alias: 'o', column: 'customer_code' } }],
    })
    const three = addTable(two, CATALOG)
    expect(three.tables[2]).toMatchObject({
      table: 'order_items',
      on: [{ left: { alias: 'o', column: 'id' }, right: { alias: 'oi', column: 'order_id' } }],
    })
    // 全部使ったら、同じテーブルをもう一度。読めない列のあるテーブルは選ばない
    expect(addTable(three, CATALOG).tables[3]).toMatchObject({ table: 'customers', alias: 'c1' })
  })

  it('別名を変えると、使っているところもすべて変わる', () => {
    const builder = fromModel(MODEL)
    const model = toModel(renameAlias(builder, builder.tables[1]!.id, 'x'))
    expect(JSON.stringify(model)).not.toContain('"alias":"c"')
    expect(model.tables[1]!.on[0]!.right).toEqual({ alias: 'x', column: 'code' })
    expect(model.groupBy).toEqual([{ alias: 'x', column: 'name' }])
  })

  it('空の別名と、大文字と小文字だけが違う別名は断る', () => {
    const [first, second] = [
      { id: 1, table: 'orders', alias: 'o', join: null, on: [] },
      { id: 2, table: 'order_items', alias: 'oi', join: 'INNER' as const, on: [] },
    ]
    const both = { ...EMPTY, tables: [first, second] }
    expect(aliasProblem(both, 2, 'O')).toBe('DUPLICATE')
    expect(aliasProblem(both, 2, ' ')).toBe('REQUIRED')
    expect(aliasProblem(both, 2, 'ord')).toBeUndefined()
    expect(aliasProblem(both, 1, 'o')).toBeUndefined()
  })

  it('テーブルを外すか選び直すと、その列を使っていた行も外れる', () => {
    const builder = fromModel(MODEL)
    const removed = toModel(removeTable(builder, builder.tables[0]!.id))
    expect(removed.tables).toEqual([{ table: 'customers', alias: 'c', join: null, on: [] }])
    expect(removed.where).toEqual([])
    expect(removed.columns).toHaveLength(2)

    const changed = toModel(changeTable(builder, CATALOG, builder.tables[1]!.id, 'order_items'))
    expect(changed.tables[1]).toMatchObject({ alias: 'oi', on: [{ left: { alias: 'o', column: 'id' } }] })
    expect(changed.groupBy).toEqual([])
    expect(changed.columns.map((item) => item.label)).toEqual(['件数'])
  })

  it('集計していない列が、まとめる列に無ければ知らせる', () => {
    const builder = fromModel(MODEL)
    expect(missingGroups(builder)).toEqual([])
    expect(missingGroups({ ...builder, groupBy: [] })).toEqual([{ alias: 'c', column: 'name' }])
    expect(missingGroups({ ...builder, groupBy: [], columns: [], orderBy: [] })).toEqual([])
  })

  it('比べ方は型で決まり、値の数がそろう', () => {
    const builder = fromModel(MODEL)
    expect(typeOf(col('c', 'name'), builder, CATALOG)).toBe('STRING')
    expect(typeOf(col('c', 'name', 'COUNT'), builder, CATALOG)).toBe('INTEGER')
    expect(typeOf(col('o', 'id', 'SUM'), builder, CATALOG)).toBe('DECIMAL')
    expect(typeOf(col('o', 'id', 'MAX'), builder, CATALOG)).toBe('INTEGER')
    expect(operatorsFor('DATETIME')).toContain('IN')
    const [condition] = MODEL.where
    expect(withOperator(condition!, 'BETWEEN', true).values).toEqual([
      { parameter: true, text: 'min' },
      { parameter: false, text: '' },
    ])
    expect(withOperator(condition!, 'IS_NULL', true).values).toEqual([])
    expect(withOperator(condition!, 'IN', false).values).toEqual([{ parameter: false, text: '' }])
  })
})
