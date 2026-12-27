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
import './FilterPanel.css'
import { Button, Icon, Select, TextInput } from 'make-you-chic-ui'
import { useState, type FormEvent, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiError } from '../../../api/problem'
import type { ColumnDefinition } from '../../../api/types'
import { labelText } from '../../../components/labels'
import { optionOf } from '../../../components/options'
import { fieldText } from '../../../components/problemText'
import { formatValue } from '../../../components/value'
import { operatorsOf, valueCount, type Operator } from '../../../components/operators'
import { isComplete, type Condition, type Filter } from './filter'
import { fromInput, inputTypeOf, toInput } from '../../../components/input'

export interface FilterPanelProps {
  columns: ColumnDefinition[]
  /** 今使っている絞り込み */
  filter: Filter
  timeZone: string
  /** 今の絞り込みで問い合わせたときの誤り */
  error: ApiError | undefined
  onApply: (filter: Filter) => void
}

interface Draft extends Condition {
  id: number
}

/** 絞り込み（REC-010〜012）。ボタンを押したときだけ、使う条件を替える。 */
export function FilterPanel({ columns, filter, timeZone, error, onApply }: FilterPanelProps) {
  const { t, i18n } = useTranslation()
  const [drafts, setDrafts] = useState<Draft[]>(() =>
    filter.conditions.map((condition, index) => ({ ...condition, id: index })),
  )
  const [nextId, setNextId] = useState(filter.conditions.length)
  const [where, setWhere] = useState(filter.where)
  const [orderBy, setOrderBy] = useState(filter.orderBy)
  const [handwriting, setHandwriting] = useState(filter.where !== '' || filter.orderBy !== '')
  const nameOf = (name: string) => {
    const column = columns.find((entry) => entry.name === name)
    return labelText(column?.label, i18n.language) ?? name
  }

  const add = () => {
    const [first] = columns
    if (!first) return
    const operator = operatorsOf(first)[0] ?? 'IS_NULL'
    setDrafts((previous) => [...previous, { id: nextId, column: first.name, operator, values: [] }])
    setNextId(nextId + 1)
  }
  const submit = (event: FormEvent) => {
    event.preventDefault()
    const conditions = drafts.filter(isComplete).map(({ column, operator, values }) => ({
      column,
      operator,
      values: values.filter((value) => value !== '').slice(0, valueCount(operator) ?? undefined),
    }))
    onApply({ ...filter, conditions, where, orderBy })
  }
  const rejected = error?.problem.code === 'SQL_REJECTED' || error?.problem.code === 'SQL_FAILED'

  return (
    <form className="filter-panel" aria-label={t('filter.title')} onSubmit={submit}>
      {drafts.map((draft, index) => (
        <ConditionRow
          key={draft.id}
          first={index === 0}
          columns={columns}
          condition={draft}
          timeZone={timeZone}
          onChange={(change) =>
            setDrafts((previous) => previous.map((entry) => (entry.id === draft.id ? { ...entry, ...change } : entry)))
          }
          onRemove={() => setDrafts((previous) => previous.filter((entry) => entry.id !== draft.id))}
        />
      ))}
      {handwriting && (
        <>
          <div className="filter-panel-raw">
            <span>{t('filter.where')}</span>
            <TextInput
              aria-label={t('filter.where')}
              className="mono"
              placeholder={t('filter.wherePlaceholder')}
              value={where}
              onChange={setWhere}
            />
          </div>
          <div className="filter-panel-raw">
            <span>{t('filter.orderBy')}</span>
            <TextInput
              aria-label={t('filter.orderBy')}
              className="mono"
              placeholder={t('filter.orderByPlaceholder')}
              value={orderBy}
              onChange={setOrderBy}
            />
            {rejected && (
              <span className="filter-panel-error" role="alert">
                {error.problem.detail}
                {error.problem.token && ` (${error.problem.token})`}
              </span>
            )}
          </div>
        </>
      )}
      <div className="filter-panel-buttons">
        <Button type="button" variant="secondary" size="sm" onClick={add}>
          {t('filter.add')}
        </Button>
        {!handwriting && (
          <Button type="button" variant="ghost" size="sm" onClick={() => setHandwriting(true)}>
            {t('filter.handwrite')}
          </Button>
        )}
        <Button type="submit" size="sm">
          {t('filter.apply')}
        </Button>
      </div>
      <Used filter={filter} columns={columns} timeZone={timeZone} nameOf={nameOf} error={error} onApply={onApply} />
    </form>
  )
}

interface UsedProps extends FilterPanelProps {
  nameOf: (column: string) => string
}

/** 今使っている条件。1つずつ外せる。 */
function Used({ filter, columns, timeZone, nameOf, error, onApply }: UsedProps) {
  const { t, i18n } = useTranslation()
  const { conditions, where, orderBy } = filter
  if (conditions.length === 0 && where === '' && orderBy === '') return null
  const valueText = (condition: Condition) => {
    const column = columns.find((entry) => entry.name === condition.column)
    return condition.values
      .map((value) => {
        const option = column && optionOf(column, value)
        return (
          labelText(option?.label, i18n.language) ?? (column ? formatValue(value, column.valueType, timeZone) : value)
        )
      })
      .join(condition.operator === 'BETWEEN' ? ' – ' : ', ')
  }
  const chip = (key: string, name: string, text: ReactNode, rest: Filter) => (
    <span key={key} className="filter-chip">
      <span className="filter-chip-text">{text}</span>
      <button type="button" aria-label={t('filter.remove', { name })} onClick={() => onApply(rest)}>
        <Icon name="close" size={12} />
      </button>
    </span>
  )
  return (
    <div className="filter-panel-used">
      <span className="muted">{t('filter.used')}</span>
      {conditions.map((condition, index) => {
        const name = nameOf(condition.column)
        const problem = (['column', 'operator', 'values'] as const)
          .map((field) => fieldText(error, `conditions[${index}].${field}`, t))
          .find((text) => text !== undefined)
        return chip(
          `${index}/${condition.column}`,
          name,
          <>
            {name} {t(`filter.operators.${condition.operator}`)} {valueText(condition)}
            {problem && <strong> – {problem}</strong>}
          </>,
          { ...filter, conditions: conditions.filter((_, position) => position !== index) },
        )
      })}
      {where !== '' &&
        chip('where', t('filter.where'), <span className="mono">{where}</span>, { ...filter, where: '' })}
      {orderBy !== '' &&
        chip('orderBy', t('filter.orderBy'), <span className="mono">ORDER BY {orderBy}</span>, {
          ...filter,
          orderBy: '',
        })}
    </div>
  )
}

interface ConditionRowProps {
  first: boolean
  columns: ColumnDefinition[]
  condition: Condition
  timeZone: string
  onChange: (change: Partial<Condition>) => void
  onRemove: () => void
}

function ConditionRow({ first, columns, condition, timeZone, onChange, onRemove }: ConditionRowProps) {
  const { t, i18n } = useTranslation()
  const column = columns.find((entry) => entry.name === condition.column)
  if (!column) return null
  const count = valueCount(condition.operator)
  const setValue = (index: number, value: string) => {
    const values = [...condition.values]
    while (values.length <= index) values.push('')
    values[index] = value
    onChange({ values })
  }
  return (
    <div className="filter-panel-row">
      <span>{first ? t('filter.condition') : t('filter.and')}</span>
      <Select
        aria-label={t('filter.column')}
        value={condition.column}
        options={columns.map((entry) => ({
          value: entry.name,
          label: labelText(entry.label, i18n.language) ?? entry.name,
        }))}
        onChange={(name) => {
          const next = columns.find((entry) => entry.name === name)
          onChange({ column: name, operator: (next && operatorsOf(next)[0]) ?? 'IS_NULL', values: [] })
        }}
      />
      <Select
        aria-label={t('filter.operator')}
        value={condition.operator}
        options={operatorsOf(column).map((operator) => ({ value: operator, label: t(`filter.operators.${operator}`) }))}
        onChange={(operator) => onChange({ operator: operator as Operator })}
      />
      <div className="filter-panel-values">
        {count === null ? (
          <TextInput
            aria-label={t('filter.value')}
            placeholder={t('filter.inPlaceholder')}
            value={condition.values.join(', ')}
            onChange={(text) => onChange({ values: text.split(/, ?/) })}
          />
        ) : (
          Array.from({ length: count }, (_, index) => (
            <ConditionValue
              key={index}
              column={column}
              label={count === 1 ? t('filter.value') : t(index === 0 ? 'filter.from' : 'filter.to')}
              value={condition.values[index] ?? ''}
              timeZone={timeZone}
              onChange={(value) => setValue(index, value)}
            />
          ))
        )}
      </div>
      <Button type="button" variant="ghost" size="sm" aria-label={t('filter.removeRow')} onClick={onRemove}>
        <Icon name="close" size={16} />
      </Button>
    </div>
  )
}

function ConditionValue(props: {
  column: ColumnDefinition
  label: string
  value: string
  timeZone: string
  onChange: (value: string) => void
}) {
  const { t, i18n } = useTranslation()
  const { column, label, value, timeZone, onChange } = props
  if (column.options.length > 0 || column.valueType === 'BOOLEAN') {
    const options =
      column.options.length > 0 ? column.options : ['true', 'false'].map((name) => ({ value: name, label: null }))
    return (
      <Select
        aria-label={label}
        value={value}
        options={[
          { value: '', label: t('records.choose') },
          ...options.map((option) => ({
            value: option.value,
            label: labelText(option.label, i18n.language) ?? option.value,
          })),
        ]}
        onChange={onChange}
      />
    )
  }
  return (
    <TextInput
      aria-label={label}
      type={inputTypeOf(column, value)}
      step={column.widget === 'TIME' || column.widget === 'DATETIME' ? 1 : undefined}
      value={toInput(column, value, timeZone)}
      onChange={(text) => onChange(fromInput(column, text, timeZone) ?? '')}
    />
  )
}
