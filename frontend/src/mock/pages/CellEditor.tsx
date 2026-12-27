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

import { Button, Select, TextInput } from 'make-you-chic-ui'
import { useRef, useState } from 'react'
import type { ColumnDef } from '../data'

const toInput = (column: ColumnDef, value: string | null) =>
  value === null ? '' : column.widget === 'DATETIME' ? value.replace(' ', 'T') : value
const fromInput = (column: ColumnDef, value: string) => {
  if (column.type !== 'STRING' && value === '') return null
  return column.widget === 'DATETIME' ? `${value.replace('T', ' ')}${value.length === 16 ? ':00' : ''}` : value
}

/** 型に合った入力部品。Enter か、ほかへ移ると確定し、Esc でやめる。 */
export function CellEditor(props: {
  column: ColumnDef
  value: string | null
  onCommit: (value: string | null) => void
  onCancel: () => void
}) {
  const { column } = props
  const [text, setText] = useState(() => toInput(column, props.value))
  const done = useRef(false)
  const finish = (action: () => void) => {
    if (done.current) return
    done.current = true
    action()
  }
  const commit = (value: string) => finish(() => props.onCommit(fromInput(column, value)))

  return (
    <div
      className="records-editor"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) commit(text)
      }}
      onKeyDown={(event) => {
        if (event.nativeEvent.isComposing) return
        if (event.key === 'Enter') commit(text)
        if (event.key === 'Escape') finish(props.onCancel)
      }}
    >
      {column.widget === 'SELECT' ? (
        <Select
          autoFocus
          aria-label={column.label}
          options={column.options ?? []}
          value={text}
          onChange={(value) => {
            setText(value)
            commit(value)
          }}
        />
      ) : (
        <TextInput
          autoFocus
          aria-label={column.label}
          type={column.widget === 'DATE' ? 'date' : column.widget === 'DATETIME' ? 'datetime-local' : 'text'}
          inputMode={column.widget === 'NUMBER' ? 'decimal' : undefined}
          step={column.widget === 'DATETIME' ? 1 : undefined}
          value={text}
          onChange={setText}
        />
      )}
      {column.nullable && (
        <Button size="sm" variant="ghost" onClick={() => finish(() => props.onCommit(null))}>
          NULL
        </Button>
      )}
    </div>
  )
}
