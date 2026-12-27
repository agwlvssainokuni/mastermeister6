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
import { Checkbox, Select, Textarea, TextInput } from 'make-you-chic-ui'
import { Fragment } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiError } from '../../api/problem'
import type { Inspection, ValueType } from '../../api/types'
import { inputColumn, inputTypeOf } from '../../components/input'
import { fieldText } from '../../components/problemText'
import { draftOf, PARAMETER_TYPES, type Drafts, type ParameterDraft } from './parameters'

export interface ParameterFieldsProps {
  found: Inspection['parameters']
  drafts: Drafts
  error: ApiError | undefined
  onChange: (drafts: Drafts) => void
}

/** SQL の中のパラメータの、型と値の欄（QRY-006） */
export function ParameterFields({ found, drafts, error, onChange }: ParameterFieldsProps) {
  const { t } = useTranslation()
  return (
    <div className="query-params">
      {found.map((parameter) => {
        const { name } = parameter
        const draft = draftOf(drafts, parameter)
        const update = (patch: Partial<ParameterDraft>) => onChange({ ...drafts, [name]: { ...draft, ...patch } })
        const problem = fieldText(error, `parameters.${name}`, t)
        const label = t('query.valueOf', { name })
        const type = inputTypeOf(inputColumn(draft.type), draft.text)
        return (
          <Fragment key={name}>
            <span className="mono">:{name}</span>
            <Select
              aria-label={t('query.typeOf', { name })}
              value={draft.type}
              options={PARAMETER_TYPES.map((value) => ({ value, label: t(`query.types.${value}`) }))}
              onChange={(value) => update({ type: value as ValueType, text: '', chosen: true })}
            />
            <Checkbox
              label={t('query.multiple')}
              checked={draft.multiple}
              onChange={(multiple) => update({ multiple, isNull: false, chosen: true })}
            />
            {draft.multiple ? (
              <Textarea
                aria-label={label}
                rows={3}
                placeholder={t('query.onePerLine')}
                value={draft.text}
                onChange={(text) => update({ text })}
              />
            ) : draft.type === 'BOOLEAN' ? (
              <Select
                aria-label={label}
                value={draft.text}
                disabled={draft.isNull}
                options={[
                  { value: '', label: t('records.choose') },
                  ...['true', 'false'].map((value) => ({ value, label: value })),
                ]}
                onChange={(text) => update({ text })}
              />
            ) : (
              <TextInput
                aria-label={label}
                type={type}
                step={type === 'time' || type === 'datetime-local' ? 1 : undefined}
                value={draft.text}
                disabled={draft.isNull}
                onChange={(text) => update({ text })}
              />
            )}
            {draft.multiple ? (
              <span />
            ) : (
              <Checkbox label="NULL" checked={draft.isNull} onChange={(isNull) => update({ isNull })} />
            )}
            {problem && (
              <span className="query-params-problem" role="alert">
                {problem}
              </span>
            )}
          </Fragment>
        )
      })}
    </div>
  )
}
