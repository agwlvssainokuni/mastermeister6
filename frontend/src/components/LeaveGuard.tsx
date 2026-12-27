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
import { Button, Modal } from 'make-you-chic-ui'
import { useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { useBlocker } from 'react-router'

/**
 * 未反映の変更がある間、ほかの画面へ移る前に確かめる（REC-020）。
 *
 * @param stays 移る先が、同じ編集を続けられる場所か（ページや絞り込みを変えただけなど）
 */
export function LeaveGuard({ active, stays }: { active: boolean; stays: (url: URL) => boolean }) {
  const { t } = useTranslation()
  const blocker = useBlocker(
    ({ nextLocation }) =>
      active && !stays(new URL(nextLocation.pathname + nextLocation.search, window.location.origin)),
  )
  useEffect(() => {
    if (!active) return undefined
    // ブラウザを閉じる・読み込み直すときの確かめ。文言はブラウザが決める
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [active])
  if (blocker.state !== 'blocked') return null
  return (
    <Modal
      open
      onClose={() => blocker.reset()}
      title={t('leave.title')}
      size="sm"
      role="alertdialog"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <p>{t('leave.text')}</p>
      <div className="button-row">
        <Button variant="secondary" onClick={() => blocker.reset()}>
          {t('leave.stay')}
        </Button>
        <Button variant="danger" onClick={() => blocker.proceed()}>
          {t('leave.discard')}
        </Button>
      </div>
    </Modal>
  )
}
