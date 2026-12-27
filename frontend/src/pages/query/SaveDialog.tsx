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
import { Alert, Button, FormField, Modal, RadioGroup, Textarea, TextInput, useToast } from 'make-you-chic-ui'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../../api/client'
import type { QueryParameter, SavedQuery } from '../../api/types'
import { fieldText } from '../../components/problemText'
import { ErrorAlert } from '../../components/Status'
import { useSubmit } from '../../components/useSubmit'

export interface SaveDialogProps {
  connectionId: string
  schema: string
  sql: string
  parameters: QueryParameter[]
  /** 元にした保存クエリ。自分のものなら、上書きもできる */
  origin: SavedQuery | undefined
  onSaved: (id: number) => void
  onClose: () => void
}

/** 名前を付けて保存する（QRY-030）。 */
export function SaveDialog(props: SaveDialogProps) {
  const { t } = useTranslation()
  const toast = useToast()
  const { origin } = props
  const [overwrite, setOverwrite] = useState(origin?.mine === true)
  const [name, setName] = useState(origin?.name ?? '')
  const [description, setDescription] = useState(origin?.description ?? '')
  const [visibility, setVisibility] = useState<SavedQuery['visibility']>(origin?.visibility ?? 'PRIVATE')
  const { running, error, run } = useSubmit()
  const submit = (event: FormEvent) => {
    event.preventDefault()
    void run(async () => {
      const base = `/api/connections/${props.connectionId}/saved-queries`
      const { id, warning } = await call<{ id: number; warning: { token: string } | null }>(
        overwrite && origin ? 'PUT' : 'POST',
        overwrite && origin ? `${base}/${origin.id}` : base,
        {
          name,
          description,
          sql: props.sql,
          visibility,
          schema: props.schema,
          parameters: props.parameters.map((parameter) => ({ ...parameter, value: null, values: null })),
        },
      )
      toast.show(
        warning
          ? {
              message: t('saved.savedWithWarning', { name, token: warning.token }),
              variant: 'warning',
              duration: 10_000,
            }
          : { message: t('saved.savedDone', { name }), variant: 'success' },
      )
      props.onSaved(id)
    })
  }
  return (
    <Modal
      open
      onClose={props.onClose}
      title={t('saved.saveTitle')}
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <form className="stack" noValidate onSubmit={submit}>
        {error && error.problem.code !== 'VALIDATION_FAILED' && <ErrorAlert error={error} />}
        {origin?.mine && (
          <RadioGroup
            name="overwrite"
            legend={t('saved.how')}
            value={overwrite ? 'overwrite' : 'new'}
            onChange={(value) => setOverwrite(value === 'overwrite')}
            options={[
              { value: 'overwrite', label: t('saved.overwrite', { name: origin.name }) },
              { value: 'new', label: t('saved.saveAsNew') },
            ]}
          />
        )}
        <FormField label={t('saved.name')} required error={fieldText(error, 'name', t)}>
          <TextInput value={name} maxLength={100} onChange={setName} />
        </FormField>
        <FormField label={t('saved.description')} error={fieldText(error, 'description', t)}>
          <Textarea rows={2} value={description} onChange={setDescription} />
        </FormField>
        <RadioGroup
          name="visibility"
          legend={t('saved.visibility')}
          value={visibility}
          onChange={(value) => setVisibility(value as SavedQuery['visibility'])}
          options={[
            { value: 'PRIVATE', label: t('saved.visibilities.PRIVATE') },
            { value: 'PUBLIC', label: t('saved.visibilities.PUBLIC') },
          ]}
        />
        {visibility === 'PUBLIC' && <Alert variant="info">{t('saved.publicHelp')}</Alert>}
        <p className="muted">{t('saved.schemaHelp')}</p>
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
