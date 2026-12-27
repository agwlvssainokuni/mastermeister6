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
import './GroupMembers.css'
import { Button, Checkbox, FormField, Modal, TextInput, useToast } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import type { Group, GroupMember, PermissionSubject } from '../../api/types'
import { useApi } from '../../api/useApi'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'

const SHOWN = 50

/** グループに利用者を入れる・外す。左に今の利用者、右に入れられる利用者を並べる。 */
export function GroupMembers(props: { group: Group; onChanged: () => void; onClose: () => void }) {
  const { t } = useTranslation()
  const toast = useToast()
  const path = `/api/admin/groups/${props.group.id}/members`
  const members = useApi<GroupMember[]>({ method: 'GET', path })
  const subjects = useApi<PermissionSubject[]>({ method: 'GET', path: '/api/admin/permission-subjects' })
  const [text, setText] = useState('')
  const [selected, setSelected] = useState(new Set<number>())
  const { running, error, run } = useSubmit()

  const changed = (message: string) => {
    toast.show({ message, variant: 'success' })
    members.reload()
    props.onChanged()
  }
  const remove = (member: GroupMember) =>
    void run(async () => {
      await call('DELETE', `${path}/${member.id}`)
      changed(t('groups.removed', { name: member.displayName }))
    })
  const add = () =>
    void run(async () => {
      await call('POST', path, { userIds: [...selected] })
      setSelected(new Set())
      changed(t('groups.added', { n: selected.size }))
    })

  const joined = new Set(members.latest?.map((member) => member.id))
  const keyword = text.trim().toLowerCase()
  const candidates = (subjects.data ?? []).filter(
    (subject) =>
      subject.type === 'USER' &&
      !joined.has(subject.id) &&
      `${subject.name} ${subject.email}`.toLowerCase().includes(keyword),
  )
  return (
    <Modal
      open
      onClose={props.onClose}
      title={t('groups.membersOf', { name: props.group.name })}
      size="lg"
      closeLabel={t('common.close')}
    >
      <div className="stack">
        {error && <ErrorAlert error={error} />}
        <div className="group-members">
          <section>
            <h3>{t('groups.members')}</h3>
            <Loadable state={members}>
              {(list) =>
                list.length === 0 ? (
                  <p className="muted">{t('groups.noMembers')}</p>
                ) : (
                  <ul className="group-members-list">
                    {list.map((member) => (
                      <li key={member.id}>
                        <span className="group-members-name">
                          {member.displayName} <span className="muted">{member.email}</span>
                        </span>
                        <Button size="sm" variant="ghost" disabled={running} onClick={() => remove(member)}>
                          {t('groups.remove')}
                        </Button>
                      </li>
                    ))}
                  </ul>
                )
              }
            </Loadable>
          </section>
          <section>
            <h3>{t('groups.addMembers')}</h3>
            <FormField label={t('groups.search')}>
              <TextInput value={text} onChange={setText} />
            </FormField>
            <Loadable state={subjects}>
              {() => (
                <ul className="group-members-list">
                  {candidates.slice(0, SHOWN).map((candidate) => (
                    <li key={candidate.id}>
                      <Checkbox
                        label={`${candidate.name} <${candidate.email}>`}
                        checked={selected.has(candidate.id)}
                        onChange={(on) =>
                          setSelected((previous) => {
                            const next = new Set(previous)
                            if (on) next.add(candidate.id)
                            else next.delete(candidate.id)
                            return next
                          })
                        }
                      />
                    </li>
                  ))}
                </ul>
              )}
            </Loadable>
            {candidates.length === 0 && subjects.data && <p className="muted">{t('groups.noCandidates')}</p>}
            {candidates.length > SHOWN && <p className="muted">{t('groups.more', { n: candidates.length - SHOWN })}</p>}
            <div className="button-row">
              <Button size="sm" disabled={selected.size === 0} loading={running} onClick={add}>
                {t('groups.addSelected', { n: selected.size })}
              </Button>
            </div>
          </section>
        </div>
      </div>
    </Modal>
  )
}
