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
import type {
  BuilderTable,
  ColumnRef,
  Operand,
  QueryCondition,
  QueryItem,
  QueryModel,
  QueryOrder,
  QuerySource,
  Term,
  ValueType,
} from '../../api/types'
import { operatorsOf, valueCount, type Operator } from '../../components/operators'

/** 並べ替えても見失わないように、1行ごとに番号を付ける */
export type Keyed<T> = T & { id: number }

/** 画面で組み立てている途中の内容。件数は、書きかけの文字のまま持つ */
export interface Builder {
  tables: Keyed<QuerySource>[]
  distinct: boolean
  columns: Keyed<QueryItem>[]
  where: Keyed<QueryCondition>[]
  groupBy: Keyed<ColumnRef>[]
  having: Keyed<QueryCondition>[]
  orderBy: Keyed<QueryOrder>[]
  limit: string
  offset: string
}

let lastId = 0
export function keyed<T>(value: T): Keyed<T> {
  return { ...value, id: ++lastId }
}

export const EMPTY: Builder = {
  tables: [],
  distinct: false,
  columns: [],
  where: [],
  groupBy: [],
  having: [],
  orderBy: [],
  limit: '',
  offset: '',
}

function withoutId<T>(row: Keyed<T>): T {
  const copy: Partial<Keyed<T>> = { ...row }
  delete copy.id
  return copy as T
}

const count = (text: string) => (text.trim() === '' ? null : Number(text))

export function toModel(builder: Builder): QueryModel {
  return {
    tables: builder.tables.map(withoutId<QuerySource>),
    distinct: builder.distinct,
    columns: builder.columns.map(withoutId<QueryItem>),
    where: builder.where.map(withoutId<QueryCondition>),
    groupBy: builder.groupBy.map(withoutId<ColumnRef>),
    having: builder.having.map(withoutId<QueryCondition>),
    orderBy: builder.orderBy.map(withoutId<QueryOrder>),
    limit: count(builder.limit),
    offset: count(builder.offset),
  }
}

export function fromModel(model: QueryModel): Builder {
  return {
    tables: model.tables.map(keyed),
    distinct: model.distinct,
    columns: model.columns.map(keyed),
    where: model.where.map(keyed),
    groupBy: model.groupBy.map(keyed),
    having: model.having.map(keyed),
    orderBy: model.orderBy.map(keyed),
    limit: model.limit === null ? '' : String(model.limit),
    offset: model.offset === null ? '' : String(model.offset),
  }
}

/** 件数の欄が、書きかけでなく読めるか */
export function isCount(text: string): boolean {
  return text.trim() === '' || /^\d{1,9}$/.test(text.trim())
}

/** ほかと重ならない別名。英字の名前なら頭文字、そうでなければ t1 から順に */
export function aliasFor(table: string, used: string[]): string {
  const taken = new Set(used.map((alias) => alias.toLowerCase()))
  const words = table.split(/[_\s]+/).filter(Boolean)
  const initials = words.every((word) => /^[A-Za-z]/.test(word))
    ? words
        .map((word) => word[0])
        .join('')
        .toLowerCase()
    : 't'
  if (initials !== 't' && !taken.has(initials) && !RESERVED.has(initials)) return initials
  for (let number = 1; ; number++) {
    const alias = `${initials}${number}`
    if (!taken.has(alias)) return alias
  }
}

/** 頭文字を並べたときにできやすい、SQL の語 */
const RESERVED = new Set(['as', 'by', 'do', 'if', 'in', 'is', 'of', 'on', 'or', 'to'])

const find = (catalog: BuilderTable[], name: string) => catalog.find((table) => table.name === name)

/** 外部キーから、つなぐ条件の候補を作る。先に並んでいるテーブルとの間だけを見る。 */
export function linkOf(
  catalog: BuilderTable[],
  before: QuerySource[],
  table: string,
  alias: string,
): QuerySource['on'] {
  for (const other of before.toReversed()) {
    const forward = find(catalog, table)?.foreignKeys.find((key) => key.refTable === other.table)
    if (forward) {
      return forward.columns.map((column, index) => ({
        left: { alias: other.alias, column: forward.refColumns[index]! },
        right: { alias, column },
      }))
    }
    const backward = find(catalog, other.table)?.foreignKeys.find((key) => key.refTable === table)
    if (backward) {
      return backward.columns.map((column, index) => ({
        left: { alias: other.alias, column },
        right: { alias, column: backward.refColumns[index]! },
      }))
    }
  }
  return [{ left: null, right: null }]
}

/** テーブルを足す。外部キーでつなげるものがあれば、それを初めの候補にする。 */
export function addTable(builder: Builder, catalog: BuilderTable[]): Builder {
  const used = new Set(builder.tables.map((source) => source.table))
  const available = catalog.filter((table) => table.available)
  const linked = available.find(
    (table) => !used.has(table.name) && linkOf(catalog, builder.tables, table.name, '')[0]?.left !== null,
  )
  const table = (linked ?? available.find((entry) => !used.has(entry.name)) ?? available[0])?.name
  if (table === undefined) return builder
  const alias = aliasFor(
    table,
    builder.tables.map((source) => source.alias),
  )
  const first = builder.tables.length === 0
  return {
    ...builder,
    tables: [
      ...builder.tables,
      keyed({
        table,
        alias,
        join: first ? null : ('INNER' as const),
        on: first ? [] : linkOf(catalog, builder.tables, table, alias),
      }),
    ],
  }
}

type MapRef = (ref: ColumnRef) => ColumnRef | null

/** すべての列の指し先を直す。null を返したら、その行を外す。 */
function mapRefs(builder: Builder, map: MapRef): Builder {
  const term = <T extends { term: Term }>(row: T): T[] => {
    if (row.term.column === null) return [row]
    const column = map(row.term.column)
    return column === null ? [] : [{ ...row, term: { ...row.term, column } }]
  }
  const side = (ref: ColumnRef | null) => (ref === null ? null : map(ref))
  return {
    ...builder,
    tables: builder.tables.map((source) => ({
      ...source,
      on: source.on.map(({ left, right }) => ({ left: side(left), right: side(right) })),
    })),
    columns: builder.columns.flatMap(term),
    where: builder.where.flatMap(term),
    having: builder.having.flatMap(term),
    orderBy: builder.orderBy.flatMap(term),
    groupBy: builder.groupBy.flatMap((row) => {
      const ref = map(row)
      return ref === null ? [] : [{ ...row, ...ref }]
    }),
  }
}

/** その別名にできない理由。別名は列の指し先に使うため、空や重なりのまま組み立てには入れない */
export function aliasProblem(builder: Builder, id: number, alias: string): 'REQUIRED' | 'DUPLICATE' | undefined {
  if (alias.trim() === '') return 'REQUIRED'
  const taken = builder.tables.some((source) => source.id !== id && source.alias.toLowerCase() === alias.toLowerCase())
  return taken ? 'DUPLICATE' : undefined
}

/** 別名を変え、その別名を使っているところもすべて直す。 */
export function renameAlias(builder: Builder, id: number, alias: string): Builder {
  const before = builder.tables.find((source) => source.id === id)?.alias
  const renamed = mapRefs(builder, (ref) => (ref.alias === before ? { ...ref, alias } : ref))
  return {
    ...renamed,
    tables: renamed.tables.map((source) => (source.id === id ? { ...source, alias } : source)),
  }
}

/** テーブルを選び直す。前のテーブルの列を使っていた行は外す。 */
export function changeTable(builder: Builder, catalog: BuilderTable[], id: number, table: string): Builder {
  const index = builder.tables.findIndex((source) => source.id === id)
  const before = builder.tables[index]
  if (!before) return builder
  const others = builder.tables.filter((source) => source.id !== id)
  const alias = aliasFor(
    table,
    others.map((source) => source.alias),
  )
  const cleared = mapRefs(builder, (ref) => (ref.alias === before.alias ? null : ref))
  return {
    ...cleared,
    tables: cleared.tables.map((source, position) =>
      position === index
        ? {
            ...source,
            table,
            alias,
            on: position === 0 ? [] : linkOf(catalog, cleared.tables.slice(0, index), table, alias),
          }
        : source,
    ),
  }
}

/** テーブルを外し、その列を使っていた行も外す。 */
export function removeTable(builder: Builder, id: number): Builder {
  const removed = builder.tables.find((source) => source.id === id)
  if (!removed) return builder
  const cleared = mapRefs(builder, (ref) => (ref.alias === removed.alias ? null : ref))
  return { ...cleared, tables: firstWithoutJoin(cleared.tables.filter((source) => source.id !== id)) }
}

/** はじめのテーブルには、つなぎ方が無い。順番を入れ替えたら、付け直す。 */
export function firstWithoutJoin(tables: Keyed<QuerySource>[]): Keyed<QuerySource>[] {
  return tables.map((source, index) =>
    index === 0
      ? { ...source, join: null, on: [] }
      : {
          ...source,
          join: source.join ?? 'INNER',
          on: source.on.length > 0 ? source.on : [{ left: null, right: null }],
        },
  )
}

export function sameRef(a: ColumnRef | null, b: ColumnRef | null): boolean {
  return a !== null && b !== null && a.alias === b.alias && a.column === b.column
}

/** 集計を使っているのに、集計もまとめもしていない列（QRY-020） */
export function missingGroups(builder: Builder): ColumnRef[] {
  const aggregated =
    builder.groupBy.length > 0 ||
    builder.having.length > 0 ||
    [...builder.columns, ...builder.orderBy].some(({ term }) => term.function !== null)
  if (!aggregated) return []
  const result: ColumnRef[] = []
  for (const { term } of [...builder.columns, ...builder.orderBy]) {
    const { column } = term
    if (term.function !== null || column === null) continue
    if (![...builder.groupBy, ...result].some((group) => sameRef(group, column))) {
      result.push({ alias: column.alias, column: column.column })
    }
  }
  return result
}

/** 列の型。集計なら、その結果の型 */
export function typeOf(term: Term, builder: Builder, catalog: BuilderTable[]): ValueType | undefined {
  if (term.function === 'COUNT') return 'INTEGER'
  const source = builder.tables.find((entry) => entry.alias === term.column?.alias)
  const type = find(catalog, source?.table ?? '')?.columns.find(
    (entry) => entry.name === term.column?.column,
  )?.valueType
  return type !== undefined && (term.function === 'SUM' || term.function === 'AVG') ? 'DECIMAL' : type
}

/** その型で使える比べ方。クエリでは、日時の並びも選べる */
export function operatorsFor(type: ValueType | undefined): Operator[] {
  const operators = operatorsOf({ valueType: type ?? 'OTHER', options: [] })
  return type === 'DATETIME' || type === 'DATETIME_TZ'
    ? [...operators.slice(0, 7), 'IN', ...operators.slice(7)]
    : operators
}

/** 比べ方か列を変えたときに、値の数をそろえる。型が変わったら、値は残さない。 */
export function withOperator(condition: QueryCondition, operator: Operator, keep: boolean): QueryCondition {
  const count = valueCount(operator)
  const values: Operand[] = keep ? condition.values : []
  const wanted = count ?? Math.max(1, values.length)
  return {
    ...condition,
    operator,
    values: Array.from({ length: wanted }, (_, index) => values[index] ?? { parameter: false, text: '' }),
  }
}
