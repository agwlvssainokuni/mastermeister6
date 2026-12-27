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

// モックの見本のデータ。実在の会社や人とは関係ない。
export type ValueType = 'INTEGER' | 'DECIMAL' | 'STRING' | 'BOOLEAN' | 'DATE' | 'DATETIME_TZ'
export type Widget = 'TEXT' | 'NUMBER' | 'SELECT' | 'CHECKBOX' | 'DATE' | 'DATETIME' | 'REFERENCE'
export type Row = Record<string, string | null>

export interface ColumnDef {
  name: string
  label: string
  type: ValueType
  widget: Widget
  nullable: boolean
  primaryKey?: boolean
  autoNumber?: boolean
  lockedReason?: string
  options?: { value: string; label: string }[]
}

export const CONNECTIONS = [
  { id: '1', name: '販売管理（開発）' },
  { id: '2', name: '販売管理（本番）' },
  { id: '3', name: '人事' },
]

export const TABLES = [
  {
    schema: 'sales',
    name: 'orders',
    label: '注文',
    comment: '受注の見出し',
    kind: 'テーブル',
    can: '表示・変更・追加・削除',
  },
  {
    schema: 'sales',
    name: 'order_items',
    label: '注文の明細',
    comment: '受注の明細。1件の注文に1行以上',
    kind: 'テーブル',
    can: '表示・変更',
  },
  {
    schema: 'sales',
    name: 'customers',
    label: '顧客',
    comment: '取引先のマスタ',
    kind: 'テーブル',
    can: '表示・変更・追加',
  },
  { schema: 'sales', name: 'products', label: '商品', comment: '商品のマスタ', kind: 'テーブル', can: '表示' },
  { schema: 'sales', name: '売上集計', label: '売上集計', comment: '月ごとの売上', kind: 'ビュー', can: '表示' },
  {
    schema: 'hr',
    name: 'employees',
    label: '社員',
    comment: '社員のマスタ',
    kind: 'テーブル',
    can: '表示（一部の列）',
  },
]

export const STATUS_OPTIONS = [
  { value: 'NEW', label: '新規' },
  { value: 'PROCESSING', label: '処理中' },
  { value: 'DONE', label: '完了' },
  { value: 'CANCELLED', label: '取り消し' },
]

export const ORDER_COLUMNS: ColumnDef[] = [
  { name: 'id', label: 'ID', type: 'INTEGER', widget: 'NUMBER', nullable: false, primaryKey: true, autoNumber: true },
  { name: 'status', label: '状態', type: 'STRING', widget: 'SELECT', nullable: false, options: STATUS_OPTIONS },
  { name: 'customer_code', label: '顧客', type: 'STRING', widget: 'REFERENCE', nullable: false },
  { name: 'amount', label: '金額', type: 'DECIMAL', widget: 'NUMBER', nullable: false },
  { name: 'ordered_at', label: '受注日時', type: 'DATETIME_TZ', widget: 'DATETIME', nullable: false },
  { name: 'delivery_date', label: '納品日', type: 'DATE', widget: 'DATE', nullable: true },
  { name: 'express', label: '急ぎ', type: 'BOOLEAN', widget: 'CHECKBOX', nullable: false },
  { name: 'note', label: '備考', type: 'STRING', widget: 'TEXT', nullable: true },
  {
    name: 'updated_at',
    label: '更新日時',
    type: 'DATETIME_TZ',
    widget: 'DATETIME',
    nullable: false,
    lockedReason: 'カスタマイズ定義で読み取り専用になっています',
  },
]

const NAMES = ['山田商店', '鈴木工業', '佐藤電機', '高橋物産', '田中製作所', '伊藤食品', '渡辺建設', '中村印刷']
export const CUSTOMERS = Array.from({ length: 48 }, (_, i) => ({
  code: `C${String(i + 1).padStart(3, '0')}`,
  name: `${NAMES[i % NAMES.length]}${i >= NAMES.length ? ` ${Math.floor(i / NAMES.length) + 1}号店` : ''}`,
  city: ['東京', '大阪', '名古屋', '福岡', '札幌'][i % 5]!,
}))

const pad = (n: number) => String(n).padStart(2, '0')
export const ORDERS: Row[] = Array.from({ length: 134 }, (_, i) => {
  const day = (i % 28) + 1
  const month = 12 - Math.floor(i / 28)
  return {
    id: String(1134 - i),
    status: STATUS_OPTIONS[(i * 7) % 4]!.value,
    customer_code: CUSTOMERS[(i * 5) % CUSTOMERS.length]!.code,
    amount: `${((i * 1370) % 98000) + 500}.00`,
    ordered_at: `2026-${pad(month)}-${pad(day)} ${pad(9 + (i % 9))}:${pad((i * 13) % 60)}:00`,
    delivery_date: i % 4 === 0 ? null : `2026-${pad(month)}-${pad(Math.min(28, day + 3))}`,
    express: i % 5 === 0 ? 'true' : 'false',
    note: i % 3 === 0 ? '午前中に届ける' : i % 7 === 0 ? '' : null,
    updated_at: `2026-${pad(month)}-${pad(day)} 18:00:00`,
  }
})
