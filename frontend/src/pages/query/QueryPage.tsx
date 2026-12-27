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
import './QueryPage.css'
import { Alert, Button, FormField, Select, Tabs, Textarea } from 'make-you-chic-ui'
import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router'
import { call } from '../../api/client'
import { toApiError, type ApiError } from '../../api/problem'
import type {
  BuilderTable,
  Inspection,
  QueryExecution,
  QueryModel,
  QueryParameter,
  QueryResult as Result,
  SavedQuery,
} from '../../api/types'
import { useApi } from '../../api/useApi'
import { useUser } from '../../app/session'
import { Page } from '../../components/Page'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useDebounced } from '../../components/useDebounced'
import { useSubmit } from '../../components/useSubmit'
import { browserTimeZone } from '../../components/value'
import { EMPTY, fromModel, isCount, missingGroups, toModel, type Builder } from './builder'
import { BuilderPanel } from './BuilderPanel'
import { draftOf, toDrafts, toParameter, type Drafts } from './parameters'
import { ParameterFields } from './ParameterFields'
import { QueryResult } from './QueryResult'
import { SaveDialog } from './SaveDialog'
import { QueryError, SqlProblem } from './SqlProblem'
import { recallSchema, rememberSchema } from './schemaMemory'

/** 書きかけの内容。ほかの画面へ行って戻ったときに、続きから始められるようにする */
interface Work {
  tab: number
  builder: Builder
  /** 手で書いた SQL。null なら、ビルダーの SQL を使う */
  handSql: string | null
  schema: string
  drafts: Drafts
  /** 保存クエリを、保存したとおりに実行するか。直し始めたら false */
  asSaved: boolean
}
/**
 * 利用者と接続ごとの書きかけ。同じタブで別の人がログインしても、前の人の内容は出さない。
 * 保存クエリと履歴を開いて直した内容は、その画面の番号ごとに持ち、「戻る」で続きから始められるようにする。
 */
const works = new Map<string, Work>()

/** クエリの画面（QRY・UI-041）。?saved= で保存クエリを、?history= で履歴を開く。 */
export function QueryPage() {
  // 開き直すたびに読み直す。上書きした保存クエリを、古い内容のまま見せないため
  const { key } = useLocation()
  return <Loader key={key} place={key} />
}

function Loader({ place }: { place: string }) {
  const { t } = useTranslation()
  const { connectionId = '' } = useParams()
  const [params] = useSearchParams()
  const historyId = params.get('history')
  const history = useApi<QueryExecution>(
    historyId === null ? null : { method: 'GET', path: `/api/query-history/${historyId}` },
  )
  const savedId = params.get('saved') ?? (history.data?.savedQueryId ? String(history.data.savedQueryId) : null)
  const saved = useApi<SavedQuery>(
    savedId === null ? null : { method: 'GET', path: `/api/connections/${connectionId}/saved-queries/${savedId}` },
  )
  const schemas = useApi<string[]>({ method: 'GET', path: `/api/connections/${connectionId}/schemas` })

  // 履歴の元の保存クエリが見られなくなっていたら、そのときの SQL をそのまま開く
  const waiting = [history, saved, schemas].some((state) => state.loading)
  const error = history.error ?? (historyId === null ? saved.error : undefined) ?? schemas.error
  if (waiting || error) {
    return (
      <Page title={t('query.title')}>
        {error ? (
          <ErrorAlert error={error} />
        ) : (
          <Loadable state={{ ...schemas, latest: undefined, data: undefined }}>{() => null}</Loadable>
        )}
      </Page>
    )
  }
  return (
    <Editor
      connectionId={connectionId}
      schemas={schemas.data ?? []}
      saved={saved.data}
      history={history.data}
      place={place}
    />
  )
}

interface EditorProps {
  connectionId: string
  schemas: string[]
  saved: SavedQuery | undefined
  history: QueryExecution | undefined
  /** ブラウザの履歴の中での、この画面の番号 */
  place: string
}

function initialWork(
  { connectionId, schemas, saved, history }: EditorProps,
  timeZone: string,
  kept: Work | undefined,
): Work {
  if (kept && (kept.schema === '' || schemas.includes(kept.schema))) return kept
  if (history) {
    return {
      tab: 1,
      builder: EMPTY,
      handSql: history.sql,
      // 使えなくなっていたら、黙って別のスキーマにせず、選び直してもらう
      schema: schemas.includes(history.schema) ? history.schema : '',
      drafts: toDrafts(history.parameters, timeZone, true),
      asSaved: saved !== undefined && history.sql === saved.sql,
    }
  }
  const remembered = recallSchema(connectionId)
  const schema = remembered !== null && schemas.includes(remembered) ? remembered : (schemas[0] ?? '')
  if (saved) {
    return {
      tab: 1,
      builder: EMPTY,
      handSql: saved.sql,
      schema,
      drafts: toDrafts(saved.parameters, timeZone, false),
      asSaved: true,
    }
  }
  return { tab: 0, builder: EMPTY, handSql: null, schema, drafts: {}, asSaved: false }
}

function Editor(props: EditorProps) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { connectionId, schemas, saved, history } = props
  const user = useUser()
  const timeZone = user.timeZone ?? browserTimeZone()
  const fresh = saved === undefined && history === undefined
  const workKey = `${user.id}:${connectionId}:${fresh ? '' : props.place}`
  const [work, setWork] = useState<Work>(() => initialWork(props, timeZone, works.get(workKey)))
  const [saving, setSaving] = useState(false)
  const [result, setResult] = useState<Result>()
  const [openError, setOpenError] = useState<ApiError>()
  const running = useSubmit()
  const [opening, setOpening] = useState(false)
  const { tab, builder, handSql, schema, drafts, asSaved } = work
  const update = (patch: Partial<Work>) => setWork((previous) => ({ ...previous, ...patch }))
  useEffect(() => {
    works.set(workKey, work)
  }, [workKey, work])

  const base = `/api/connections/${connectionId}/queries`
  const catalog = useApi<BuilderTable[]>(
    schema === '' ? null : { method: 'POST', path: `${base}/tables`, body: { schema } },
  )
  const settled = useDebounced(builder)
  const counts = isCount(settled.limit) && isCount(settled.offset)
  const started = settled.tables.length > 0
  const built = useApi<{ sql: string }>(
    started && counts ? { method: 'POST', path: `${base}/build`, body: { schema, model: toModel(settled) } } : null,
  )
  const builtSql = built.data?.sql ?? ''
  const sql = handSql ?? builtSql
  const typed = useDebounced(sql)
  const inspected = useApi<Inspection>(
    typed.trim() === '' || schema === ''
      ? null
      : { method: 'POST', path: `${base}/inspect`, body: { schema, sql: typed } },
  )
  const inspection = inspected.latest
  const found = useMemo(() => (sql.trim() === '' ? [] : (inspection?.parameters ?? [])), [sql, inspection])
  // 打っている途中の結果を、今の SQL のものとして見せない
  const settling = typed !== sql || inspected.loading || (handSql === null && (settled !== builder || built.loading))
  const problem = settling || sql.trim() === '' ? undefined : (inspection?.problem ?? undefined)
  const missing = handSql === null && missingGroups(builder).length > 0

  const parameters = (): QueryParameter[] =>
    found.map((entry) => toParameter(entry.name, draftOf(drafts, entry), timeZone))
  const run = () =>
    void running.run(async () => {
      setResult(undefined)
      rememberSchema(connectionId, schema)
      setResult(
        await call<Result>('POST', `${base}/run`, {
          ...(asSaved && saved ? { savedQueryId: saved.id } : { sql }),
          schema,
          parameters: parameters(),
        }),
      )
    })
  const openInBuilder = async () => {
    setOpenError(undefined)
    setOpening(true)
    try {
      const model = await call<QueryModel>('POST', `${base}/parse`, { schema, sql })
      update({ builder: fromModel(model), handSql: null, tab: 0, asSaved: false })
    } catch (cause) {
      setOpenError(toApiError(cause))
    }
    setOpening(false)
  }

  return (
    <Page
      title={t('query.title')}
      actions={
        <>
          {!fresh && (
            <Link className="link-button" to={`/c/${connectionId}/query`}>
              {t('query.new')}
            </Link>
          )}
          <Button
            size="sm"
            variant="secondary"
            disabled={sql.trim() === '' || settling}
            onClick={() => setSaving(true)}
          >
            {t('saved.saveTitle')}
          </Button>
        </>
      }
    >
      {saved && (
        <Alert
          variant="info"
          title={t(asSaved ? 'query.openedSaved' : 'query.editingSaved', { name: saved.name })}
          action={asSaved ? { label: t('query.edit'), onClick: () => update({ asSaved: false }) } : undefined}
        >
          {asSaved
            ? (saved.description ?? t('query.openedSavedText'))
            : t(saved.mine ? 'query.editingMine' : 'query.editingOthers')}
        </Alert>
      )}
      {history && schema === '' && (
        <Alert variant="warning" title={t('query.schemaGoneTitle', { name: history.schema })}>
          {t('query.schemaGoneText')}
        </Alert>
      )}
      <Tabs
        aria-label={t('query.mode')}
        activeIndex={tab}
        onChange={(next) => {
          update({ tab: next })
          setOpenError(undefined)
        }}
        items={[
          {
            label: t('query.builder'),
            content: (
              <div className="query-items">
                {handSql !== null && (
                  <Alert
                    variant="warning"
                    title={t('query.handTitle')}
                    action={
                      builder === EMPTY
                        ? undefined
                        : { label: t('query.handRevert'), onClick: () => update({ handSql: null, asSaved: false }) }
                    }
                  >
                    {t('query.handText')}
                  </Alert>
                )}
                <Loadable state={catalog}>
                  {(tables) => (
                    <div className="query-layout">
                      <BuilderPanel
                        builder={builder}
                        catalog={tables}
                        error={started ? built.error : undefined}
                        timeZone={timeZone}
                        onChange={(next) => update({ builder: next })}
                      />
                      <div className="query-panel">
                        <strong>{t('query.builtSql')}</strong>
                        {builtSql !== '' ? (
                          <pre className="query-sql">{builtSql}</pre>
                        ) : (
                          <span className="muted">
                            {t(
                              !started
                                ? 'query.notStarted'
                                : built.error || !counts
                                  ? 'query.incomplete'
                                  : 'common.loading',
                            )}
                          </span>
                        )}
                      </div>
                    </div>
                  )}
                </Loadable>
              </div>
            ),
          },
          {
            label: 'SQL',
            content: (
              <div className="query-items query-sql-editor">
                <Textarea
                  aria-label="SQL"
                  rows={12}
                  spellCheck={false}
                  value={sql}
                  readOnly={asSaved}
                  placeholder={t('query.sqlPlaceholder')}
                  onChange={(text) => {
                    update({ handSql: text })
                    setOpenError(undefined)
                  }}
                />
                {problem && <SqlProblem problem={problem} tone="warning" />}
                {openError && <OpenError error={openError} />}
                <div>
                  <Button
                    size="sm"
                    variant="secondary"
                    loading={opening}
                    disabled={sql.trim() === ''}
                    onClick={() => void openInBuilder()}
                  >
                    {t('query.openInBuilder')}
                  </Button>
                </div>
              </div>
            ),
          },
        ]}
      />

      <section className="query-panel" aria-label={t('query.run')}>
        {found.length > 0 && (
          <ParameterFields
            found={found}
            drafts={drafts}
            error={running.error}
            onChange={(next) => update({ drafts: next })}
          />
        )}
        <div className="query-run-bar">
          <FormField label={t('query.schema')}>
            <Select
              value={schema}
              options={[
                ...(schema === '' ? [{ value: '', label: t('query.chooseSchema') }] : []),
                ...schemas.map((name) => ({ value: name, label: name })),
              ]}
              onChange={(name) => {
                update({ schema: name })
                rememberSchema(connectionId, name)
              }}
            />
          </FormField>
          <Button
            loading={running.running}
            disabled={schema === '' || sql.trim() === '' || settling || missing || problem !== undefined}
            onClick={run}
          >
            {t('query.run')}
          </Button>
          {tab === 0 && problem && <span className="query-item-problem">{problem.detail}</span>}
        </div>
      </section>

      {running.error && running.error.problem.code !== 'VALIDATION_FAILED' && <QueryError error={running.error} />}
      {result && (
        <QueryResult
          key={result.executionId}
          connectionId={connectionId}
          first={result}
          timeZone={timeZone}
          name={asSaved && saved ? saved.name : 'query'}
        />
      )}

      {saving && (
        <SaveDialog
          connectionId={connectionId}
          schema={schema}
          sql={sql}
          parameters={parameters()}
          origin={saved}
          onClose={() => setSaving(false)}
          onSaved={(id) => {
            setSaving(false)
            works.delete(workKey)
            void navigate(`/c/${connectionId}/query?saved=${id}`, { replace: true })
          }}
        />
      )}
    </Page>
  )
}

/** ビルダーで開けなかったこと。元の SQL は、そのまま実行できる */
function OpenError({ error }: { error: ApiError }) {
  const { t } = useTranslation()
  if (error.problem.reason !== 'NOT_BUILDABLE') return <QueryError error={error} />
  return (
    <Alert variant="danger" title={t('query.refusedTitle')}>
      {t('query.refusedText', { token: error.problem.token ?? '' })}
    </Alert>
  )
}
