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
import { createContext, useContext } from 'react'
import type { Connection } from '../api/types'
import type { Loaded } from '../api/useApi'

const STORAGE_KEY = 'mm-connection'

export interface CurrentConnection {
  connections: Loaded<Connection[]>
  /** 現在の接続。選んでいないか、使えなければ undefined */
  current: Connection | undefined
}

export const ConnectionContext = createContext<CurrentConnection | null>(null)

export function useConnections(): CurrentConnection {
  const value = useContext(ConnectionContext)
  if (value === null) throw new Error('Shell の中だけで使う')
  return value
}

export function rememberConnection(id: number): void {
  try {
    localStorage.setItem(STORAGE_KEY, String(id))
  } catch {
    // 覚えられないときは、次に開いたときに選び直してもらう
  }
}

/** URL の接続、最後に使った接続、1つしかない接続の順に選ぶ（UI-002）。 */
export function chooseConnection(connections: Connection[], fromUrl: string | undefined): Connection | undefined {
  if (fromUrl !== undefined) return connections.find((connection) => String(connection.id) === fromUrl)
  let stored: string | null = null
  try {
    stored = localStorage.getItem(STORAGE_KEY)
  } catch {
    // 読めないときは、覚えていないものとして扱う
  }
  return (
    connections.find((connection) => String(connection.id) === stored) ??
    (connections.length === 1 ? connections[0] : undefined)
  )
}
