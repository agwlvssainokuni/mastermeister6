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
import './RecordsPage.css'
import { Alert, Button, useToast } from 'make-you-chic-ui'
import { useEffect, useReducer, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams, useSearchParams } from 'react-router'
import { call } from '../../../api/client'
import { toApiError, type ApiError } from '../../../api/problem'
import type { CsvImported, Row, RowPage, RowValues, TableDefinition } from '../../../api/types'
import { useApi } from '../../../api/useApi'
import { ConfirmDialog } from '../../../components/ConfirmDialog'
import { CsvExport } from '../../../components/CsvExport'
import type { DataGridSort } from '../../../components/DataGrid'
import { labelText } from '../../../components/labels'
import { LeaveGuard } from '../../../components/LeaveGuard'
import { Page } from '../../../components/Page'
import { Pager } from '../../../components/Pager'
import { ErrorAlert, Loadable, Loading } from '../../../components/Status'
import { NotFoundPage } from '../../StatusPages'
import { structurePath } from '../TablesPage'
import { ChangeList } from './ChangeList'
import { ConflictDialog } from './ConflictDialog'
import { CsvImport } from './CsvImport'
import { countOf, isBaseRow, NO_EDITS, reduceEdits, rowId, toChanges, type BaseRow } from './edits'
import { readFilter, writeFilter, type Filter } from './filter'
import { FilterPanel } from './FilterPanel'
import { RecordGrid, SHOWN_ADDED } from './RecordGrid'
import { ReferencePicker } from './ReferencePicker'
import { RowDetail } from './RowDetail'
import { currentValues, useRecordTexts } from './useRecordTable'

const SIZES = [20, 50, 100, 200]
const DEFAULT_SIZE = 50

/** 行の一覧と編集（REC-003・REC-010〜024）。絞り込み・並び・ページは URL に含める。 */
export function RecordsPage() {
  const { connectionId = '' } = useParams()
  const [params] = useSearchParams()
  const schema = params.get('schema')
  const table = params.get('table')
  if (!schema || !table) return <NotFoundPage />
  // テーブルが変わったら作り直す。未反映の変更が、ほかのテーブルに持ち越されることはない
  return (
    <TableLoader
      key={JSON.stringify([connectionId, schema, table])}
      connectionId={connectionId}
      schema={schema}
      table={table}
    />
  )
}

interface TableProps {
  connectionId: string
  schema: string
  table: string
}

function TableLoader(props: TableProps) {
  const { t } = useTranslation()
  const { connectionId, schema, table } = props
  const definition = useApi<TableDefinition>({
    method: 'POST',
    path: `/api/connections/${connectionId}/tables/definition`,
    body: { schema, table },
  })
  const loaded = definition.latest
  if (loaded) return <Records {...props} definition={loaded} onReloadDefinition={definition.reload} />
  return (
    <Page
      title={table}
      before={
        <Link className="link-button" to={`/c/${connectionId}/data`}>
          {t('records.back')}
        </Link>
      }
    >
      <Loadable state={definition}>{() => null}</Loadable>
    </Page>
  )
}

function positive(text: string | null, fallback: number): number {
  const value = Number(text)
  return Number.isInteger(value) && value >= 1 ? value : fallback
}

type Dialog = 'apply' | 'discard' | 'list' | 'export' | 'import' | { detail: string }

/** 参照先から選んでいる途中のセル */
interface Picking {
  id: string
  base: BaseRow | undefined
  column: string
  text: string
}

function Records(props: TableProps & { definition: TableDefinition; onReloadDefinition: () => void }) {
  const { t, i18n } = useTranslation()
  const toast = useToast()
  const { connectionId, schema, table, definition } = props
  const texts = useRecordTexts(definition)
  const [params, setParams] = useSearchParams()
  const [edits, dispatch] = useReducer(reduceEdits, NO_EDITS)
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [applyError, setApplyError] = useState<ApiError>()
  /** 反映を断られた回数。変わるたびに、誤りのセルへ移る */
  const [rejections, setRejections] = useState(0)
  const [picking, setPicking] = useState<Picking | null>(null)
  /** 参照先から選んだ値の見出し。選んだ直後に、どれを選んだか分かるようにする */
  const [labels, setLabels] = useState(new Map<string, string>())
  const newId = useRef(0)
  const count = countOf(edits)
  const { problems } = edits

  const filter = readFilter(params)
  const page = positive(params.get('page'), 1)
  const wanted = positive(params.get('size'), DEFAULT_SIZE)
  const size = SIZES.includes(wanted) ? wanted : DEFAULT_SIZE
  const base = `/api/connections/${connectionId}/records`
  const query = {
    schema,
    table,
    conditions: filter.conditions,
    where: filter.where,
    orderBy: filter.orderBy,
    sort: filter.sort ? [{ column: filter.sort.key, descending: filter.sort.direction === 'desc' }] : [],
  }
  const rows = useApi<RowPage>({ method: 'POST', path: `${base}/search`, body: { ...query, page, size } })
  const items = rows.latest?.items ?? []
  // 絞り込みの誤りは、入力欄のそばに出す。表には前の結果を残さない
  const filterError =
    rows.error && ['VALIDATION_FAILED', 'SQL_REJECTED', 'SQL_FAILED'].includes(rows.error.problem.code)
      ? rows.error
      : undefined
  const outdated = rows.data !== undefined && rows.data.definitionVersion !== definition.version

  const applyFilter = (next: Filter) => setParams((previous) => writeFilter(previous, next))
  /** 昇順 → 降順 → 並べ替えなし、の順に切り替える。手入力の並びは、見出しを押したら外す */
  const onSort = (key: string) => {
    const same = filter.sort?.key === key && filter.orderBy === ''
    const sort: DataGridSort | null = !same
      ? { key, direction: 'asc' }
      : filter.sort?.direction === 'asc'
        ? { key, direction: 'desc' }
        : null
    applyFilter({ ...filter, sort, orderBy: '' })
  }
  const showPage = (nextPage: number, nextSize: number) =>
    setParams((previous) => {
      const next = new URLSearchParams(previous)
      if (nextPage === 1) next.delete('page')
      else next.set('page', String(nextPage))
      if (nextSize === DEFAULT_SIZE) next.delete('size')
      else next.set('size', String(nextSize))
      return next
    })

  const apply = async () => {
    const { ids, changes } = toChanges(edits)
    setApplyError(undefined)
    try {
      const done = await call<{ created: number; updated: number; deleted: number }>('POST', `${base}/apply`, {
        schema,
        table,
        definitionVersion: definition.version,
        changes,
      })
      dispatch({ type: 'clear' })
      toast.show({ message: t('records.applied', done), variant: 'success' })
      rows.reload()
    } catch (cause) {
      const error = toApiError(cause)
      dispatch({ type: 'reject', ids, errors: error.problem.rowErrors ?? [] })
      setApplyError(error)
      setRejections((value) => value + 1)
    }
    setDialog(null)
  }

  const imported = (result: CsvImported) => {
    dispatch({
      type: 'import',
      added: result.added.map((values) => ({ id: `new-${++newId.current}`, values })),
      changed: result.changed.flatMap(({ row, values }) => (isBaseRow(row) ? [{ base: row, values }] : [])),
    })
    setApplyError(undefined)
    toast.show({
      message: t('records.imported', {
        added: result.added.length,
        changed: result.changed.length,
        unchanged: result.unchanged,
      }),
      variant: 'success',
    })
    // 変わった行は、見えていないページにあることが多い
    setDialog('list')
  }

  const pickedLabel = (column: string, value: string | null | undefined) =>
    value === null || value === undefined ? undefined : labels.get(JSON.stringify([column, value]))
  const pickingColumn = definition.columns.find((column) => column.name === picking?.column)
  const pickingValues: RowValues = picking ? (currentValues(edits, picking.id) ?? picking.base?.values ?? {}) : {}
  /** その行で、変えてよい列か */
  const settable = (name: string) => {
    const column = definition.columns.find((entry) => entry.name === name)
    return (picking?.base ? column?.updateRestriction : column?.insertRestriction) === null
  }
  const picked = (values: RowValues, label: string | undefined) => {
    if (!picking) return
    for (const [column, value] of Object.entries(values)) {
      if (settable(column)) dispatch({ type: 'set', id: picking.id, base: picking.base, column, value })
    }
    const value = values[picking.column]
    if (label && value) setLabels(new Map(labels).set(JSON.stringify([picking.column, value]), label))
    setPicking(null)
  }

  // 反映できなかったら、最初の誤りのセルへ移る。見えているページに無ければ、変更の一覧で確かめてもらう
  useEffect(() => {
    if (rejections === 0) return
    const cell = document.querySelector<HTMLElement>('.data-grid-cell--error button')
    cell?.scrollIntoView({ block: 'center', inline: 'center' })
    cell?.focus()
  }, [rejections])

  const detailId = typeof dialog === 'object' && dialog !== null ? dialog.detail : undefined
  const detailRow: Row | undefined =
    detailId === undefined
      ? undefined
      : (edits.updated.get(detailId)?.base ??
        edits.deleted.get(detailId) ??
        items.find((row) => row.key && rowId(row.key) === detailId))
  const notes = [
    definition.createRestriction &&
      t('records.cannotCreate', {
        reason: t(`records.restrictions.${definition.createRestriction}`, { n: definition.requiredNotEditable }),
      }),
    definition.deleteRestriction &&
      t('records.cannotDelete', { reason: t(`records.restrictions.${definition.deleteRestriction}`) }),
  ].filter(Boolean)
  const editable = definition.columns.some((column) => column.updateRestriction === null)
  const importable =
    !definition.view &&
    definition.columns.some((column) => column.primaryKey) &&
    (editable || definition.createRestriction === null)

  return (
    <Page
      title={labelText(definition.label, i18n.language) ?? table}
      fill
      before={
        <Link className="link-button" to={`/c/${connectionId}/data`}>
          {t('records.back')}
        </Link>
      }
      note={
        <span className="muted">
          <span className="mono">
            {schema}.{table}
          </span>
          {definition.remarks && ` – ${definition.remarks}`}
        </span>
      }
      actions={
        <>
          <Link className="link-button" to={structurePath(connectionId, schema, table)}>
            {t('records.structure')}
          </Link>
          <Button
            size="sm"
            variant="secondary"
            disabled={rows.latest === undefined || filterError !== undefined}
            onClick={() => setDialog('export')}
          >
            {t('records.export')}
          </Button>
          {importable && (
            <Button size="sm" variant="secondary" onClick={() => setDialog('import')}>
              {t('records.import')}
            </Button>
          )}
          <Button
            size="sm"
            disabled={definition.createRestriction !== null}
            onClick={() => dispatch({ type: 'add', id: `new-${++newId.current}` })}
          >
            {t('records.add')}
          </Button>
        </>
      }
    >
      <LeaveGuard
        active={count > 0}
        stays={(url) =>
          url.pathname === `/c/${connectionId}/data/table` &&
          url.searchParams.get('schema') === schema &&
          url.searchParams.get('table') === table
        }
      />
      <FilterPanel
        // 戻るボタンなどで絞り込みが変わったら、入力欄もそろえる
        key={writeFilter(new URLSearchParams(), { ...filter, sort: null }).toString()}
        columns={definition.columns}
        filter={filter}
        timeZone={texts.timeZone}
        error={filterError}
        onApply={applyFilter}
      />
      {notes.length > 0 && <p className="muted">{notes.join(' ')}</p>}
      {edits.added.length > SHOWN_ADDED && (
        <p className="muted">{t('records.addedShown', { n: SHOWN_ADDED, total: edits.added.length })}</p>
      )}
      {outdated && (
        <Alert
          variant="warning"
          title={t('records.outdatedTitle')}
          action={{ label: t('records.reloadDefinition'), onClick: props.onReloadDefinition }}
        >
          {t('records.outdatedText')}
        </Alert>
      )}
      {applyError && <ApplyError error={applyError} count={problems.size} onReload={props.onReloadDefinition} />}
      {rows.error && !filterError ? (
        <ErrorAlert error={rows.error} onRetry={rows.reload} />
      ) : filterError ? (
        <Alert variant="danger" title={t('filter.errorTitle')}>
          {filterError.problem.detail}
        </Alert>
      ) : rows.latest === undefined ? (
        <Loading />
      ) : (
        <>
          <RecordGrid
            definition={definition}
            rows={items}
            edits={edits}
            sort={filter.orderBy === '' ? filter.sort : null}
            editable={editable}
            onSort={onSort}
            onEdit={dispatch}
            onDetail={(id) => setDialog({ detail: id })}
            onPick={setPicking}
            pickedLabel={pickedLabel}
            emptyMessage={
              filter.conditions.length > 0 || filter.where !== '' ? t('records.noMatch') : t('records.empty')
            }
          />
          <Pager page={page} size={size} total={rows.latest.total} sizes={SIZES} onChange={showPage} />
        </>
      )}
      {count > 0 && (
        <div className="records-pending" role="status">
          <strong>
            {t('records.pending', {
              added: edits.added.length,
              changed: edits.updated.size,
              deleted: edits.deleted.size,
            })}
          </strong>
          {problems.size > 0 && <span>{t('records.problemRows', { n: problems.size })}</span>}
          <button type="button" className="link-button" onClick={() => setDialog('list')}>
            {t('records.showChanges')}
          </button>
          <div className="records-pending-actions">
            <Button size="sm" variant="secondary" onClick={() => setDialog('discard')}>
              {t('records.discardAll')}
            </Button>
            <Button size="sm" onClick={() => setDialog('apply')}>
              {t('records.apply')}
            </Button>
          </div>
        </div>
      )}

      {dialog === 'apply' && (
        <ConfirmDialog
          title={t('records.applyTitle')}
          confirmLabel={t('records.apply')}
          onConfirm={apply}
          onClose={() => setDialog(null)}
        >
          {t('records.applyText', {
            name: labelText(definition.label, i18n.language) ?? table,
            added: edits.added.length,
            changed: edits.updated.size,
            deleted: edits.deleted.size,
          })}
        </ConfirmDialog>
      )}
      {dialog === 'discard' && (
        <ConfirmDialog
          title={t('records.discardTitle')}
          confirmLabel={t('records.discardAll')}
          onConfirm={() => {
            dispatch({ type: 'clear' })
            setApplyError(undefined)
            return Promise.resolve()
          }}
          onClose={() => setDialog(null)}
        >
          {t('records.discardText', { n: count })}
        </ConfirmDialog>
      )}
      {dialog === 'list' && count > 0 && (
        <ChangeList
          definition={definition}
          edits={edits}
          onRevert={(id) => dispatch({ type: 'revert', id })}
          onDetail={(id) => setDialog({ detail: id })}
          onClose={() => setDialog(null)}
        />
      )}
      {detailId !== undefined && (detailRow || edits.added.some((row) => row.id === detailId)) && (
        <RowDetail
          connectionId={connectionId}
          definition={definition}
          id={detailId}
          row={detailRow}
          changes={edits.updated.get(detailId)?.values ?? edits.added.find((row) => row.id === detailId)?.values ?? {}}
          problems={problems.get(detailId) ?? []}
          deleted={edits.deleted.has(detailId)}
          onSet={(column, value, rowBase) => dispatch({ type: 'set', id: detailId, base: rowBase, column, value })}
          onUnset={(column) => dispatch({ type: 'unset', id: detailId, column })}
          onPick={(column, text, rowBase) => setPicking({ id: detailId, base: rowBase, column, text })}
          pickedLabel={pickedLabel}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog === 'export' && rows.latest && (
        <CsvExport path={`${base}/export`} query={query} name={table} onClose={() => setDialog(null)}>
          <p>{t('records.exportText', { n: rows.latest.total.toLocaleString() })}</p>
          {count > 0 && <p>{t('records.exportPending')}</p>}
        </CsvExport>
      )}
      {dialog === 'import' && (
        <CsvImport
          path={`${base}/import`}
          definition={definition}
          pending={count > 0}
          onImported={imported}
          onClose={() => setDialog(null)}
        />
      )}
      {picking && pickingColumn?.reference && (
        <ReferencePicker
          connectionId={connectionId}
          definition={definition}
          column={pickingColumn}
          current={pickingValues}
          fixed={Object.fromEntries(
            pickingColumn.reference.columns
              .filter((name) => !settable(name) && pickingValues[name] !== undefined)
              .map((name) => [name, pickingValues[name] ?? null]),
          )}
          text={picking.text}
          onPick={picked}
          onClose={() => setPicking(null)}
        />
      )}
      {edits.conflicts.size > 0 && (
        <ConflictDialog
          definition={definition}
          edits={edits}
          onRebase={(id) => {
            dispatch({ type: 'rebase', id })
            setApplyError(undefined)
            rows.reload()
          }}
          onDrop={(id) => {
            dispatch({ type: 'revert', id })
            setApplyError(undefined)
            rows.reload()
          }}
          onClose={() => dispatch({ type: 'postpone' })}
        />
      )}
    </Page>
  )
}

/** 反映できなかったことの知らせ。行ごとの理由は、セルと変更の一覧に出す。 */
function ApplyError(props: { error: ApiError; count: number; onReload: () => void }) {
  const { t } = useTranslation()
  const { error, count } = props
  if (error.problem.code === 'REVISION_CHANGED') {
    return (
      <Alert
        variant="warning"
        title={t('records.outdatedTitle')}
        action={{ label: t('records.reloadDefinition'), onClick: props.onReload }}
      >
        {t('records.outdatedText')}
      </Alert>
    )
  }
  // 誤りを全部直したら、知らせも消す
  if (error.problem.rowErrors?.some((entry) => entry.index !== null)) {
    return count === 0 ? null : (
      <Alert variant="danger" title={t('records.rejectedTitle', { n: count })}>
        {t('records.rejectedText')}
      </Alert>
    )
  }
  return <ErrorAlert error={error} />
}
