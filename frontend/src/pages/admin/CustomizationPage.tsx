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
import { Alert, Button, Checkbox, FormField, Modal, Select, TextInput } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { download } from '../../api/client'
import type { AdminConnection, CustomizationPreview, CustomizedTable } from '../../api/types'
import { useApi } from '../../api/useApi'
import { labelText } from '../../components/labels'
import { Page } from '../../components/Page'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'
import { YamlImport } from '../../components/YamlImport'

/** 表示と入力の調整（REC-050〜052）。中身は YAML で書き、この画面では出し入れと、今の内容の一覧を扱う。 */
export function CustomizationPage() {
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const connections = useApi<AdminConnection[]>({ method: 'GET', path: '/api/admin/connections' })
  const connection = connections.data?.find((entry) => String(entry.id) === params.get('connection'))
  return (
    <Page title={t('customization.title')}>
      <p>{t('customization.intro')}</p>
      <Loadable state={connections}>
        {(list) => (
          <div className="form-narrow">
            <FormField label={t('permissions.connection')}>
              <Select
                value={connection ? String(connection.id) : ''}
                options={[
                  { value: '', label: t('permissions.choose') },
                  ...list.map((entry) => ({ value: String(entry.id), label: entry.name })),
                ]}
                onChange={(value) => setParams(value === '' ? {} : { connection: value })}
              />
            </FormField>
          </div>
        )}
      </Loadable>
      {connection &&
        (connection.importedAt === null ? (
          <Alert variant="info">{t('permissions.notImported')}</Alert>
        ) : (
          <Customizations key={connection.id} connection={connection} />
        ))}
    </Page>
  )
}

function Customizations({ connection }: { connection: AdminConnection }) {
  const { t, i18n } = useTranslation()
  const path = `/api/admin/connections/${connection.id}/customization`
  const tables = useApi<CustomizedTable[]>({ method: 'GET', path })
  const [dialog, setDialog] = useState<'import' | 'template' | null>(null)
  const { running, error, run } = useSubmit()
  return (
    <>
      <div className="button-row button-row--top">
        <Button size="sm" variant="secondary" onClick={() => setDialog('template')}>
          {t('customization.template')}
        </Button>
        <Button
          size="sm"
          variant="secondary"
          loading={running}
          onClick={() => void run(() => download(`${path}/export`, `customization-${connection.name}.yaml`))}
        >
          {t('permissions.export')}
        </Button>
        <Button size="sm" variant="secondary" onClick={() => setDialog('import')}>
          {t('permissions.import')}
        </Button>
      </div>
      {error && <ErrorAlert error={error} />}
      <Loadable state={tables}>
        {(list) =>
          list.length === 0 ? (
            <Alert variant="info">{t('customization.empty')}</Alert>
          ) : (
            <table className="list-table" aria-label={t('customization.title')}>
              <thead>
                <tr>
                  <th>{t('tables.name')}</th>
                  <th>{t('customization.label')}</th>
                  <th>{t('customization.columns')}</th>
                </tr>
              </thead>
              <tbody>
                {list.map((entry) => (
                  <tr key={`${entry.schema}/${entry.table}`}>
                    <td className="mono">
                      {entry.schema}.{entry.table}
                    </td>
                    <td>{labelText(entry.label, i18n.language)}</td>
                    <td>{t('groups.count', { n: entry.columns })}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        }
      </Loadable>
      {dialog === 'template' && <TemplateDialog path={path} connection={connection} onClose={() => setDialog(null)} />}
      {dialog === 'import' && (
        <YamlImport<CustomizationPreview>
          path={path}
          title={t('customization.importTitle')}
          intro={t('customization.importIntro')}
          done={t('customization.imported')}
          onClose={() => setDialog(null)}
          onDone={() => {
            setDialog(null)
            tables.reload()
          }}
        >
          {(preview) =>
            preview.changes.length > 0 && (
              <div className="scroll-list">
                <table className="list-table" aria-label={t('yaml.kind')}>
                  <thead>
                    <tr>
                      <th>{t('yaml.kind')}</th>
                      <th>{t('tables.name')}</th>
                      <th>{t('customization.columns')}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {preview.changes.map((change) => (
                      <tr key={change.table}>
                        <td className="nowrap">{t(`yaml.kinds.${change.kind}`)}</td>
                        <td className="mono">{change.table}</td>
                        <td className="mono">{change.columns.join(', ')}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )
          }
        </YamlImport>
      )}
    </>
  )
}

/** ひな形にするテーブルを選ぶ。 */
function TemplateDialog(props: { path: string; connection: AdminConnection; onClose: () => void }) {
  const { t } = useTranslation()
  const tables = useApi<{ schema: string; table: string }[]>({ method: 'GET', path: `${props.path}/tables` })
  const [text, setText] = useState('')
  const [selected, setSelected] = useState(new Set<string>())
  const { running, error, run } = useSubmit()
  const save = async () => {
    const chosen = (tables.data ?? []).filter((entry) => selected.has(`${entry.schema}.${entry.table}`))
    const done = await run(() =>
      download(`${props.path}/template`, `customization-template-${props.connection.name}.yaml`, { tables: chosen }),
    )
    if (done) props.onClose()
  }
  return (
    <Modal
      open
      onClose={props.onClose}
      title={t('customization.templateTitle')}
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <div className="stack">
        <p>{t('customization.templateIntro')}</p>
        {error && <ErrorAlert error={error} />}
        <FormField label={t('permissions.search')}>
          <TextInput value={text} onChange={setText} />
        </FormField>
        <Loadable state={tables}>
          {(list) => (
            <div className="scroll-list stack">
              {list
                .map((entry) => `${entry.schema}.${entry.table}`)
                .filter((name) => name.toLowerCase().includes(text.trim().toLowerCase()))
                .map((name) => (
                  <Checkbox
                    key={name}
                    label={name}
                    checked={selected.has(name)}
                    onChange={(on) =>
                      setSelected((previous) => {
                        const next = new Set(previous)
                        if (on) next.add(name)
                        else next.delete(name)
                        return next
                      })
                    }
                  />
                ))}
            </div>
          )}
        </Loadable>
      </div>
      <div className="button-row">
        <Button variant="secondary" onClick={props.onClose}>
          {t('common.cancel')}
        </Button>
        <Button disabled={selected.size === 0} loading={running} onClick={() => void save()}>
          {t('customization.templateSave', { n: selected.size })}
        </Button>
      </div>
    </Modal>
  )
}
