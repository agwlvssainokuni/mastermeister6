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
import { Icon, type IconName } from 'make-you-chic-ui'

interface Entry {
  path: string
  title: string
  icon: IconName
  text: string
}

const BUSINESS: Entry[] = [
  {
    path: '/data',
    title: 'データ',
    icon: 'table',
    text: 'テーブルを選んで、行を探す・直す・追加する。CSV の出力と取込もここから。',
  },
  {
    path: '/query',
    title: 'クエリ',
    icon: 'search',
    text: 'テーブルと列を選んで SQL を組み立てる。手で書いて実行することもできる。',
  },
  { path: '/saved-queries', title: '保存クエリ', icon: 'folder', text: '名前を付けて保存した SQL を実行する。' },
  { path: '/history', title: '実行の履歴', icon: 'list', text: '前に実行した SQL を確かめる・もう一度使う。' },
]

const ADMIN: Entry[] = [
  {
    path: '/users',
    title: '利用者と招待',
    icon: 'users',
    text: '利用者を招待する。管理者にする、止める、ロックを解く。',
  },
  { path: '/connections', title: '接続', icon: 'settings', text: '対象の DB を登録し、テーブルの構造を取り込む。' },
  {
    path: '/permissions',
    title: '権限',
    icon: 'shield',
    text: '利用者とグループが、どのテーブルのどの列を使えるかを決める。',
  },
  { path: '/audit', title: '監査', icon: 'view', text: 'だれが、いつ、何をしたかを調べる。' },
]

export function HomePage({ onOpen }: { onOpen: (path: string) => void }) {
  const cards = (entries: Entry[]) => (
    <div className="home-cards">
      {entries.map((entry) => (
        <button key={entry.path} type="button" className="home-card" onClick={() => onOpen(entry.path)}>
          <span className="home-card-title">
            <Icon name={entry.icon} />
            {entry.title}
          </span>
          <span className="mock-muted">{entry.text}</span>
        </button>
      ))}
    </div>
  )
  return (
    <div className="mock-page">
      <h1>ホーム</h1>
      <h2>業務</h2>
      {cards(BUSINESS)}
      <h2>管理</h2>
      {cards(ADMIN)}
    </div>
  )
}
