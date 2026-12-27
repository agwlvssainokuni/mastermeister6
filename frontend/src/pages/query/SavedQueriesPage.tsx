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
import { Badge, Button, Checkbox, TextInput, useToast } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import { call } from '../../api/client'
import type { PageOf, SavedQuery } from '../../api/types'
import { useApi } from '../../api/useApi'
import { ConfirmDialog } from '../../components/ConfirmDialog'
import { FilterField } from '../../components/FilterField'
import { Page } from '../../components/Page'
import { Pager } from '../../components/Pager'
import { ErrorAlert, Loadable } from '../../components/Status'
import { useDateTime } from '../../components/useDateTime'
import { useDebounced } from '../../components/useDebounced'
import { useSubmit } from '../../components/useSubmit'

/** 保存クエリの一覧（QRY-031・QRY-032）。 */
export function SavedQueriesPage() {
  const { t } = useTranslation()
  const toast = useToast()
  const { connectionId = '' } = useParams()
  const base = `/api/connections/${connectionId}/saved-queries`
  const [text, setText] = useState('')
  const [others, setOthers] = useState(false)
  const [mine, setMine] = useState(false)
  const [retired, setRetired] = useState(false)
  const [page, setPage] = useState(1)
  const [retiring, setRetiring] = useState<SavedQuery | null>(null)
  const { running, error, run } = useSubmit()
  const found = useApi<PageOf<SavedQuery>>({
    method: 'POST',
    path: `${base}/search`,
    body: { text: useDebounced(text), others, mine, retired, page },
  })
  const toggle = (set: (value: boolean) => void) => (value: boolean) => {
    set(value)
    setPage(1)
  }

  return (
    <Page
      title={t('saved.title')}
      actions={
        <Link className="link-button" to={`/c/${connectionId}/query`}>
          {t('query.new')}
        </Link>
      }
    >
      <div className="query-filter">
        <FilterField label={t('saved.search')}>
          {(id) => (
            <TextInput
              id={id}
              value={text}
              onChange={(value) => {
                setText(value)
                setPage(1)
              }}
            />
          )}
        </FilterField>
        <Checkbox label={t('saved.others')} checked={others} onChange={toggle(setOthers)} />
        <Checkbox label={t('saved.mineOnly')} checked={mine || retired} disabled={retired} onChange={toggle(setMine)} />
        <Checkbox label={t('saved.retiredOnly')} checked={retired} onChange={toggle(setRetired)} />
      </div>
      {error && <ErrorAlert error={error} />}
      <Loadable state={found}>
        {(result) =>
          result.total === 0 ? (
            <p className="muted">{t('saved.empty')}</p>
          ) : (
            <>
              <SavedTable
                queries={result.items}
                connectionId={connectionId}
                others={others}
                busy={running}
                onRetire={setRetiring}
                onRestore={(query) =>
                  void run(async () => {
                    await call('POST', `${base}/${query.id}/restore`)
                    toast.show({ message: t('saved.restored', { name: query.name }), variant: 'success' })
                    found.reload()
                  })
                }
              />
              <Pager page={page} size={result.size} total={result.total} onChange={setPage} />
            </>
          )
        }
      </Loadable>
      {retiring && (
        <ConfirmDialog
          title={t('saved.retireTitle', { name: retiring.name })}
          confirmLabel={t('saved.retire')}
          onConfirm={async () => {
            await call('POST', `${base}/${retiring.id}/retire`)
            toast.show({ message: t('saved.retiredDone', { name: retiring.name }), variant: 'success' })
            found.reload()
          }}
          onClose={() => setRetiring(null)}
        >
          {t('saved.retireText')}
        </ConfirmDialog>
      )}
    </Page>
  )
}

interface SavedTableProps {
  queries: SavedQuery[]
  connectionId: string
  others: boolean
  busy: boolean
  onRetire: (query: SavedQuery) => void
  onRestore: (query: SavedQuery) => void
}

function SavedTable({ queries, connectionId, others, busy, onRetire, onRestore }: SavedTableProps) {
  const { t, i18n } = useTranslation()
  const dateTime = useDateTime()
  return (
    <table className="list-table" aria-label={t('saved.title')}>
      <thead>
        <tr>
          <th>{t('saved.name')}</th>
          {others && <th>{t('saved.connection')}</th>}
          <th>{t('saved.owner')}</th>
          <th>{t('saved.visibility')}</th>
          <th>{t('saved.updatedAt')}</th>
          <th>{t('saved.used')}</th>
          <th aria-label={t('grid.actions')} />
        </tr>
      </thead>
      <tbody>
        {queries.map((query) => (
          <tr key={query.id}>
            <td>
              <Link className="link-button" to={`/c/${connectionId}/query?saved=${query.id}`}>
                {query.name}
              </Link>
              {query.description && <div className="muted">{query.description}</div>}
            </td>
            {others && (
              <td>
                {query.connectionName}{' '}
                {String(query.connectionId) !== connectionId && <Badge variant="secondary">{t('saved.other')}</Badge>}
              </td>
            )}
            <td>{query.ownerName}</td>
            <td className="nowrap">{t(`saved.visibilities.${query.visibility}`)}</td>
            <td className="nowrap">{dateTime(query.updatedAt)}</td>
            <td className="nowrap">
              {t('saved.usage', { n: query.executionCount.toLocaleString(i18n.language) })}
              {query.lastExecutedAt && <div className="muted">{dateTime(query.lastExecutedAt)}</div>}
            </td>
            <td>
              {query.mine && (
                <div className="list-table-actions">
                  {query.retired ? (
                    <Button size="sm" variant="secondary" disabled={busy} onClick={() => onRestore(query)}>
                      {t('saved.restore')}
                    </Button>
                  ) : (
                    <Button size="sm" variant="ghost" onClick={() => onRetire(query)}>
                      {t('saved.retire')}
                    </Button>
                  )}
                </div>
              )}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
