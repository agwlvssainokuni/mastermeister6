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
import type { Language } from '../i18n'

export interface PublicSettings {
  passwordMinLength: number
  mailAvailable: boolean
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

export interface TableSummary {
  schema: string
  name: string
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

export interface ColumnDefinition {
  name: string
  typeName: string
  valueType: ValueType
  maxLength: number | null
  precision: number | null
  scale: number | null
  nullable: boolean
  defaultValue: string | null
  autoNumber: boolean
  primaryKey: boolean
  remarks: string | null
  updateRestriction: string | null
  insertRestriction: string | null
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

export interface TableDefinition {
  schema: string
  name: string
  remarks: string | null
  view: boolean
  createRestriction: string | null
  deleteRestriction: string | null
  columns: ColumnDefinition[]
  primaryKey: string[]
  uniques: UniqueConstraint[]
  foreignKeys: ForeignKey[]
}

export interface Row {
  key: Record<string, string> | null
  values: Record<string, string | null>
  truncated: string[]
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

export interface Effective {
  value: PrimaryLevel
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
  columns: PermissionColumn[]
}

export interface PermissionSchema {
  name: string
  primary: PrimaryLevel | null
  create: boolean | null
  delete: boolean | null
  effective: Effective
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
