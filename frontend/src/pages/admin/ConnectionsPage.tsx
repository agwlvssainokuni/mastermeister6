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
import { Alert, Badge, Button, useToast } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import { toApiError, type ApiError } from '../../api/problem'
import type { AdminConnection, ConnectionOptions, ImportResult } from '../../api/types'
import { useApi } from '../../api/useApi'
import { useConnections } from '../../app/connections'
import { ConfirmDialog } from '../../components/ConfirmDialog'
import { Page } from '../../components/Page'
import { ErrorAlert, Loadable, Loading } from '../../components/Status'
import { useDateTime } from '../../components/useDateTime'
import { ConnectionForm } from './ConnectionForm'
import { ImportResultDialog } from './ImportResultDialog'
import { DB_LABEL } from './dbTypes'

type Dialog =
  | { kind: 'form'; connection: AdminConnection | null }
  | { kind: 'deactivate'; connection: AdminConnection }
  | { kind: 'imported'; connection: AdminConnection; result: ImportResult }

/** 接続の管理（CON-001〜003・CON-020）。 */
export function ConnectionsPage() {
  const { t } = useTranslation()
  const toast = useToast()
  const connections = useApi<AdminConnection[]>({ method: 'GET', path: '/api/admin/connections' })
  const options = useApi<ConnectionOptions>({ method: 'GET', path: '/api/admin/connections/options' })
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [importing, setImporting] = useState<AdminConnection | null>(null)
  const [error, setError] = useState<ApiError>()
  const close = () => setDialog(null)
  const available = useConnections().connections
  /** 一覧と、上のバーやメニューの「使える接続」を読み直す */
  const reload = () => {
    connections.reload()
    available.reload()
  }

  const importSchema = async (connection: AdminConnection) => {
    setImporting(connection)
    setError(undefined)
    try {
      const result = await call<ImportResult>('POST', `/api/admin/connections/${connection.id}/import`)
      setDialog({ kind: 'imported', connection, result })
      reload()
    } catch (cause) {
      setError(toApiError(cause))
    } finally {
      setImporting(null)
    }
  }
  const setActive = async (connection: AdminConnection, active: boolean) => {
    await call('POST', `/api/admin/connections/${connection.id}/${active ? 'activate' : 'deactivate'}`)
    toast.show({
      message: t(active ? 'connections.activated' : 'connections.deactivated', { name: connection.name }),
      variant: 'success',
    })
    reload()
  }
  const oldKeys = connections.data?.filter((connection) => connection.keyId !== options.data?.activeKeyId).length ?? 0
  const reencrypt = async () => {
    setError(undefined)
    try {
      const { count, unreadable } = await call<{ count: number; unreadable: string[] }>(
        'POST',
        '/api/admin/connections/reencrypt',
      )
      toast.show(
        unreadable.length === 0
          ? { message: t('connections.reencrypted', { n: count }), variant: 'success' }
          : {
              message: t('connections.reencryptedPartly', { n: count, names: unreadable.join(', ') }),
              variant: 'warning',
              duration: 20_000,
            },
      )
      connections.reload()
    } catch (cause) {
      setError(toApiError(cause))
    }
  }
  const activate = async (connection: AdminConnection) => {
    setError(undefined)
    try {
      await setActive(connection, true)
    } catch (cause) {
      setError(toApiError(cause))
    }
  }

  return (
    <Page
      title={t('connections.title')}
      actions={<Button onClick={() => setDialog({ kind: 'form', connection: null })}>{t('connections.add')}</Button>}
    >
      {error && <ErrorAlert error={error} />}
      {options.data && oldKeys > 0 && (
        <Alert
          variant="warning"
          title={t('connections.oldKeyTitle')}
          action={{ label: t('connections.reencrypt'), onClick: () => void reencrypt() }}
        >
          {t('connections.oldKeyText', { n: oldKeys })}
        </Alert>
      )}
      {importing && <Loading label={t('connections.importing', { name: importing.name })} />}
      <Loadable state={connections}>
        {(list) =>
          list.length === 0 ? (
            <Alert variant="info">{t('connections.empty')}</Alert>
          ) : (
            <ConnectionTable
              connections={list}
              busy={importing !== null}
              onEdit={(connection) => setDialog({ kind: 'form', connection })}
              onImport={(connection) => void importSchema(connection)}
              onActivate={(connection) => void activate(connection)}
              onDeactivate={(connection) => setDialog({ kind: 'deactivate', connection })}
            />
          )
        }
      </Loadable>

      {dialog?.kind === 'form' && (
        <ConnectionForm
          connection={dialog.connection}
          onClose={close}
          onSaved={(saved) => {
            close()
            toast.show({ message: t('connections.saved', { name: saved.name }), variant: 'success' })
            reload()
          }}
        />
      )}
      {dialog?.kind === 'deactivate' && (
        <ConfirmDialog
          title={t('connections.deactivateTitle', { name: dialog.connection.name })}
          confirmLabel={t('connections.deactivate')}
          onConfirm={() => setActive(dialog.connection, false)}
          onClose={close}
        >
          {t('connections.deactivateText')}
        </ConfirmDialog>
      )}
      {dialog?.kind === 'imported' && (
        <ImportResultDialog connectionId={dialog.connection.id} result={dialog.result} onClose={close} />
      )}
    </Page>
  )
}

interface ConnectionTableProps {
  connections: AdminConnection[]
  /** 取込の間は、次の取込を始めさせない */
  busy: boolean
  onEdit: (connection: AdminConnection) => void
  onImport: (connection: AdminConnection) => void
  onActivate: (connection: AdminConnection) => void
  onDeactivate: (connection: AdminConnection) => void
}

function ConnectionTable(props: ConnectionTableProps) {
  const { t } = useTranslation()
  const dateTime = useDateTime()
  return (
    <table className="list-table" aria-label={t('connections.title')}>
      <thead>
        <tr>
          <th>{t('connections.name')}</th>
          <th>{t('connections.type')}</th>
          <th>{t('connections.target')}</th>
          <th>{t('connections.importedAt')}</th>
          <th>{t('connections.key')}</th>
          <th>{t('connections.state')}</th>
          <th aria-label={t('grid.actions')} />
        </tr>
      </thead>
      <tbody>
        {props.connections.map((connection) => (
          <tr key={connection.id}>
            <td>{connection.name}</td>
            <td>{DB_LABEL[connection.type]}</td>
            <td className="mono">
              {connection.host}:{connection.port}/{connection.database}
            </td>
            <td className="list-table-date">
              {connection.importedAt ? (
                dateTime(connection.importedAt)
              ) : (
                <span className="muted">{t('connections.notImported')}</span>
              )}
            </td>
            <td>{connection.keyId}</td>
            <td>
              <Badge variant={connection.active ? 'success' : 'secondary'}>
                {connection.active ? t('connections.active') : t('connections.inactive')}
              </Badge>
            </td>
            <td>
              <div className="list-table-actions">
                <Button size="sm" variant="secondary" onClick={() => props.onEdit(connection)}>
                  {t('common.edit')}
                </Button>
                {connection.active ? (
                  <>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={props.busy}
                      onClick={() => props.onImport(connection)}
                    >
                      {t('connections.import')}
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => props.onDeactivate(connection)}>
                      {t('connections.deactivate')}
                    </Button>
                  </>
                ) : (
                  <Button size="sm" variant="ghost" onClick={() => props.onActivate(connection)}>
                    {t('connections.activate')}
                  </Button>
                )}
              </div>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
