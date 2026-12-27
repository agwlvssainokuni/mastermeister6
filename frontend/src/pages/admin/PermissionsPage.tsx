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
import './PermissionsPage.css'
import { Alert, Button, FormField, Select, TextInput, useToast } from 'make-you-chic-ui'
import { useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { call, download } from '../../api/client'
import { toApiError, type ApiError } from '../../api/problem'
import type { AdminConnection, OrphanPermission, PermissionSchema, PermissionSubject } from '../../api/types'
import { useApi } from '../../api/useApi'
import { useConnections } from '../../app/connections'
import { Page } from '../../components/Page'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'
import { OrphanPermissions } from './OrphanPermissions'
import { PermissionBulk } from './PermissionBulk'
import { PermissionImport } from './PermissionImport'
import { PermissionTree, type Change } from './PermissionTree'
import { scopeName, visibleRows, type PermissionRow } from './permissionRows'

const subjectKey = (subject: PermissionSubject) => `${subject.type}:${subject.id}`

/** 権限の設定（PRM-020・PRM-021）。接続と相手は URL に含める。 */
export function PermissionsPage() {
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const connections = useApi<AdminConnection[]>({ method: 'GET', path: '/api/admin/connections' })
  const subjects = useApi<PermissionSubject[]>({ method: 'GET', path: '/api/admin/permission-subjects' })
  const [text, setText] = useState('')
  const [importing, setImporting] = useState(false)
  // 取込の後に、木を読み直させる
  const [imported, setImported] = useState(0)
  const available = useConnections().connections
  const exporting = useSubmit()

  const connection = connections.data?.find((entry) => String(entry.id) === params.get('connection'))
  const subject = subjects.data?.find((entry) => subjectKey(entry) === params.get('subject'))
  const path = `/api/admin/connections/${connection?.id}/permissions`
  const orphans = useApi<OrphanPermission[]>(connection ? { method: 'GET', path: `${path}/orphans` } : null)
  const select = (name: string, value: string) =>
    setParams((previous) => {
      const next = new URLSearchParams(previous)
      if (value === '') next.delete(name)
      else next.set(name, value)
      return next
    })

  return (
    <Page
      title={t('permissions.title')}
      actions={
        connection && (
          <>
            <Button
              size="sm"
              variant="secondary"
              loading={exporting.running}
              onClick={() =>
                void exporting.run(() => download(`${path}/export`, `permissions-${connection.name}.yaml`))
              }
            >
              {t('permissions.export')}
            </Button>
            <Button size="sm" variant="secondary" onClick={() => setImporting(true)}>
              {t('permissions.import')}
            </Button>
          </>
        )
      }
    >
      {exporting.error && <ErrorAlert error={exporting.error} />}
      <Loadable state={connections}>
        {(connectionList) => (
          <Loadable state={subjects}>
            {(subjectList) => (
              <div className="permissions-subject">
                <div className="permissions-select">
                  <FormField label={t('permissions.connection')}>
                    <Select
                      value={connection ? String(connection.id) : ''}
                      options={[
                        { value: '', label: t('permissions.choose') },
                        ...connectionList.map((entry) => ({ value: String(entry.id), label: entry.name })),
                      ]}
                      onChange={(value) => select('connection', value)}
                    />
                  </FormField>
                </div>
                <div className="permissions-select">
                  <FormField label={t('permissions.subject')}>
                    <Select
                      value={subject ? subjectKey(subject) : ''}
                      options={[
                        { value: '', label: t('permissions.choose') },
                        ...subjectList.map((entry) => ({
                          value: subjectKey(entry),
                          label: t('permissions.subjectLabel', {
                            kind: t(entry.type === 'USER' ? 'permissions.user' : 'permissions.group'),
                            name: entry.name,
                          }),
                        })),
                      ]}
                      onChange={(value) => select('subject', value)}
                    />
                  </FormField>
                </div>
                <div className="permissions-select">
                  <FormField label={t('permissions.search')}>
                    <TextInput value={text} onChange={setText} placeholder={t('permissions.searchPlaceholder')} />
                  </FormField>
                </div>
              </div>
            )}
          </Loadable>
        )}
      </Loadable>
      {subject && subject.groups.length > 0 && (
        <p className="muted">{t('permissions.groupsOf', { names: subject.groups.join(', ') })}</p>
      )}
      {connections.data &&
        subjects.data &&
        (connection && subject ? (
          <SubjectPermissions
            key={`${connection.id}/${subjectKey(subject)}/${imported}`}
            connection={connection}
            subject={subject}
            keyword={text}
          />
        ) : (
          <Alert variant="info">{t('permissions.chooseBoth')}</Alert>
        ))}
      {connection && <OrphanPermissions key={connection.id} path={path} orphans={orphans} />}
      {connection && importing && (
        <PermissionImport
          path={path}
          onClose={() => setImporting(false)}
          onDone={() => {
            setImporting(false)
            setImported((value) => value + 1)
            orphans.reload()
            available.reload()
          }}
        />
      )}
    </Page>
  )
}

interface SubjectPermissionsProps {
  connection: AdminConnection
  subject: PermissionSubject
  keyword: string
}

function SubjectPermissions({ connection, subject, keyword }: SubjectPermissionsProps) {
  const { t } = useTranslation()
  const toast = useToast()
  const available = useConnections().connections
  const path = `/api/admin/connections/${connection.id}/permissions`
  const tree = useApi<PermissionSchema[]>({
    method: 'GET',
    path: `${path}?${new URLSearchParams({ subjectType: subject.type, subjectId: String(subject.id) })}`,
  })
  const [closed, setClosed] = useState(new Set<string>())
  const [opened, setOpened] = useState(new Set<string>())
  const [selected, setSelected] = useState(new Map<string, PermissionRow>())
  const [saving, setSaving] = useState<Change | null>(null)
  const [error, setError] = useState<ApiError>()
  const rows = useMemo(
    () => (tree.latest ? visibleRows(tree.latest, keyword, closed, opened) : []),
    [tree.latest, keyword, closed, opened],
  )

  const toggle = (row: PermissionRow) => {
    const set = row.level === 'SCHEMA' ? setClosed : setOpened
    set((previous) => {
      const next = new Set(previous)
      if (!next.delete(row.id)) next.add(row.id)
      return next
    })
  }
  const change = async (next: Change) => {
    setSaving(next)
    setError(undefined)
    try {
      await call('PUT', path, {
        subject: { type: subject.type, id: subject.id },
        scopes: next.rows.map((row) => row.scope),
        field: next.field,
        value: next.value,
      })
      const [first] = next.rows
      toast.show({
        message:
          next.rows.length === 1 && first
            ? t('permissions.saved', { name: scopeName(first.scope) })
            : t('permissions.savedMany', { n: next.rows.length }),
        variant: 'success',
      })
      tree.reload()
      // 自分の権限を変えたときに、上のバーやメニューにもすぐ出す
      available.reload()
    } catch (cause) {
      setError(toApiError(cause))
    }
    setSaving(null)
  }

  if (connection.importedAt === null) return <Alert variant="info">{t('permissions.notImported')}</Alert>
  return (
    <>
      {error && <ErrorAlert error={error} />}
      <Loadable state={tree}>
        {() =>
          rows.length === 0 ? (
            <p className="muted">{t('permissions.noMatch', { text: keyword })}</p>
          ) : (
            <PermissionTree
              rows={rows}
              saving={saving}
              isOpen={(row) => (row.level === 'SCHEMA' ? !closed.has(row.id) : opened.has(row.id))}
              onToggle={toggle}
              isSelected={(row) => selected.has(row.id)}
              onSelect={(row, on) =>
                setSelected((previous) => {
                  const next = new Map(previous)
                  if (on) next.set(row.id, row)
                  else next.delete(row.id)
                  return next
                })
              }
              onChange={(next) => void change(next)}
            />
          )
        }
      </Loadable>
      {selected.size > 0 && (
        <PermissionBulk
          count={selected.size}
          onApply={(value) => {
            void change({ rows: [...selected.values()], field: 'PRIMARY', value })
            setSelected(new Map())
          }}
          onClear={() => setSelected(new Map())}
        />
      )}
    </>
  )
}
