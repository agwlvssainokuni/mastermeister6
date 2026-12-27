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
import { Button, Card, FormField, TextInput } from 'make-you-chic-ui'
import { useEffect, useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Navigate, useSearchParams } from 'react-router'
import { login } from '../api/client'
import { toApiError, type ApiError } from '../api/problem'
import { safeNext, useSession } from '../app/session'
import { fieldText } from '../components/problemText'
import { ErrorAlert, Loading } from '../components/Status'
import { changeLanguage, currentLanguage } from '../i18n'

export function LoginPage() {
  const { t } = useTranslation()
  const session = useSession()
  const [params] = useSearchParams()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [running, setRunning] = useState(false)
  const [error, setError] = useState<ApiError>()

  useEffect(() => {
    document.title = `${t('login.title')} - ${t('app.name')}`
  }, [t])

  if (session.status === 'starting') return <Loading />
  if (session.status === 'signed-in') return <Navigate to={safeNext(params.get('next'))} replace />

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setRunning(true)
    setError(undefined)
    try {
      await login(email, password)
    } catch (cause) {
      setError(toApiError(cause))
      setPassword('')
      setRunning(false)
    }
  }

  return (
    <main className="standalone">
      <h1>{t('app.name')}</h1>
      <Card>
        {/* 入力の確かめはサーバーの理由で示す。ブラウザの吹き出しは使わない */}
        <form className="stack" noValidate onSubmit={(event) => void submit(event)}>
          {error && error.problem.code !== 'VALIDATION_FAILED' && <ErrorAlert error={error} />}
          <FormField label={t('login.email')} error={fieldText(error, 'email', t)}>
            <TextInput type="email" autoComplete="username" value={email} onChange={setEmail} />
          </FormField>
          <FormField label={t('login.password')} error={fieldText(error, 'password', t)}>
            <TextInput type="password" autoComplete="current-password" value={password} onChange={setPassword} />
          </FormField>
          <Button type="submit" loading={running}>
            {t('login.submit')}
          </Button>
        </form>
      </Card>
      <div>
        <button
          type="button"
          className="link-button"
          onClick={() => changeLanguage(currentLanguage() === 'ja' ? 'en' : 'ja')}
        >
          {t('shell.otherLanguage')}
        </button>
      </div>
    </main>
  )
}
