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
import { currentLanguage, type Language } from '../i18n'
import { ApiError, toApiError } from './problem'

export type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'

export interface User {
  id: number
  email: string
  displayName: string
  admin: boolean
  language: Language
  theme: 'light' | 'dark' | 'system'
  fontSize: 'sm' | 'md' | 'lg'
  timeZone: string | null
}

/** ログインした状態にする応答 */
export interface SessionBody {
  accessToken: string
  user: User
}

export type SessionState =
  | { status: 'starting' }
  | { status: 'unreachable'; error: ApiError }
  | { status: 'anonymous'; loggedOut: boolean }
  | { status: 'signed-in'; user: User }

// アクセストークンはメモリだけに持つ（AUT-010）
let accessToken: string | null = null
let state: SessionState = { status: 'starting' }
let refreshing: Promise<boolean> | null = null
const listeners = new Set<() => void>()

function setState(next: SessionState): void {
  state = next
  for (const listener of listeners) listener()
}

export function getSession(): SessionState {
  return state
}

export function subscribeSession(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function acceptSession(body: SessionBody): void {
  accessToken = body.accessToken
  setState({ status: 'signed-in', user: body.user })
}

/** 自分の設定を変えた後に、画面の表示へ反映する。 */
export function updateUser(user: User): void {
  setState({ status: 'signed-in', user })
}

function forget(loggedOut: boolean): void {
  accessToken = null
  setState({ status: 'anonymous', loggedOut })
}

async function send(method: Method, path: string, body: unknown, token: string | null, signal?: AbortSignal) {
  const headers: Record<string, string> = { 'Accept-Language': currentLanguage() }
  if (token !== null) headers['Authorization'] = `Bearer ${token}`
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  try {
    return await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), signal })
  } catch (cause) {
    throw ApiError.network(cause)
  }
}

async function refreshUnderLock(): Promise<boolean> {
  for (let attempt = 0; ; attempt++) {
    // 更新は順番に行う。重なりの応答（409）のときだけ、待ってからもう一度送る
    // oxlint-disable-next-line no-await-in-loop
    const response = await send('POST', '/api/auth/session/refresh', undefined, null)
    if (response.ok) {
      // oxlint-disable-next-line no-await-in-loop
      acceptSession((await response.json()) as SessionBody)
      return true
    }
    // oxlint-disable-next-line no-await-in-loop
    const error = await ApiError.from(response)
    if (error.problem.code === 'REFRESH_CONFLICT' && attempt === 0) {
      // oxlint-disable-next-line no-await-in-loop
      await new Promise((resolve) => setTimeout(resolve, 300))
      continue
    }
    if (response.status === 401) {
      forget(false)
      return false
    }
    throw error
  }
}

/** トークンを更新する。同じタブでは1つにまとめ、別のタブとは順番に行う（AUT-013）。 */
function refresh(): Promise<boolean> {
  refreshing ??= (
    'locks' in navigator ? navigator.locks.request('mm-refresh', refreshUnderLock) : refreshUnderLock()
  ).finally(() => {
    refreshing = null
  })
  return refreshing
}

/** 画面を開いたときに、Cookie からログインを引き継ぐ。 */
export async function startSession(): Promise<void> {
  try {
    await refresh()
  } catch (error) {
    setState({ status: 'unreachable', error: toApiError(error) })
  }
}

export async function login(email: string, password: string): Promise<void> {
  const response = await send('POST', '/api/auth/login', { email, password }, null)
  if (!response.ok) throw await ApiError.from(response)
  acceptSession((await response.json()) as SessionBody)
}

export async function logout(): Promise<void> {
  const response = await send('POST', '/api/auth/session/logout', undefined, null)
  if (!response.ok) throw await ApiError.from(response)
  forget(true)
}

/** API を呼ぶ。トークンの期限が切れていたら、更新して1回だけやり直す。 */
export async function call<T>(method: Method, path: string, body?: unknown, signal?: AbortSignal): Promise<T> {
  const used = accessToken
  let response = await send(method, path, body, used, signal)
  if (response.status === 401) {
    const error = await ApiError.from(response)
    if (error.problem.code !== 'AUTHENTICATION_REQUIRED') throw error
    // 待っている間に、ほかの要求が更新を済ませていることがある
    const renewed = accessToken !== null && accessToken !== used
    if (!renewed && !(await refresh())) throw error
    response = await send(method, path, body, accessToken, signal)
    if (response.status === 401) forget(false)
  }
  if (!response.ok) throw await ApiError.from(response)
  return (response.status === 204 ? undefined : await response.json()) as T
}
