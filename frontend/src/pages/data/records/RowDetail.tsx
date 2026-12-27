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
import { Button, Modal } from 'make-you-chic-ui'
import { Fragment } from 'react'
import { useTranslation } from 'react-i18next'
import type { ColumnDefinition, Row, RowValues, TableDefinition } from '../../../api/types'
import { useApi } from '../../../api/useApi'
import { Loadable } from '../../../components/Status'
import { isBaseRow, type BaseRow, type CellProblem } from './edits'
import { FieldEditor } from './FieldEditor'
import { useRecordTexts } from './useRecordTable'
import { ValueText } from './ValueText'

export interface RowDetailProps {
  connectionId: string
  definition: TableDefinition
  id: string
  /** 今ある行なら、一覧で読んだ行。追加する行なら undefined */
  row: Row | undefined
  /** 変えた分だけの値 */
  changes: RowValues
  problems: CellProblem[]
  deleted: boolean
  onSet: (column: string, value: string | null, base?: BaseRow) => void
  onUnset: (column: string) => void
  onPick: (column: string, text: string, base?: BaseRow) => void
  /** 参照先から選んだ値の、見出し */
  pickedLabel: (column: string, value: string | null | undefined) => string | undefined
  onClose: () => void
}

/** 1行の詳細（REC-005）。長い値の全文を読み、列の多いテーブルを縦に並べて直せる。 */
export function RowDetail(props: RowDetailProps) {
  const { t } = useTranslation()
  const { definition, id, row } = props
  const { keyText } = useRecordTexts(definition)
  // 一覧の値は途中で切れていることがあるため、全文を読み直す
  const full = useApi<Row>(
    row?.key
      ? {
          method: 'POST',
          path: `/api/connections/${props.connectionId}/records/get`,
          body: { schema: definition.schema, table: definition.name, key: row.key },
        }
      : null,
  )
  return (
    <Modal
      open
      onClose={props.onClose}
      title={row ? t('records.detailTitle', { row: keyText(id) }) : t('records.newRow')}
      size="lg"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      {row?.key ? (
        <Loadable state={full}>{(loaded) => <Fields {...props} row={loaded} />}</Loadable>
      ) : (
        <Fields {...props} />
      )}
      <div className="button-row">
        <Button onClick={props.onClose}>{t('common.close')}</Button>
      </div>
    </Modal>
  )
}

function Fields(props: RowDetailProps) {
  const { t } = useTranslation()
  const { definition, row, changes, problems } = props
  const { timeZone, nameOf, problemOf } = useRecordTexts(definition)
  const restrictionOf = (column: ColumnDefinition) =>
    props.deleted ? 'DELETED' : row ? column.updateRestriction : column.insertRestriction
  return (
    <div className="records-detail">
      {definition.columns.map((column) => {
        const changed = changes[column.name] !== undefined
        const value = changed ? changes[column.name] : row?.values[column.name]
        const restriction = restrictionOf(column)
        const problem = problems.find((entry) => entry.column === column.name)
        const label = nameOf(column)
        return (
          <Fragment key={column.name}>
            <div className="records-detail-name">
              {label}
              {label !== column.name && <div className="mono muted">{column.name}</div>}
              {!row && column.required && restriction === null && (
                <div className="muted">{t('records.requiredMark')}</div>
              )}
            </div>
            <div className={changed && row ? 'records-detail-changed' : undefined}>
              {restriction === null ? (
                <FieldEditor
                  // 取り消しや保存の後に、入力欄を今の値にそろえる
                  key={JSON.stringify(value ?? null)}
                  column={column}
                  value={value}
                  timeZone={timeZone}
                  label={label}
                  onCommit={(next) => props.onSet(column.name, next, row && isBaseRow(row) ? row : undefined)}
                  onPick={(text) => props.onPick(column.name, text, row && isBaseRow(row) ? row : undefined)}
                />
              ) : (
                <div className="records-detail-value">
                  <ValueText column={column} value={value} timeZone={timeZone} />{' '}
                  {restriction !== 'DELETED' && <div className="muted">{t(`records.restrictions.${restriction}`)}</div>}
                </div>
              )}
              {changed && props.pickedLabel(column.name, value) && (
                <div className="muted">{props.pickedLabel(column.name, value)}</div>
              )}
              {!row && changed && (column.hasDefault || column.autoNumber) && (
                <button type="button" className="link-button" onClick={() => props.onUnset(column.name)}>
                  {t('records.useDefault')}
                </button>
              )}
              {problem && (
                <div className="records-detail-problem" role="alert">
                  {problemOf(problem)}
                </div>
              )}
            </div>
          </Fragment>
        )
      })}
    </div>
  )
}
