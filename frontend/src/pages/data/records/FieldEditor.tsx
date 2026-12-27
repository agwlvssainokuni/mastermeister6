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
import './FieldEditor.css'
import type { TFunction } from 'i18next'
import { Button, Select, Textarea, TextInput } from 'make-you-chic-ui'
import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { useTranslation } from 'react-i18next'
import type { ColumnDefinition } from '../../../api/types'
import { labelText } from '../../../components/labels'
import { optionOf } from '../../../components/options'
import { fromInput, inputTypeOf, toInput } from '../../../components/input'

export interface FieldEditorProps {
  column: ColumnDefinition
  value: string | null | undefined
  timeZone: string
  label: string
  /** 一覧のセルの中か。開いたらすぐ入力でき、Enter で確定、Esc でやめる */
  inline?: boolean
  onCommit: (value: string | null) => void
  /** 変えずに終えた */
  onCancel?: () => void
  /** 参照先から選ぶ窓を開く。text は、選ぶ前に打っていた文字 */
  onPick?: ((text: string) => void) | undefined
}

const NULL_CHOICE = '\u0000null'

/** 追加する行で、まだ入れていない欄に薄く出す文字 */
function emptyText(column: ColumnDefinition, t: TFunction): string {
  if (column.autoNumber) return t('records.autoNumber')
  if (column.hasDefault) return t('records.default')
  return column.nullable ? 'NULL' : t('records.choose')
}

/** 列の入力部品（REC-050）。型に合った欄を出し、NULL と空の文字を選び分けられるようにする。 */
export function FieldEditor(props: FieldEditorProps) {
  const { column } = props
  return column.valueType === 'BOOLEAN' || column.widget === 'SELECT' || column.widget === 'RADIO' ? (
    <ChoiceEditor {...props} />
  ) : (
    <TextEditor {...props} />
  )
}

function ChoiceEditor({ column, value, label, inline, onCommit, onCancel }: FieldEditorProps) {
  const { t, i18n } = useTranslation()
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (inline) box.current?.querySelector('select')?.focus()
  }, [inline])
  const options =
    column.options.length > 0
      ? column.options.map((option) => ({
          value: option.value,
          label: labelText(option.label, i18n.language) ?? option.value,
        }))
      : [
          { value: 'true', label: 'true' },
          { value: 'false', label: 'false' },
        ]
  // 選択肢と書き方だけが違う値（1.0 と 1 など）は、その選択肢を選んだ形で出す
  const chosen = value == null ? value : (optionOf(column, value)?.value ?? value)
  const known = chosen == null || options.some((option) => option.value === chosen)
  return (
    <div
      ref={box}
      className="field-editor"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) onCancel?.()
      }}
    >
      <Select
        aria-label={label}
        value={chosen ?? NULL_CHOICE}
        options={[
          ...(column.nullable || value === null || value === undefined
            ? [
                {
                  value: NULL_CHOICE,
                  label: value === undefined ? emptyText(column, t) : column.nullable ? 'NULL' : t('records.choose'),
                },
              ]
            : []),
          // 選択肢に無い値が入っている行でも、今の値を見失わないようにする
          ...(known ? [] : [{ value: chosen, label: chosen }]),
          ...options,
        ]}
        onChange={(next) => {
          if (next === NULL_CHOICE) {
            if (column.nullable) onCommit(null)
          } else onCommit(next)
        }}
        onKeyDown={(event) => {
          if (event.key === 'Escape') onCancel?.()
        }}
      />
    </div>
  )
}

function TextEditor({ column, value, timeZone, label, inline, onCommit, onCancel, onPick }: FieldEditorProps) {
  const { t } = useTranslation()
  const initial = toInput(column, value, timeZone)
  const [text, setText] = useState(initial)
  const box = useRef<HTMLDivElement>(null)
  const done = useRef(false)
  useEffect(() => {
    if (inline) box.current?.querySelector('input')?.focus()
  }, [inline])

  const finish = (action?: () => void) => {
    // Enter で確定した後の、欄から離れたことの知らせで、二重に確定しない
    if (inline && done.current) return
    done.current = true
    action?.()
  }
  /** 触っていない欄は、変えたことにしない。NULL を開いて閉じただけで、空の文字にしないため */
  const commit = () => finish(text === initial ? onCancel : () => onCommit(fromInput(column, text, timeZone)))
  const onKeyDown = (event: KeyboardEvent) => {
    if (event.nativeEvent.isComposing) return
    if (event.key === 'Enter' && inline) {
      event.preventDefault()
      commit()
    }
    if (event.key === 'Escape' && inline) {
      event.stopPropagation()
      finish(onCancel)
    }
  }
  const placeholder =
    value === null ? 'NULL' : value === undefined && !column.required ? emptyText(column, t) : undefined
  const type = inputTypeOf(column, value)
  return (
    <div
      ref={box}
      className="field-editor"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) commit()
      }}
    >
      {column.widget === 'TEXTAREA' && !inline ? (
        <Textarea aria-label={label} rows={4} value={text} placeholder={placeholder} onChange={setText} />
      ) : (
        <TextInput
          aria-label={label}
          type={type}
          step={type === 'text' ? undefined : 1}
          inputMode={column.widget === 'NUMBER' ? 'decimal' : undefined}
          value={text}
          placeholder={placeholder}
          onChange={setText}
          onKeyDown={onKeyDown}
        />
      )}
      {onPick && column.reference && (
        <Button
          type="button"
          size="sm"
          variant="secondary"
          aria-label={t('records.pickTitle', { name: label })}
          onClick={() => finish(() => onPick(text === initial ? '' : text))}
        >
          {t('records.pick')}
        </Button>
      )}
      {column.valueType === 'STRING' && value !== '' && text === '' && (
        <Button type="button" size="sm" variant="ghost" onClick={() => finish(() => onCommit(''))}>
          {t('records.setEmpty')}
        </Button>
      )}
      {column.nullable && value !== null && (
        <Button type="button" size="sm" variant="ghost" onClick={() => finish(() => onCommit(null))}>
          NULL
        </Button>
      )}
    </div>
  )
}
