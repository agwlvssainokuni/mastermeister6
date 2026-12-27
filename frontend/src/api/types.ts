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
import type { Operator } from '../components/operators'
import type { Language } from '../i18n'
import type { Problem } from './problem'

/** アプリ全体の外観（UI-020） */
export interface Appearance {
  brand: 'blue' | 'green' | 'purple' | 'orange'
  fontFamily: 'sans' | 'serif'
}

export interface PublicSettings {
  passwordMinLength: number
  mailAvailable: boolean
  appearance: Appearance
}

export interface UserRow {
  id: number
  email: string
  displayName: string
  admin: boolean
  suspended: boolean
  failureCount: number
  lockedUntil: string | null
  language: Language
  registeredAt: string
  lastLoginAt: string | null
}

export interface InvitationRow {
  id: number
  email: string
  language: Language
  invitedBy: string
  invitedAt: string
  expiresAt: string
  expired: boolean
  mailStatus: 'SENDING' | 'SENT' | 'FAILED'
}

export interface Connection {
  id: number
  name: string
}

export interface Label {
  ja: string
  en: string
}

export interface TableSummary {
  schema: string
  name: string
  label: Label | null
  remarks: string | null
  view: boolean
  canCreate: boolean
  canUpdate: boolean
  canDelete: boolean
}

export type ValueType =
  | 'STRING'
  | 'INTEGER'
  | 'DECIMAL'
  | 'BOOLEAN'
  | 'DATE'
  | 'TIME'
  | 'DATETIME'
  | 'DATETIME_TZ'
  | 'UUID'
  | 'BINARY'
  | 'OTHER'

export type Restriction =
  | 'VIEW'
  | 'NO_PRIMARY_KEY'
  | 'PRIMARY_KEY_NOT_READABLE'
  | 'PRIMARY_KEY'
  | 'NO_PERMISSION'
  | 'REQUIRED_COLUMN_NOT_EDITABLE'
  | 'READ_ONLY_BY_CUSTOMIZATION'
  | 'UNSUPPORTED_TYPE'

export type Widget = 'TEXT' | 'TEXTAREA' | 'NUMBER' | 'SELECT' | 'RADIO' | 'CHECKBOX' | 'DATE' | 'TIME' | 'DATETIME'

export interface ColumnOption {
  value: string
  label: Label | null
}

export interface ColumnValidation {
  type: 'REQUIRED' | 'LENGTH' | 'RANGE' | 'PATTERN'
  pattern: string | null
  min: string | null
  max: string | null
  message: Label | null
}

/** 一覧と編集のための列（REC-002） */
export interface ColumnDefinition {
  name: string
  label: Label | null
  remarks: string | null
  typeName: string
  valueType: ValueType
  maxLength: number | null
  precision: number | null
  scale: number | null
  nullable: boolean
  hasDefault: boolean
  autoNumber: boolean
  primaryKey: boolean
  required: boolean
  widget: Widget
  options: ColumnOption[]
  validations: ColumnValidation[]
  updateRestriction: Restriction | null
  insertRestriction: Restriction | null
  /** 値を選べる参照先（REC-030）。無いか、読めなければ null */
  reference: ColumnReference | null
}

export interface ColumnReference {
  /** 1行を選ぶと、いっしょに値の入る列 */
  columns: string[]
  schema: string
  table: string
  label: Label | null
  remarks: string | null
}

/** 参照先の検索の結果（REC-031） */
export interface ReferencePage {
  columns: {
    name: string
    label: Label | null
    remarks: string | null
    valueType: ValueType
    /** この値が入る列。見出しの列なら null */
    sets: string | null
  }[]
  rows: (string | null)[][]
  page: number
  hasNext: boolean
}

export interface TableDefinition {
  version: string
  schema: string
  name: string
  label: Label | null
  remarks: string | null
  view: boolean
  createRestriction: Restriction | null
  requiredNotEditable: number
  deleteRestriction: Restriction | null
  columns: ColumnDefinition[]
}

export interface UniqueConstraint {
  name: string
  columns: string[]
}

export interface ForeignKey {
  name: string
  columns: string[]
  refSchema: string
  refTable: string
  refColumns: string[]
}

/** 取り込んだ構造（CON-024） */
export interface TableStructure {
  schema: string
  name: string
  remarks: string | null
  view: boolean
  columns: {
    name: string
    typeName: string
    maxLength: number | null
    precision: number | null
    scale: number | null
    nullable: boolean
    defaultValue: string | null
    autoNumber: boolean
    primaryKey: boolean
    remarks: string | null
  }[]
  primaryKey: string[]
  uniques: UniqueConstraint[]
  foreignKeys: ForeignKey[]
}

export type RowValues = Record<string, string | null>

export interface Row {
  key: Record<string, string> | null
  rowVersion: string | null
  values: RowValues
  truncated: string[]
}

/** CSV を調べた結果（REC-041） */
export interface CsvImported {
  added: RowValues[]
  changed: { row: Row; values: RowValues }[]
  unchanged: number
}

export interface RowPage extends PageOf<Row> {
  definitionVersion: string
}

export interface PageOf<T> {
  items: T[]
  page: number
  size: number
  total: number
}

export type DbType = 'MYSQL' | 'MARIADB' | 'POSTGRESQL' | 'H2'

export interface ConnectionSettings {
  name: string
  type: DbType
  host: string
  port: number
  database: string
  schemas: string[]
  parameters: string[]
  username: string
  password: string
}

export interface AdminConnection extends Omit<ConnectionSettings, 'password'> {
  id: number
  active: boolean
  importedAt: string | null
  keyId: number
}

export type ConnectFailure = 'AUTHENTICATION_FAILED' | 'HOST_UNREACHABLE' | 'DATABASE_NOT_FOUND' | 'TIMEOUT' | 'OTHER'

export interface TestResult {
  failure: ConnectFailure | null
  product: string | null
}

export interface ImportResult {
  schemas: { schema: string; error: string | null }[]
  tables: number
  columns: number
  added: string[]
  changed: string[]
  removed: string[]
  removedCustomizations: number
}

export type SubjectType = 'USER' | 'GROUP'

export interface PermissionSubject {
  type: SubjectType
  id: number
  name: string
  email: string | null
  groups: string[]
}

export type PrimaryLevel = 'NONE' | 'READ' | 'UPDATE'
export type ScopeLevel = 'SCHEMA' | 'TABLE' | 'COLUMN'

export interface Effective<T = PrimaryLevel> {
  value: T
  scope: string | null
  level: ScopeLevel | null
  group: string | null
}

export interface PermissionColumn {
  name: string
  typeName: string
  primaryKey: boolean
  foreignKey: boolean
  nullable: boolean
  remarks: string | null
  primary: PrimaryLevel | null
  effective: Effective
}

export interface PermissionTable {
  name: string
  view: boolean
  remarks: string | null
  primary: PrimaryLevel | null
  create: boolean | null
  delete: boolean | null
  effective: Effective
  effectiveCreate: Effective<'ALLOW' | 'DENY'>
  effectiveDelete: Effective<'ALLOW' | 'DENY'>
  columns: PermissionColumn[]
}

export interface PermissionSchema {
  name: string
  primary: PrimaryLevel | null
  create: boolean | null
  delete: boolean | null
  effective: Effective
  effectiveCreate: Effective<'ALLOW' | 'DENY'>
  effectiveDelete: Effective<'ALLOW' | 'DENY'>
  tables: PermissionTable[]
}

export interface ConnectionOptions {
  types: { type: DbType; defaultPort: number }[]
  activeKeyId: number
}

export interface Group {
  id: number
  name: string
  members: number
  permissions: number
}

export interface GroupMember {
  id: number
  displayName: string
  email: string
  suspended: boolean
}

export interface PermissionValues {
  primary: PrimaryLevel | null
  create: boolean | null
  delete: boolean | null
}

export interface OrphanPermission extends PermissionValues {
  id: number
  subjectType: SubjectType
  subject: string
  scope: string
  level: ScopeLevel
}

export interface PermissionChange {
  kind: 'ADDED' | 'CHANGED' | 'REMOVED'
  subjectType: SubjectType
  subject: string
  scope: string
  before: PermissionValues | null
  after: PermissionValues | null
}

export interface PermissionPreview {
  revision: string
  added: number
  changed: number
  removed: number
  unchanged: number
  changes: PermissionChange[]
  warningCount: number
  warnings: { location: string; line: number; scope: string }[]
}

export interface CustomizedTable {
  schema: string
  table: string
  label: Label | null
  columns: number
}

export interface CustomizationPreview {
  revision: string
  added: number
  changed: number
  removed: number
  unchanged: number
  changes: { kind: 'ADDED' | 'CHANGED' | 'REMOVED'; table: string; columns: string[] }[]
}

// ---- クエリ（QRY）

export interface QueryParameter {
  name: string
  type: ValueType
  /** IN に使う並びか */
  multiple: boolean
  /** null なら NULL */
  value: string | null
  values: string[] | null
}

export interface QueryResult {
  /** 続きのページと CSV を求めるときの番号 */
  executionId: number
  columns: { name: string; valueType: ValueType }[]
  rows: (string | null)[][]
  page: number
  size: number
  hasNext: boolean
  /** 見られる行数の上限に届いたか */
  limited: boolean
  elapsedMillis: number
}

/** 書いている途中の SQL を調べた結果 */
export interface Inspection {
  parameters: { name: string; type: ValueType; multiple: boolean }[]
  problem: Problem | null
}

export interface SavedQuery {
  id: number
  name: string
  description: string | null
  sql: string
  parameters: QueryParameter[]
  visibility: 'PUBLIC' | 'PRIVATE'
  connectionId: number
  connectionName: string
  ownerName: string
  mine: boolean
  retired: boolean
  updatedAt: string
  executionCount: number
  lastExecutedAt: string | null
}

export interface QueryExecution {
  id: number
  executedAt: string
  userId: number
  userName: string
  connectionId: number
  connectionName: string
  schema: string
  sql: string
  parameters: QueryParameter[]
  savedQueryId: number | null
  savedQueryName: string | null
  /** SUCCESS か、エラー応答の code */
  result: string
  rowCount: number | null
  moreRows: boolean
  elapsedMillis: number
}

export interface HistoryOptions {
  connections: { id: number; name: string }[]
  schemas: string[]
  users: { id: number; name: string }[]
}

export interface BuilderTable {
  name: string
  label: Label | null
  remarks: string | null
  /** 全列を読めるか。読めなければ、クエリでは使えない */
  available: boolean
  columns: { name: string; label: Label | null; remarks: string | null; valueType: ValueType }[]
  foreignKeys: { columns: string[]; refTable: string; refColumns: string[] }[]
}

/** 列を、テーブルの別名と名前で指すもの */
export interface ColumnRef {
  alias: string
  column: string
}

export type Aggregate = 'COUNT' | 'SUM' | 'AVG' | 'MIN' | 'MAX'
export type JoinKind = 'INNER' | 'LEFT' | 'RIGHT'

/** 列か、列の集計。COUNT(*) では column が null */
export interface Term {
  function: Aggregate | null
  distinct: boolean
  column: ColumnRef | null
}

export interface Operand {
  /** text が、値ではなくパラメータの名前か */
  parameter: boolean
  text: string
}

export interface QuerySource {
  table: string
  alias: string
  /** はじめのテーブルでは null */
  join: JoinKind | null
  on: { left: ColumnRef | null; right: ColumnRef | null }[]
}

export interface QueryItem {
  term: Term
  label: string | null
}

export interface QueryCondition {
  term: Term
  operator: Operator
  values: Operand[]
}

export interface QueryOrder {
  term: Term
  descending: boolean
}

/** ビルダーで組み立てた内容（QRY-020） */
export interface QueryModel {
  tables: QuerySource[]
  distinct: boolean
  columns: QueryItem[]
  where: QueryCondition[]
  groupBy: ColumnRef[]
  having: QueryCondition[]
  orderBy: QueryOrder[]
  limit: number | null
  offset: number | null
}

// ---- 監査（UI-030）

export interface AuditRow {
  id: number
  occurredAt: string
  type: string
  result: 'SUCCESS' | 'FAILURE'
  reason: string | null
  /** 操作した人。分からなければ null */
  actor: string | null
  connection: string | null
  target: string | null
}

export interface AuditDetail {
  event: AuditRow
  /** 種類ごとの項目 */
  detail: Record<string, unknown>
  traceId: string | null
}

export interface AuditOptions {
  types: string[]
  users: { id: number; name: string }[]
  connections: { id: number; name: string }[]
}
