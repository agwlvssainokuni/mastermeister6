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
import {
  AppShell,
  Button,
  Dropdown,
  Icon,
  useTheme,
  useToast,
  type IconName,
  type SidebarNavItem,
  type SidebarNavSection,
} from 'make-you-chic-ui'
import { useEffect, useMemo } from 'react'
import { useTranslation } from 'react-i18next'
import { Outlet, useLocation, useNavigate, useParams } from 'react-router'
import { toApiError } from '../api/problem'
import type { Connection } from '../api/types'
import { useApi } from '../api/useApi'
import { problemText } from '../components/problemText'
import { chooseConnection, ConnectionContext, rememberConnection } from './connections'
import { savePreferences, useAppliedPreferences, type Preferences } from './preferences'
import { useUser } from './session'

/** ログインの後の画面の枠（UI-001・UI-002）。 */
export function Shell() {
  const { t } = useTranslation()
  const user = useUser()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const { connectionId } = useParams()
  const toast = useToast()
  const { theme } = useTheme()
  useAppliedPreferences(user)
  const connections = useApi<Connection[]>({ method: 'GET', path: '/api/connections' })
  const list = connections.latest
  const current = useMemo(() => (list ? chooseConnection(list, connectionId) : undefined), [list, connectionId])
  const context = useMemo(() => ({ connections, current }), [connections, current])

  const currentId = current?.id
  // 接続を切り替えたら、同じ種類の画面の先頭へ移る（UI-002）
  const section = /^\/c\/[^/]+\/(query|saved-queries|history)/.exec(pathname)?.[1] ?? 'data'
  useEffect(() => {
    if (currentId !== undefined) rememberConnection(currentId)
  }, [currentId])

  const item = (href: string, label: string, icon: IconName): SidebarNavItem => ({
    id: href,
    label,
    icon,
    href,
    current: href === '/' ? pathname === '/' : pathname === href || pathname.startsWith(`${href}/`),
    onClick: (event) => {
      if (event.metaKey || event.ctrlKey || event.shiftKey) return
      event.preventDefault()
      void navigate(href)
    },
  })

  const business = [item('/', t('home.title'), 'home')]
  if (current) {
    business.push(
      item(`/c/${current.id}/data`, t('tables.title'), 'table'),
      item(`/c/${current.id}/query`, t('query.title'), 'search'),
      item(`/c/${current.id}/saved-queries`, t('saved.title'), 'folder'),
      item(`/c/${current.id}/history`, t('history.title'), 'list'),
    )
  }
  const sections: SidebarNavSection[] = [{ id: 'business', heading: t('shell.business'), items: business }]
  if (user.admin) {
    sections.push({
      id: 'admin',
      heading: t('shell.admin'),
      items: [
        item('/admin/users', t('users.title'), 'users'),
        item('/admin/invitations', t('invitations.title'), 'mail'),
        item('/admin/groups', t('groups.title'), 'users'),
        item('/admin/connections', t('connections.title'), 'settings'),
        item('/admin/permissions', t('permissions.title'), 'shield'),
        item('/admin/customization', t('customization.title'), 'edit'),
        item('/admin/audit', t('audit.title'), 'list'),
        item('/admin/appearance', t('appearance.title'), 'view'),
      ],
    })
  }

  const attempt = async (work: () => Promise<void>) => {
    try {
      await work()
    } catch (error) {
      toast.show({ message: problemText(toApiError(error), t).title, variant: 'danger' })
    }
  }
  const save = (changes: Partial<Preferences>) => void attempt(() => savePreferences(user, changes))

  return (
    <ConnectionContext value={context}>
      <AppShell
        navSections={sections}
        navLabels={{
          navigationLabel: t('shell.navigation'),
          expandGroup: (label) => t('shell.expand', { label }),
          collapseGroup: (label) => t('shell.collapse', { label }),
          containsCurrent: (label) => t('shell.containsCurrent', { label }),
        }}
        topbarLabels={{
          expandSidebar: t('shell.expandSidebar'),
          collapseSidebar: t('shell.collapseSidebar'),
          userMenu: (name) => t('shell.userMenu', { name }),
        }}
        logo={
          <button type="button" className="app-name" onClick={() => void navigate('/')}>
            {t('app.name')}
          </button>
        }
        topbarStart={
          list !== undefined && list.length > 0 ? (
            <Dropdown
              trigger={
                <Button variant="secondary" size="sm">
                  <span className="app-connection">
                    <span className="muted">{t('shell.connection')}</span>
                    {current?.name ?? t('shell.chooseConnection')}
                    <Icon name="chevron-down" size={14} />
                  </span>
                </Button>
              }
              items={list.map((connection) => ({
                label: connection.name,
                description: connection.id === currentId ? t('shell.currentConnection') : undefined,
                // 切り替わったことは、上のバーの名前で分かる。未反映の変更があって移らないこともあるため、知らせは出さない
                onClick: () => {
                  if (connection.id !== currentId) void navigate(`/c/${connection.id}/${section}`)
                },
              }))}
            />
          ) : undefined
        }
        user={{ name: user.displayName }}
        userMenuItems={[
          { label: t('preferences.title'), onClick: () => void navigate('/me/preferences') },
          { label: t('password.title'), onClick: () => void navigate('/me/password') },
          {
            label: theme === 'dark' ? t('shell.lightTheme') : t('shell.darkTheme'),
            onClick: () => save({ theme: theme === 'dark' ? 'light' : 'dark' }),
          },
          {
            label: t('shell.otherLanguage'),
            onClick: () => save({ language: user.language === 'ja' ? 'en' : 'ja' }),
          },
          { label: t('shell.logout'), onClick: () => void navigate('/logout') },
        ]}
      >
        <Outlet />
      </AppShell>
    </ConnectionContext>
  )
}
