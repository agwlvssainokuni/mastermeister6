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
import './ConnectionForm.css'
import { Alert, Button, FormField, Modal, Select, Textarea, TextInput } from 'make-you-chic-ui'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import { toApiError, type ApiError } from '../../api/problem'
import type { AdminConnection, ConnectionOptions, ConnectionSettings, DbType, TestResult } from '../../api/types'
import { useApi } from '../../api/useApi'
import { fieldText } from '../../components/problemText'
import { ErrorAlert } from '../../components/Status'
import { DB_LABEL, DB_TYPES } from './dbTypes'

interface FormValues {
  name: string
  type: DbType
  host: string
  port: string
  database: string
  schemas: string
  parameters: string
  username: string
  password: string
}

const lines = (text: string) =>
  text
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line !== '')

function initialValues(connection: AdminConnection | null): FormValues {
  return {
    name: connection?.name ?? '',
    type: connection?.type ?? 'POSTGRESQL',
    host: connection?.host ?? '',
    port: connection ? String(connection.port) : '',
    database: connection?.database ?? '',
    schemas: connection?.schemas.join('\n') ?? '',
    parameters: connection?.parameters.join('\n') ?? '',
    username: connection?.username ?? '',
    password: '',
  }
}

export interface ConnectionFormProps {
  /** 編集する接続。追加なら null */
  connection: AdminConnection | null
  onSaved: (connection: AdminConnection) => void
  onClose: () => void
}

/** 接続の追加と編集。試して成功しなくても保存できる（CON-002）。 */
export function ConnectionForm({ connection, onSaved, onClose }: ConnectionFormProps) {
  const { t } = useTranslation()
  const options = useApi<ConnectionOptions>({ method: 'GET', path: '/api/admin/connections/options' })
  const [values, setValues] = useState(() => initialValues(connection))
  const [running, setRunning] = useState<'save' | 'test' | null>(null)
  const [error, setError] = useState<ApiError>()
  const [tested, setTested] = useState<TestResult>()

  const set = (field: keyof FormValues) => (value: string) => {
    setValues((previous) => ({ ...previous, [field]: value }))
    // 値を変えたら、前に試した結果は当てはまらない
    setTested(undefined)
  }
  const defaultPort = options.data?.types.find((entry) => entry.type === values.type)?.defaultPort
  const settings = (): ConnectionSettings => ({
    ...values,
    port: values.port.trim() === '' ? (defaultPort ?? 0) : Number(values.port) || 0,
    schemas: lines(values.schemas),
    parameters: lines(values.parameters),
  })

  const run = async (kind: 'save' | 'test', work: () => Promise<void>) => {
    setRunning(kind)
    setError(undefined)
    setTested(undefined)
    try {
      await work()
    } catch (cause) {
      setError(toApiError(cause))
    }
    setRunning(null)
  }
  const save = (event: FormEvent) => {
    event.preventDefault()
    void run('save', async () =>
      onSaved(
        connection === null
          ? await call<AdminConnection>('POST', '/api/admin/connections', settings())
          : await call<AdminConnection>('PUT', `/api/admin/connections/${connection.id}`, settings()),
      ),
    )
  }
  const test = () =>
    void run('test', async () =>
      setTested(
        await call<TestResult>('POST', '/api/admin/connections/test', {
          id: connection?.id ?? null,
          settings: settings(),
        }),
      ),
    )

  const text = (field: 'name' | 'host' | 'database' | 'username', required = true) => ({
    label: t(`connections.${field}`),
    required,
    error: fieldText(error, field, t),
  })
  const mySql = values.type === 'MYSQL' || values.type === 'MARIADB'

  return (
    <Modal
      open
      onClose={onClose}
      title={connection === null ? t('connections.addTitle') : t('connections.editTitle')}
      size="lg"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <form noValidate onSubmit={save}>
        <div className="connection-form">
          <div className="connection-form-wide">
            <FormField {...text('name')} helperText={t('connections.nameHelp')}>
              <TextInput value={values.name} onChange={set('name')} />
            </FormField>
          </div>
          <FormField label={t('connections.type')} required error={fieldText(error, 'type', t)}>
            <Select
              value={values.type}
              disabled={connection !== null}
              options={DB_TYPES.map((type) => ({ value: type, label: DB_LABEL[type] }))}
              onChange={set('type')}
            />
          </FormField>
          <FormField
            {...text('database')}
            helperText={values.type === 'H2' ? t('connections.databaseHelpH2') : undefined}
          >
            <TextInput value={values.database} onChange={set('database')} />
          </FormField>
          <FormField {...text('host')}>
            <TextInput value={values.host} onChange={set('host')} />
          </FormField>
          <FormField label={t('connections.port')} error={fieldText(error, 'port', t)}>
            <TextInput
              inputMode="numeric"
              value={values.port}
              onChange={set('port')}
              placeholder={defaultPort === undefined ? undefined : String(defaultPort)}
            />
          </FormField>
          <FormField {...text('username')}>
            <TextInput autoComplete="off" value={values.username} onChange={set('username')} />
          </FormField>
          <FormField
            label={t('connections.password')}
            required={connection === null}
            error={fieldText(error, 'password', t)}
            helperText={connection === null ? undefined : t('connections.passwordKeep')}
          >
            <TextInput type="password" autoComplete="new-password" value={values.password} onChange={set('password')} />
          </FormField>
          <FormField
            label={t('connections.schemas')}
            error={fieldText(error, 'schemas', t)}
            helperText={mySql ? t('connections.schemasHelpMySql') : t('connections.schemasHelp')}
          >
            <Textarea value={values.schemas} onChange={set('schemas')} />
          </FormField>
          <FormField
            label={t('connections.parameters')}
            error={fieldText(error, 'parameters', t)}
            helperText={t('connections.parametersHelp')}
          >
            <Textarea value={values.parameters} onChange={set('parameters')} />
          </FormField>
        </div>
        {error && error.problem.code !== 'VALIDATION_FAILED' && (
          <div className="connection-form-result">
            <ErrorAlert error={error} />
          </div>
        )}
        {tested && (
          <div className="connection-form-result" role="status">
            {tested.failure === null ? (
              <Alert variant="success">{t('connections.testOk', { product: tested.product ?? '' })}</Alert>
            ) : (
              <Alert variant="danger" title={t('connections.testFailed')}>
                {t(`connections.failure.${tested.failure}`)}
              </Alert>
            )}
          </div>
        )}
        <div className="button-row">
          <Button
            type="button"
            variant="secondary"
            className="button-row-start"
            loading={running === 'test'}
            disabled={running !== null}
            onClick={test}
          >
            {t('connections.test')}
          </Button>
          <Button type="button" variant="secondary" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button type="submit" loading={running === 'save'} disabled={running !== null}>
            {t('common.save')}
          </Button>
        </div>
      </form>
    </Modal>
  )
}
