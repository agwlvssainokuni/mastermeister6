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
import './ReferencePicker.css'
import { Badge, Button, FormField, Modal, TextInput } from 'make-you-chic-ui'
import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ColumnDefinition, ReferencePage, RowValues, TableDefinition } from '../../../api/types'
import { useApi } from '../../../api/useApi'
import { labelText } from '../../../components/labels'
import { Loadable } from '../../../components/Status'
import { formatValue, isNumeric } from '../../../components/value'
import { useRecordTexts } from './useRecordTable'

const DELAY = 300

export interface ReferencePickerProps {
  connectionId: string
  definition: TableDefinition
  column: ColumnDefinition
  /** 今の値。同じ行に印を付ける */
  current: RowValues
  /** 変えられない列の今の値。この値と合う行だけを出す */
  fixed: RowValues
  /** 開いたときの、検索の文字 */
  text: string
  /** @param label 選んだ行を見分けるための文字 */
  onPick: (values: RowValues, label: string | undefined) => void
  onClose: () => void
}

/** 参照先の行を検索して、値を選ぶ（REC-031）。 */
export function ReferencePicker(props: ReferencePickerProps) {
  const { t, i18n } = useTranslation()
  const { definition, column, current } = props
  const { timeZone, nameOf } = useRecordTexts(definition)
  const [text, setText] = useState(props.text)
  const [query, setQuery] = useState({ text: props.text, page: 1 })
  // 打ち終わるのを少し待ってから検索する
  useEffect(() => {
    if (text === query.text) return
    const timer = setTimeout(() => setQuery({ text, page: 1 }), DELAY)
    return () => clearTimeout(timer)
  }, [text, query.text])
  const found = useApi<ReferencePage>({
    method: 'POST',
    path: `/api/connections/${props.connectionId}/references/search`,
    body: { schema: definition.schema, table: definition.name, column: column.name, fixed: props.fixed, ...query },
  })
  const { reference } = column

  const pick = (page: ReferencePage, row: (string | null)[]) => {
    const values: RowValues = {}
    page.columns.forEach(({ sets }, index) => {
      if (sets !== null) values[sets] = row[index] ?? null
    })
    const label = row.find((value, index) => page.columns[index]?.sets === null && value !== null && value !== '')
    props.onPick(values, label ?? undefined)
  }

  return (
    <Modal
      open
      onClose={props.onClose}
      title={t('records.pickTitle', { name: nameOf(column) })}
      size="lg"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <div className="stack">
        {reference && (
          <p className="muted">
            {t('records.pickFrom', { name: labelText(reference.label, i18n.language) ?? reference.remarks ?? '' })}{' '}
            <span className="mono">
              {reference.schema}.{reference.table}
            </span>
          </p>
        )}
        <FormField label={t('records.pickSearch')}>
          <TextInput value={text} onChange={setText} />
        </FormField>
        <Loadable state={found}>
          {(page) => (
            <>
              <div className="scroll-list reference-list" aria-busy={found.loading}>
                <table className="list-table" aria-label={t('records.pickList')}>
                  <thead>
                    <tr>
                      <th aria-label={t('grid.actions')} />
                      {page.columns.map((entry) => {
                        const label = labelText(entry.label, i18n.language)
                        return (
                          <th key={entry.name} className={isNumeric(entry.valueType) ? 'reference-number' : undefined}>
                            {label ?? entry.name}
                            {label === undefined && entry.remarks && <span className="muted"> {entry.remarks}</span>}
                          </th>
                        )
                      })}
                    </tr>
                  </thead>
                  <tbody>
                    {page.rows.map((row) => {
                      const mine = page.columns.every(
                        ({ sets }, index) => sets === null || current[sets] === row[index],
                      )
                      const value = row[page.columns.findIndex((entry) => entry.sets === column.name)]
                      return (
                        <tr key={JSON.stringify(row)}>
                          <td className="nowrap">
                            <Button
                              size="sm"
                              variant="secondary"
                              aria-label={t('records.pickRow', { value: value ?? '' })}
                              onClick={() => pick(page, row)}
                            >
                              {t('records.pick')}
                            </Button>{' '}
                            {mine && <Badge variant="secondary">{t('records.current')}</Badge>}
                          </td>
                          {page.columns.map((entry, index) => (
                            <td
                              key={entry.name}
                              className={isNumeric(entry.valueType) ? 'reference-number' : undefined}
                            >
                              {formatValue(row[index] ?? '', entry.valueType, timeZone)}
                            </td>
                          ))}
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
                {page.rows.length === 0 && <p className="muted">{t('records.pickNone')}</p>}
              </div>
              {(page.page > 1 || page.hasNext) && (
                <div className="button-row button-row--top">
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={page.page === 1 || found.loading}
                    onClick={() => setQuery({ ...query, page: page.page - 1 })}
                  >
                    {t('records.previous')}
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={!page.hasNext || found.loading}
                    onClick={() => setQuery({ ...query, page: page.page + 1 })}
                  >
                    {t('records.next')}
                  </Button>
                </div>
              )}
            </>
          )}
        </Loadable>
      </div>
    </Modal>
  )
}
