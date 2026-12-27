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
import { Checkbox, Select, TextInput } from 'make-you-chic-ui'
import { useTranslation } from 'react-i18next'
import type { Aggregate, Operand, QueryCondition, Term, ValueType } from '../../api/types'
import { fromInput, inputColumn, inputTypeOf, toInput } from '../../components/input'
import { valueCount, type Operator } from '../../components/operators'
import { operatorsFor, withOperator } from './builder'
import { parseRef, refKey } from './names'
import { Cell } from './Rows'

const AGGREGATES: Aggregate[] = ['COUNT', 'SUM', 'AVG', 'MIN', 'MAX']

export interface TermFieldsProps {
  term: Term
  options: { value: string; label: string }[]
  /** 集計を選べるか。only なら、必ず集計にする */
  aggregate: 'none' | 'any' | 'only'
  onChange: (term: Term) => void
}

/** 列か、列の集計を選ぶ欄 */
export function TermFields({ term, options, aggregate, onChange }: TermFieldsProps) {
  const { t } = useTranslation()
  const counting = term.function === 'COUNT'
  return (
    <>
      {aggregate !== 'none' && (
        <Cell size="fn">
          <Select
            aria-label={t('query.aggregate')}
            value={term.function ?? ''}
            options={[
              ...(aggregate === 'any' ? [{ value: '', label: t('query.plain') }] : []),
              ...AGGREGATES.map((name) => ({ value: name, label: t(`query.aggregates.${name}`) })),
            ]}
            onChange={(name) => {
              const next = name === '' ? null : (name as Aggregate)
              const first = parseRef(options[0]?.value ?? '')
              onChange({
                function: next,
                distinct: next !== null && term.distinct,
                // 件数は、まず「すべての行」を数える。ほかの集計では選べない
                column: next === 'COUNT' ? null : (term.column ?? first),
              })
            }}
          />
        </Cell>
      )}
      <Cell>
        <Select
          aria-label={t('query.column')}
          value={refKey(term.column)}
          options={[...(counting ? [{ value: '', label: t('query.allRows') }] : []), ...options]}
          onChange={(key) => {
            const column = parseRef(key)
            onChange({ ...term, column, distinct: column !== null && term.distinct })
          }}
        />
      </Cell>
      {counting && term.column !== null && (
        <Checkbox
          label={t('query.distinctValues')}
          checked={term.distinct}
          onChange={(distinct) => onChange({ ...term, distinct })}
        />
      )}
    </>
  )
}

export interface ConditionFieldsProps {
  condition: QueryCondition
  options: { value: string; label: string }[]
  aggregated: boolean
  typeOf: (term: Term) => ValueType | undefined
  timeZone: string
  onChange: (condition: QueryCondition) => void
}

/** 条件1つ。値は、決まった値か、実行のときに入れるパラメータ */
export function ConditionFields(props: ConditionFieldsProps) {
  const { t } = useTranslation()
  const { condition, typeOf, onChange } = props
  const type = typeOf(condition.term)
  const operators = operatorsFor(type)
  const count = valueCount(condition.operator)
  const setValue = (index: number, value: Operand) =>
    onChange({ ...condition, values: condition.values.map((entry, at) => (at === index ? value : entry)) })
  return (
    <>
      <TermFields
        term={condition.term}
        options={props.options}
        aggregate={props.aggregated ? 'only' : 'none'}
        onChange={(term) => {
          const same = typeOf(term) === type
          const operator = operatorsFor(typeOf(term)).includes(condition.operator)
            ? condition.operator
            : (operatorsFor(typeOf(term))[0] ?? 'IS_NULL')
          onChange(withOperator({ ...condition, term }, operator, same))
        }}
      />
      <Cell size="operator">
        <Select
          aria-label={t('filter.operator')}
          value={condition.operator}
          options={operators.map((operator) => ({ value: operator, label: t(`filter.operators.${operator}`) }))}
          onChange={(operator) => onChange(withOperator(condition, operator as Operator, true))}
        />
      </Cell>
      {condition.values.map((value, index) => (
        <OperandFields
          // 値には番号が無いが、足すのも外すのも最後だけなので、位置で見分けられる
          // oxlint-disable-next-line react/no-array-index-key
          key={index}
          value={value}
          type={type}
          label={count === 2 ? t(index === 0 ? 'filter.from' : 'filter.to') : t('filter.value')}
          timeZone={props.timeZone}
          onChange={(next) => setValue(index, next)}
        />
      ))}
      {count === null && (
        <span className="nowrap">
          <button
            type="button"
            className="link-button"
            onClick={() => onChange({ ...condition, values: [...condition.values, { parameter: false, text: '' }] })}
          >
            {t('query.addValue')}
          </button>
          {condition.values.length > 1 && (
            <>
              {' '}
              <button
                type="button"
                className="link-button"
                onClick={() => onChange({ ...condition, values: condition.values.slice(0, -1) })}
              >
                {t('query.removeValue')}
              </button>
            </>
          )}
        </span>
      )}
    </>
  )
}

function OperandFields(props: {
  value: Operand
  type: ValueType | undefined
  label: string
  timeZone: string
  onChange: (value: Operand) => void
}) {
  const { t } = useTranslation()
  const { value, type = 'STRING', label, timeZone, onChange } = props
  const column = inputColumn(type)
  return (
    <>
      <Cell size="kind">
        <Select
          aria-label={t('query.valueKind')}
          value={value.parameter ? 'parameter' : 'value'}
          options={[
            { value: 'value', label: t('query.fixedValue') },
            { value: 'parameter', label: t('query.askedValue') },
          ]}
          onChange={(kind) => onChange({ parameter: kind === 'parameter', text: '' })}
        />
      </Cell>
      <Cell>
        {value.parameter ? (
          <TextInput
            aria-label={t('query.parameterName')}
            placeholder={t('query.parameterName')}
            value={value.text}
            onChange={(text) => onChange({ parameter: true, text })}
          />
        ) : type === 'BOOLEAN' ? (
          <Select
            aria-label={label}
            value={value.text}
            options={[
              { value: '', label: t('records.choose') },
              ...['true', 'false'].map((v) => ({ value: v, label: v })),
            ]}
            onChange={(text) => onChange({ parameter: false, text })}
          />
        ) : (
          <TextInput
            aria-label={label}
            placeholder={label}
            type={inputTypeOf(column, value.text)}
            step={type === 'TIME' || type === 'DATETIME' || type === 'DATETIME_TZ' ? 1 : undefined}
            value={toInput(column, value.text, timeZone)}
            onChange={(text) => onChange({ parameter: false, text: fromInput(column, text, timeZone) ?? '' })}
          />
        )}
      </Cell>
    </>
  )
}
