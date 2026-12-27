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
import { Alert, Button, Modal } from 'make-you-chic-ui'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import type { ImportResult } from '../../api/types'

const SHOWN = 20

/** 取込の結果。スキーマごとの成否と、増えた・変わった・無くなったものを出す（CON-020）。 */
export function ImportResultDialog(props: { connectionId: number; result: ImportResult; onClose: () => void }) {
  const { t, i18n } = useTranslation()
  const navigate = useNavigate()
  const { schemas, tables, columns, added, changed, removed, removedCustomizations } = props.result
  const failed = schemas.filter((schema) => schema.error !== null)
  const names = (label: string, list: string[]) =>
    list.length > 0 && (
      <section>
        <strong>
          {label} ({list.length})
        </strong>
        <ul className="mono">
          {list.slice(0, SHOWN).map((name) => (
            <li key={name}>{name}</li>
          ))}
        </ul>
        {list.length > SHOWN && <p className="muted">{t('connections.more', { n: list.length - SHOWN })}</p>}
      </section>
    )
  return (
    <Modal open onClose={props.onClose} title={t('connections.importTitle')} closeLabel={t('common.close')}>
      <div className="stack">
        {failed.length > 0 && (
          <Alert variant="warning" title={t('connections.importPartial')}>
            {failed.map((schema) => schema.schema).join(', ')}
          </Alert>
        )}
        <p>
          {t('connections.importDone', {
            tables: tables.toLocaleString(i18n.language),
            columns: columns.toLocaleString(i18n.language),
          })}
        </p>
        {added.length + changed.length + removed.length === 0 && failed.length === 0 && (
          <p>{t('connections.importNoChange')}</p>
        )}
        {names(t('connections.added'), added)}
        {names(t('connections.changed'), changed)}
        {names(t('connections.removed'), removed)}
        {removedCustomizations > 0 && <p>{t('connections.removedCustomizations', { n: removedCustomizations })}</p>}
      </div>
      <div className="button-row">
        <Button variant="secondary" onClick={props.onClose}>
          {t('common.close')}
        </Button>
        <Button onClick={() => void navigate(`/admin/permissions?connection=${props.connectionId}`)}>
          {t('connections.toPermissions')}
        </Button>
      </div>
    </Modal>
  )
}
