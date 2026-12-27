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
import { Alert, Button, Checkbox, Select, Tabs, TextInput } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiError } from '../../api/problem'
import type { BuilderTable, ColumnRef, JoinKind, QueryCondition, QuerySource, Term } from '../../api/types'
import { reasonText } from '../../components/problemText'
import {
  addTable,
  aliasProblem,
  changeTable,
  firstWithoutJoin,
  keyed,
  missingGroups,
  operatorsFor,
  removeTable,
  renameAlias,
  sameRef,
  typeOf,
  withOperator,
  type Builder,
  type Keyed,
} from './builder'
import { columnOptions, parseRef, refKey, tableText } from './names'
import { Cell, Rows } from './Rows'
import { ConditionFields, TermFields } from './TermFields'

const JOINS: JoinKind[] = ['INNER', 'LEFT', 'RIGHT']

const countLabel = (label: string, count: number) => (count === 0 ? label : `${label} (${count})`)

export interface BuilderPanelProps {
  builder: Builder
  catalog: BuilderTable[]
  /** 足りないところと誤り */
  error: ApiError | undefined
  timeZone: string
  onChange: (builder: Builder) => void
}

/** SQL を組み立てる画面（QRY-020）。 */
export function BuilderPanel({ builder, catalog, error, timeZone, onChange }: BuilderPanelProps) {
  const { t, i18n } = useTranslation()
  const options = columnOptions(builder, catalog, i18n.language)
  const first = parseRef(options[0]?.value ?? '')
  const plain: Term = { function: null, distinct: false, column: first }
  const missing = missingGroups(builder)
  const unavailable = catalog.filter((table) => !table.available)
  const typeOfTerm = (term: Term) => typeOf(term, builder, catalog)
  /** 名前の付いた項目の、番号の行の誤り */
  const problemsOf = (list: string) => (index: number) => [
    ...new Set(
      (error?.problem.fieldErrors ?? [])
        .filter(({ field }) => field.startsWith(`${list}[${index}]`))
        .map(({ reason }) => reasonText(reason, t)),
    ),
  ]
  const newCondition = (aggregated: boolean): Keyed<QueryCondition> => {
    const term: Term = aggregated ? { function: 'COUNT', distinct: false, column: null } : plain
    const operator = aggregated ? 'GE' : (operatorsFor(typeOfTerm(term))[0] ?? 'IS_NULL')
    return keyed(withOperator({ term, operator, values: [] }, operator, false))
  }

  const conditions = (name: 'where' | 'having') => (
    <Rows<QueryCondition>
      items={builder[name]}
      onChange={(items) => onChange({ ...builder, [name]: items })}
      problemsOf={problemsOf(name)}
      addLabel={t('query.addCondition')}
      onAdd={() => onChange({ ...builder, [name]: [...builder[name], newCondition(name === 'having')] })}
      empty={t(name === 'where' ? 'query.noWhere' : 'query.noHaving')}
      extra={<span className="muted">{t(name === 'where' ? 'query.whereHelp' : 'query.havingHelp')}</span>}
      render={(condition, _, update) => (
        <ConditionFields
          condition={condition}
          options={options}
          aggregated={name === 'having'}
          typeOf={typeOfTerm}
          timeZone={timeZone}
          onChange={update}
        />
      )}
    />
  )

  const items = [
    {
      label: countLabel(t('query.tables'), builder.tables.length),
      content: (
        <Rows<QuerySource>
          items={builder.tables}
          onChange={(tables) => onChange({ ...builder, tables: firstWithoutJoin(tables) })}
          onRemove={(id) => onChange(removeTable(builder, id))}
          problemsOf={problemsOf('tables')}
          addLabel={t(builder.tables.length === 0 ? 'query.chooseTable' : 'query.addTable')}
          onAdd={() => onChange(addTable(builder, catalog))}
          empty={t('query.noTable')}
          extra={
            unavailable.length > 0 && (
              <span className="muted">
                {t('query.unavailable', {
                  names: unavailable.map((table) => tableText(table, i18n.language)).join(', '),
                })}
              </span>
            )
          }
          render={(source, index, update) => (
            <>
              {source.join === null ? (
                <span className="query-item-caption">{t('query.firstTable')}</span>
              ) : (
                <Cell size="fn">
                  <Select
                    aria-label={t('query.join')}
                    value={source.join}
                    options={JOINS.map((kind) => ({ value: kind, label: t(`query.joins.${kind}`) }))}
                    onChange={(join) => update({ join: join as JoinKind })}
                  />
                </Cell>
              )}
              <Cell>
                <Select
                  aria-label={t('query.table')}
                  value={source.table}
                  options={catalog
                    .filter((table) => table.available)
                    .map((table) => ({ value: table.name, label: tableText(table, i18n.language) }))}
                  onChange={(table) => onChange(changeTable(builder, catalog, source.id, table))}
                />
              </Cell>
              <AliasField
                key={source.alias}
                builder={builder}
                source={source}
                onChange={(alias) => onChange(renameAlias(builder, source.id, alias))}
              />
              {source.join !== null && (
                <OnFields
                  source={source}
                  options={columnOptions(
                    { ...builder, tables: builder.tables.slice(0, index + 1) },
                    catalog,
                    i18n.language,
                  )}
                  all={options}
                  onChange={(on) => update({ on })}
                />
              )}
            </>
          )}
        />
      ),
    },
    {
      label: countLabel(t('query.columns'), builder.columns.length),
      content: (
        <Rows
          items={builder.columns}
          onChange={(columns) => onChange({ ...builder, columns })}
          problemsOf={problemsOf('columns')}
          addLabel={t('query.addColumn')}
          onAdd={() => onChange({ ...builder, columns: [...builder.columns, keyed({ term: plain, label: null })] })}
          empty={t('query.noColumn')}
          extra={
            <>
              {builder.tables.map((source) => (
                <Button
                  key={source.id}
                  size="sm"
                  variant="ghost"
                  onClick={() => onChange(addAllColumns(builder, catalog, source))}
                >
                  {t('query.addAll', { name: source.alias })}
                </Button>
              ))}
              <Checkbox
                label={t('query.distinctRows')}
                checked={builder.distinct}
                onChange={(distinct) => onChange({ ...builder, distinct })}
              />
            </>
          }
          render={(item, _, update) => (
            <>
              <TermFields term={item.term} options={options} aggregate="any" onChange={(term) => update({ term })} />
              <Cell>
                <TextInput
                  aria-label={t('query.label')}
                  placeholder={t('query.labelPlaceholder')}
                  value={item.label ?? ''}
                  onChange={(label) => update({ label: label === '' ? null : label })}
                />
              </Cell>
            </>
          )}
        />
      ),
    },
    { label: countLabel(t('query.where'), builder.where.length), content: conditions('where') },
    {
      label: countLabel(t('query.groupBy'), builder.groupBy.length),
      content: (
        <Rows<ColumnRef>
          items={builder.groupBy}
          onChange={(groupBy) => onChange({ ...builder, groupBy })}
          problemsOf={problemsOf('groupBy')}
          addLabel={t('query.addGroup')}
          onAdd={() => first && onChange({ ...builder, groupBy: [...builder.groupBy, keyed(first)] })}
          empty={t('query.noGroup')}
          render={(group, _, update) => (
            <Cell>
              <Select
                aria-label={t('query.column')}
                value={refKey({ alias: group.alias, column: group.column })}
                options={options}
                onChange={(key) => update(parseRef(key) ?? {})}
              />
            </Cell>
          )}
        />
      ),
    },
    { label: countLabel(t('query.having'), builder.having.length), content: conditions('having') },
    {
      label: countLabel(t('query.orderBy'), builder.orderBy.length),
      content: (
        <Rows
          items={builder.orderBy}
          onChange={(orderBy) => onChange({ ...builder, orderBy })}
          problemsOf={problemsOf('orderBy')}
          addLabel={t('query.addOrder')}
          onAdd={() =>
            onChange({ ...builder, orderBy: [...builder.orderBy, keyed({ term: plain, descending: false })] })
          }
          empty={t('query.noOrder')}
          render={(order, _, update) => (
            <>
              <TermFields term={order.term} options={options} aggregate="any" onChange={(term) => update({ term })} />
              <Cell size="fn">
                <Select
                  aria-label={t('query.direction')}
                  value={order.descending ? 'desc' : 'asc'}
                  options={[
                    { value: 'asc', label: t('query.ascending') },
                    { value: 'desc', label: t('query.descending') },
                  ]}
                  onChange={(direction) => update({ descending: direction === 'desc' })}
                />
              </Cell>
            </>
          )}
        />
      ),
    },
    {
      label: t('query.rowCount'),
      content: (
        <div className="query-items">
          {(['limit', 'offset'] as const).map((name) => (
            <div key={name} className="query-item">
              <span className="query-item-caption">{t(`query.${name}`)}</span>
              <TextInput
                aria-label={t(`query.${name}`)}
                inputMode="numeric"
                placeholder={t('query.unlimited')}
                value={builder[name]}
                onChange={(text) => onChange({ ...builder, [name]: text })}
              />
            </div>
          ))}
        </div>
      ),
    },
  ]

  return (
    <div className="query-panel">
      <Tabs aria-label={t('query.parts')} items={items} />
      {missing.length > 0 && (
        <Alert
          variant="warning"
          title={t('query.missingTitle')}
          action={{
            label: t('query.missingAdd'),
            onClick: () => onChange({ ...builder, groupBy: [...builder.groupBy, ...missing.map(keyed)] }),
          }}
        >
          {t('query.missingText', { names: missing.map((ref) => `${ref.alias}.${ref.column}`).join(', ') })}
        </Alert>
      )}
    </div>
  )
}

/** まだ入れていない列だけを足す。 */
function addAllColumns(builder: Builder, catalog: BuilderTable[], source: QuerySource): Builder {
  const columns = catalog.find((table) => table.name === source.table)?.columns ?? []
  const added = columns
    .map((column) => ({ alias: source.alias, column: column.name }))
    .filter((ref) => !builder.columns.some(({ term }) => term.function === null && sameRef(term.column, ref)))
    .map((column) => keyed({ term: { function: null, distinct: false, column }, label: null }))
  return { ...builder, columns: [...builder.columns, ...added] }
}

/**
 * 別名の欄。打ち終わってから組み立てに入れる。
 * 1文字ごとに入れると、打っている途中でほかの別名と同じになったときに、列の指し先が混ざってしまう。
 */
function AliasField(props: { builder: Builder; source: Keyed<QuerySource>; onChange: (alias: string) => void }) {
  const { t } = useTranslation()
  const { builder, source } = props
  const [text, setText] = useState(source.alias)
  const problem = aliasProblem(builder, source.id, text)
  const commit = () => {
    if (text !== source.alias && problem === undefined) props.onChange(text)
  }
  return (
    <>
      <Cell size="alias">
        <TextInput
          aria-label={t('query.alias')}
          aria-invalid={problem !== undefined}
          value={text}
          onChange={setText}
          onBlur={commit}
          onKeyDown={(event) => {
            if (event.key === 'Enter') commit()
          }}
        />
      </Cell>
      {problem && <span className="query-item-problem query-alias-problem">{reasonText(problem, t)}</span>}
    </>
  )
}

function OnFields(props: {
  source: QuerySource
  /** 選べる列。ここまでに並んでいるテーブルのもの */
  options: { value: string; label: string }[]
  /** すべてのテーブルの列。順番を入れ替えて選べなくなったものも、選んである間は見せる */
  all: { value: string; label: string }[]
  onChange: (on: QuerySource['on']) => void
}) {
  const { t } = useTranslation()
  const { source, onChange } = props
  const side = (index: number, name: 'left' | 'right') => {
    const chosen = refKey(source.on[index]?.[name] ?? null)
    const missing = props.options.some(({ value }) => value === chosen)
      ? []
      : props.all.filter(({ value }) => value === chosen)
    return (
      <Cell>
        <Select
          aria-label={t(name === 'left' ? 'query.leftColumn' : 'query.rightColumn')}
          value={chosen}
          options={[{ value: '', label: t('records.choose') }, ...props.options, ...missing]}
          onChange={(key) =>
            onChange(source.on.map((entry, at) => (at === index ? { ...entry, [name]: parseRef(key) } : entry)))
          }
        />
      </Cell>
    )
  }
  return (
    <>
      {source.on.map((_, index) => (
        // 条件には番号が無いが、足すのは最後だけで、欄の中に状態を持たない
        // oxlint-disable-next-line react/no-array-index-key
        <div key={index} className="query-on">
          {side(index, 'left')}
          <span>=</span>
          {side(index, 'right')}
          {index === source.on.length - 1 ? (
            <button
              type="button"
              className="link-button nowrap"
              onClick={() => onChange([...source.on, { left: null, right: null }])}
            >
              {t('query.addOn')}
            </button>
          ) : null}
          {source.on.length > 1 && (
            <button
              type="button"
              className="link-button nowrap"
              onClick={() => onChange(source.on.filter((__, at) => at !== index))}
            >
              {t('query.remove')}
            </button>
          )}
        </div>
      ))}
    </>
  )
}
