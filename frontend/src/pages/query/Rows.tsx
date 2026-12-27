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
import { Button, Icon } from 'make-you-chic-ui'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import type { Keyed } from './builder'

/** 1行の中の欄。size で幅を決める */
export function Cell({ size, children }: { size?: 'fn' | 'operator' | 'alias' | 'kind'; children: ReactNode }) {
  return <div className={`query-cell${size ? ` query-cell--${size}` : ''}`}>{children}</div>
}

export interface RowsProps<T> {
  items: Keyed<T>[]
  onChange: (items: Keyed<T>[]) => void
  /** 外したときの扱いを、並びから除くだけでは済まないときに決める */
  onRemove?: (id: number) => void
  render: (item: Keyed<T>, index: number, update: (patch: Partial<T>) => void) => ReactNode
  /** その行の誤り。無ければ空 */
  problemsOf: (index: number) => string[]
  addLabel: string
  onAdd: () => void
  extra?: ReactNode
  empty: string
}

/** 1項目1行の並び（QRY-020）。順番を入れ替え、外すことができる。 */
export function Rows<T>(props: RowsProps<T>) {
  const { t } = useTranslation()
  const { items } = props
  const move = (index: number, by: number) => {
    const next = [...items]
    const [item] = next.splice(index, 1)
    if (item) next.splice(index + by, 0, item)
    props.onChange(next)
  }
  const remove = (id: number) => {
    if (props.onRemove) props.onRemove(id)
    else props.onChange(items.filter((item) => item.id !== id))
  }
  return (
    <div className="query-items">
      {items.length === 0 && <span className="muted">{props.empty}</span>}
      {items.map((item, index) => (
        <div key={item.id} className="query-item" role="group" aria-label={t('query.rowOf', { n: index + 1 })}>
          <div className="query-item-fields">
            {props.render(item, index, (patch) =>
              props.onChange(items.map((entry) => (entry.id === item.id ? { ...entry, ...patch } : entry))),
            )}
          </div>
          <div className="query-item-actions">
            <Button
              size="sm"
              variant="ghost"
              aria-label={t('query.up')}
              disabled={index === 0}
              onClick={() => move(index, -1)}
            >
              <Icon name="chevron-up" size={14} />
            </Button>
            <Button
              size="sm"
              variant="ghost"
              aria-label={t('query.down')}
              disabled={index === items.length - 1}
              onClick={() => move(index, 1)}
            >
              <Icon name="chevron-down" size={14} />
            </Button>
            <Button size="sm" variant="ghost" aria-label={t('query.remove')} onClick={() => remove(item.id)}>
              <Icon name="close" size={14} />
            </Button>
          </div>
          {props.problemsOf(index).length > 0 && (
            <span className="query-item-problem">{props.problemsOf(index).join(' ')}</span>
          )}
        </div>
      ))}
      <div className="query-item">
        <Button size="sm" variant="secondary" onClick={props.onAdd}>
          {props.addLabel}
        </Button>
        {props.extra}
      </div>
    </div>
  )
}
