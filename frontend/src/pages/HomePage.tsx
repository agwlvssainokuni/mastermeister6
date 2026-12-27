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
import './HomePage.css'
import { Alert, Icon, type IconName } from 'make-you-chic-ui'
import { useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useConnections } from '../app/connections'
import { useUser } from '../app/session'
import { Page } from '../components/Page'
import { Loadable } from '../components/Status'

interface CardEntry {
  path: string
  title: string
  icon: IconName
  text?: string
}

/** 使える機能を、説明つきのカードで並べる（UI-004）。 */
export function HomePage() {
  const { t } = useTranslation()
  const user = useUser()
  const { connections, current } = useConnections()
  // 開くたびに読み直し、後から付いた権限をすぐに見せる
  const { reload } = connections
  useEffect(() => reload(), [reload])
  return (
    <Page title={t('home.title')}>
      <h2>{t('shell.business')}</h2>
      <Loadable state={connections}>
        {(list) => {
          if (list.length === 0) {
            return (
              <Alert variant="info" title={t('home.noConnectionTitle')}>
                {user.admin ? t('home.noConnectionAdmin') : t('home.noConnectionText')}
              </Alert>
            )
          }
          if (current === undefined) {
            return (
              <>
                <p>{t('home.chooseTitle')}</p>
                <Cards
                  entries={list.map((connection) => ({
                    path: `/c/${connection.id}/data`,
                    title: connection.name,
                    icon: 'table',
                  }))}
                />
              </>
            )
          }
          return (
            <Cards
              entries={[
                {
                  path: `/c/${current.id}/data`,
                  title: t('home.dataTitle'),
                  icon: 'table',
                  text: t('home.dataText'),
                },
                { path: `/c/${current.id}/query`, title: t('query.title'), icon: 'search', text: t('home.queryText') },
                {
                  path: `/c/${current.id}/saved-queries`,
                  title: t('saved.title'),
                  icon: 'folder',
                  text: t('home.savedText'),
                },
                {
                  path: `/c/${current.id}/history`,
                  title: t('history.title'),
                  icon: 'list',
                  text: t('home.historyText'),
                },
              ]}
            />
          )
        }}
      </Loadable>
      {user.admin && (
        <>
          <h2>{t('shell.admin')}</h2>
          <Cards
            entries={[
              { path: '/admin/users', title: t('home.usersTitle'), icon: 'users', text: t('home.usersText') },
              { path: '/admin/groups', title: t('groups.title'), icon: 'users', text: t('home.groupsText') },
              {
                path: '/admin/connections',
                title: t('home.connectionsTitle'),
                icon: 'settings',
                text: t('home.connectionsText'),
              },
              {
                path: '/admin/permissions',
                title: t('home.permissionsTitle'),
                icon: 'shield',
                text: t('home.permissionsText'),
              },
              {
                path: '/admin/customization',
                title: t('customization.title'),
                icon: 'edit',
                text: t('home.customizationText'),
              },
              { path: '/admin/audit', title: t('audit.title'), icon: 'list', text: t('home.auditText') },
              { path: '/admin/appearance', title: t('appearance.title'), icon: 'view', text: t('home.appearanceText') },
            ]}
          />
        </>
      )}
    </Page>
  )
}

function Cards({ entries }: { entries: CardEntry[] }) {
  const navigate = useNavigate()
  return (
    <div className="home-cards">
      {entries.map((entry) => (
        <button key={entry.path} type="button" className="home-card" onClick={() => void navigate(entry.path)}>
          <span className="home-card-title">
            <Icon name={entry.icon} />
            {entry.title}
          </span>
          {entry.text && <span className="muted">{entry.text}</span>}
        </button>
      ))}
    </div>
  )
}
