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
import { Alert } from 'make-you-chic-ui'
import { useTranslation } from 'react-i18next'
import type { PermissionPreview } from '../../api/types'
import { YamlImport } from '../../components/YamlImport'
import { permissionText } from './permissionText'

/** 権限の YAML の取込（PRM-031）。 */
export function PermissionImport(props: { path: string; onDone: () => void; onClose: () => void }) {
  const { t } = useTranslation()
  return (
    <YamlImport<PermissionPreview>
      {...props}
      title={t('permissions.importTitle')}
      intro={t('permissions.importIntro')}
      done={t('permissions.imported')}
    >
      {(preview) => <Changes preview={preview} />}
    </YamlImport>
  )
}

function Changes({ preview }: { preview: PermissionPreview }) {
  const { t } = useTranslation()
  const { added, changed, removed, changes, warningCount, warnings } = preview
  const total = added + changed + removed
  return (
    <>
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
