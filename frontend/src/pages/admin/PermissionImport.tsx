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
import { Alert, Button, Modal, useToast } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import type { PermissionPreview } from '../../api/types'
import { FileField } from '../../components/FileField'
import { LocatedErrors } from '../../components/LocatedErrors'
import { ErrorAlert } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'
import { permissionText } from './permissionText'

const form = (file: File) => {
  const data = new FormData()
  data.append('file', file)
  return data
}

export interface PermissionImportProps {
  path: string
  onDone: () => void
  onClose: () => void
}

/** 権限の YAML の取込（PRM-031）。ファイルを選ぶ → 調べる → 変わるところを見る → 置き換える、の順に進める。 */
export function PermissionImport({ path, onDone, onClose }: PermissionImportProps) {
  const { t } = useTranslation()
  const toast = useToast()
  const [file, setFile] = useState<File | null>(null)
  const [preview, setPreview] = useState<PermissionPreview | null>(null)
  const { running, error, run } = useSubmit()
  const errors = error?.problem.errors

  const check = (chosen: File) =>
    void run(async () => setPreview(await call<PermissionPreview>('POST', `${path}/import/preview`, form(chosen))))
  const apply = (chosen: File, { revision }: PermissionPreview) =>
    void run(async () => {
      await call('POST', `${path}/import?${new URLSearchParams({ revision })}`, form(chosen))
      toast.show({ message: t('yaml.done'), variant: 'success' })
      onDone()
    })

  return (
    <Modal
      open
      onClose={onClose}
      title={t('yaml.title')}
      size="lg"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <div className="stack">
        {errors ? <LocatedErrors errors={errors} /> : error && <ErrorAlert error={error} />}
        {preview === null ? (
          <>
            <p>{t('yaml.intro')}</p>
            <FileField label={t('yaml.file')} accept=".yaml,.yml" onChange={setFile} />
          </>
        ) : (
          <PreviewView preview={preview} />
        )}
      </div>
      <div className="button-row">
        {preview !== null && (
          <Button
            variant="ghost"
            className="button-row-start"
            disabled={running}
            onClick={() => {
              setPreview(null)
              setFile(null)
            }}
          >
            {t('yaml.other')}
          </Button>
        )}
        <Button variant="secondary" onClick={onClose}>
          {t('common.cancel')}
        </Button>
        {preview === null ? (
          <Button disabled={file === null} loading={running} onClick={() => file && check(file)}>
            {t('yaml.check')}
          </Button>
        ) : (
          <Button
            variant="danger"
            disabled={preview.added + preview.changed + preview.removed === 0}
            loading={running}
            onClick={() => file && apply(file, preview)}
          >
            {t('yaml.apply')}
          </Button>
        )}
      </div>
    </Modal>
  )
}

function PreviewView({ preview }: { preview: PermissionPreview }) {
  const { t } = useTranslation()
  const { added, changed, removed, unchanged, changes, warningCount, warnings } = preview
  const total = added + changed + removed
  return (
    <>
      <p>{total === 0 ? t('yaml.noChange') : t('yaml.summary', { added, changed, removed, unchanged })}</p>
      {warningCount > 0 && (
        <Alert variant="warning" title={t('yaml.warningTitle', { n: warningCount })}>
          {t('yaml.warningText')}
          <div className="mono">
            {warnings
              .slice(0, 10)
              .map((warning) => warning.scope)
              .join(', ')}
            {warningCount > 10 && ` ${t('connections.more', { n: warningCount - 10 })}`}
          </div>
        </Alert>
      )}
      {total > 0 && (
        <div className="scroll-list">
          <table className="list-table" aria-label={t('yaml.kind')}>
            <thead>
              <tr>
                <th>{t('yaml.kind')}</th>
                <th>{t('yaml.subject')}</th>
                <th>{t('yaml.target')}</th>
                <th>{t('yaml.before')}</th>
                <th>{t('yaml.after')}</th>
              </tr>
            </thead>
            <tbody>
              {changes.map((change) => (
                <tr key={`${change.subjectType}/${change.subject}/${change.scope}`}>
                  <td className="nowrap">{t(`yaml.kinds.${change.kind}`)}</td>
                  <td className="nowrap">
                    {t('permissions.subjectLabel', {
                      kind: t(change.subjectType === 'USER' ? 'permissions.user' : 'permissions.group'),
                      name: change.subject,
                    })}
                  </td>
                  <td className="mono">{change.scope}</td>
                  <td>{permissionText(change.before, t)}</td>
                  <td>{permissionText(change.after, t)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {total > changes.length && <p className="muted">{t('connections.more', { n: total - changes.length })}</p>}
    </>
  )
}
