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
import { Button, FormField, Modal, TextInput, useToast } from 'make-you-chic-ui'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import type { Group } from '../../api/types'
import { useApi } from '../../api/useApi'
import { useConnections } from '../../app/connections'
import { ConfirmDialog } from '../../components/ConfirmDialog'
import { Page } from '../../components/Page'
import { fieldText } from '../../components/problemText'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'
import { GroupMembers } from './GroupMembers'

type Dialog = { kind: 'name'; group: Group | null } | { kind: 'members' | 'delete'; group: Group }

/** グループの管理（PRM-001）。 */
export function GroupsPage() {
  const { t } = useTranslation()
  const toast = useToast()
  const groups = useApi<Group[]>({ method: 'GET', path: '/api/admin/groups' })
  const available = useConnections().connections
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const close = () => setDialog(null)
  /** 自分の所属が変わることもあるため、使える接続も読み直す */
  const reload = () => {
    groups.reload()
    available.reload()
  }
  const remove = async (group: Group) => {
    await call('DELETE', `/api/admin/groups/${group.id}`)
    toast.show({ message: t('groups.deleted', { name: group.name }), variant: 'success' })
    reload()
  }
  return (
    <Page
      title={t('groups.title')}
      actions={<Button onClick={() => setDialog({ kind: 'name', group: null })}>{t('groups.add')}</Button>}
    >
      <Loadable state={groups}>
        {(list) =>
          list.length === 0 ? (
            <p className="muted">{t('groups.empty')}</p>
          ) : (
            <table className="list-table" aria-label={t('groups.title')}>
              <thead>
                <tr>
                  <th>{t('groups.name')}</th>
                  <th>{t('groups.members')}</th>
                  <th>{t('groups.permissions')}</th>
                  <th aria-label={t('grid.actions')} />
                </tr>
              </thead>
              <tbody>
                {list.map((group) => (
                  <tr key={group.id}>
                    <td>{group.name}</td>
                    <td>{t('groups.people', { n: group.members })}</td>
                    <td>{t('groups.count', { n: group.permissions })}</td>
                    <td>
                      <div className="list-table-actions">
                        <Button size="sm" variant="secondary" onClick={() => setDialog({ kind: 'members', group })}>
                          {t('groups.members')}
                        </Button>
                        <Button size="sm" variant="secondary" onClick={() => setDialog({ kind: 'name', group })}>
                          {t('groups.rename')}
                        </Button>
                        <Button size="sm" variant="ghost" onClick={() => setDialog({ kind: 'delete', group })}>
                          {t('groups.delete')}
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )
        }
      </Loadable>
      {dialog?.kind === 'name' && (
        <NameDialog
          group={dialog.group}
          onClose={close}
          onSaved={(name) => {
            close()
            toast.show({
              message: t(dialog.group === null ? 'groups.created' : 'groups.renamed', { name }),
              variant: 'success',
            })
            groups.reload()
          }}
        />
      )}
      {dialog?.kind === 'members' && <GroupMembers group={dialog.group} onChanged={reload} onClose={close} />}
      {dialog?.kind === 'delete' && (
        <ConfirmDialog
          title={t('groups.deleteTitle', { name: dialog.group.name })}
          confirmLabel={t('groups.delete')}
          onConfirm={() => remove(dialog.group)}
          onClose={close}
        >
          {t('groups.deleteText', { members: dialog.group.members, permissions: dialog.group.permissions })}
        </ConfirmDialog>
      )}
    </Page>
  )
}

function NameDialog(props: { group: Group | null; onSaved: (name: string) => void; onClose: () => void }) {
  const { t } = useTranslation()
  const { group } = props
  const [name, setName] = useState(group?.name ?? '')
  const { running, error, run } = useSubmit()
  const submit = async (event: FormEvent) => {
    event.preventDefault()
    const done = await run(() =>
      group === null
        ? call('POST', '/api/admin/groups', { name })
        : call('PUT', `/api/admin/groups/${group.id}`, { name }),
    )
    if (done) props.onSaved(name.trim())
  }
  return (
    <Modal
      open
      onClose={props.onClose}
      title={t(group === null ? 'groups.addTitle' : 'groups.renameTitle')}
      size="sm"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <form className="stack" noValidate onSubmit={(event) => void submit(event)}>
        {error && error.problem.code !== 'VALIDATION_FAILED' && <ErrorAlert error={error} />}
        <FormField label={t('groups.name')} required error={fieldText(error, 'name', t)}>
          <TextInput value={name} onChange={setName} />
        </FormField>
        <div className="button-row">
          <Button type="button" variant="secondary" onClick={props.onClose}>
            {t('common.cancel')}
          </Button>
          <Button type="submit" loading={running}>
            {t('common.save')}
          </Button>
        </div>
      </form>
    </Modal>
  )
}
