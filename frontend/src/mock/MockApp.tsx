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

import './MockApp.css'
import {
  AppShell,
  Button,
  Dropdown,
  Icon,
  Select,
  useTheme,
  useToast,
  type SidebarNavItem,
  type ThemeBrand,
} from 'make-you-chic-ui'
import { useState } from 'react'
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router'
import { CONNECTIONS } from './data'
import { HomePage } from './pages/HomePage'
import { PermissionsPage } from './pages/PermissionsPage'
import { QueryPage } from './pages/QueryPage'
import { RecordsPage } from './pages/RecordsPage'
import { TablesPage } from './pages/TablesPage'

/** モックを作った画面。ほかのメニューは「この先で作る」と知らせるだけ。 */
const READY = ['/', '/data', '/query', '/permissions']

export function MockApp() {
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const toast = useToast()
  const { theme, setTheme, brand, setBrand } = useTheme()
  const [connectionId, setConnectionId] = useState('1')
  const [dirty, setDirty] = useState(false)
  const connection = CONNECTIONS.find((c) => c.id === connectionId)!

  const go = (path: string) => {
    if (dirty && pathname.startsWith('/data/') && path !== pathname) {
      toast.show({ message: '未反映の変更があります。反映するか、捨ててから移ってください。', variant: 'warning' })
      return
    }
    if (READY.includes(path)) navigate(path)
    else toast.show({ message: 'この画面のモックはありません。', variant: 'info' })
  }
  const item = (id: string, label: string, icon: SidebarNavItem['icon']): SidebarNavItem => ({
    id,
    label,
    icon,
    href: `#${id}`,
    current: id === '/' ? pathname === '/' : pathname.startsWith(id),
    onClick: (event) => {
      event.preventDefault()
      go(id)
    },
  })

  return (
    <AppShell
      navSections={[
        {
          id: 'business',
          heading: '業務',
          items: [
            item('/', 'ホーム', 'home'),
            item('/data', 'データ', 'table'),
            item('/query', 'クエリ', 'search'),
            item('/saved-queries', '保存クエリ', 'folder'),
            item('/history', '実行の履歴', 'list'),
          ],
        },
        {
          id: 'admin',
          heading: '管理',
          items: [
            item('/users', '利用者', 'users'),
            item('/invitations', '招待', 'mail'),
            item('/groups', 'グループ', 'users'),
            item('/connections', '接続', 'settings'),
            item('/permissions', '権限', 'shield'),
            item('/customization', '表示の調整', 'edit'),
            item('/audit', '監査', 'view'),
          ],
        },
      ]}
      logo={
        <button type="button" className="mock-app-name" onClick={() => go('/')}>
          MasterMeister
        </button>
      }
      topbarStart={
        <Dropdown
          trigger={
            <Button variant="secondary" size="sm">
              <span className="mock-connection">
                <span className="mock-connection-caption">接続</span>
                {connection.name}
                <Icon name="chevron-down" size={14} />
              </span>
            </Button>
          }
          items={CONNECTIONS.map((c) => ({
            label: c.name,
            description: c.id === connectionId ? '現在の接続' : undefined,
            onClick: () => {
              if (dirty) {
                toast.show({
                  message: '未反映の変更があります。反映するか、捨ててから切り替えてください。',
                  variant: 'warning',
                })
                return
              }
              setConnectionId(c.id)
              if (pathname.startsWith('/data')) navigate('/data')
              toast.show({ message: `接続を「${c.name}」に切り替えました。`, variant: 'success' })
            },
          }))}
        />
      }
      topbarEnd={
        <div className="mock-topbar-end">
          <Select
            aria-label="ブランドカラー（見本の切替）"
            value={brand}
            onChange={(value) => setBrand(value as ThemeBrand)}
            options={[
              { value: 'blue', label: '青' },
              { value: 'green', label: '緑' },
              { value: 'purple', label: '紫' },
              { value: 'orange', label: '橙' },
            ]}
          />
        </div>
      }
      user={{ name: '見本 太郎' }}
      userMenuItems={[
        { label: '設定', onClick: () => go('/preferences') },
        { label: 'パスワードの変更', onClick: () => go('/password') },
        {
          label: theme === 'dark' ? 'ライトテーマにする' : 'ダークテーマにする',
          onClick: () => setTheme(theme === 'dark' ? 'light' : 'dark'),
        },
        { label: 'English', onClick: () => go('/en') },
        { label: 'ログアウト', onClick: () => go('/logout') },
      ]}
    >
      <Routes>
        <Route path="/" element={<HomePage onOpen={go} />} />
        <Route
          path="/data"
          element={<TablesPage onOpen={(schema, name) => navigate(`/data/${schema}/${encodeURIComponent(name)}`)} />}
        />
        <Route
          path="/data/:schema/:table"
          element={<RecordsPage onDirtyChange={setDirty} onBack={() => go('/data')} />}
        />
        <Route path="/query" element={<QueryPage />} />
        <Route path="/permissions" element={<PermissionsPage />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </AppShell>
  )
}
