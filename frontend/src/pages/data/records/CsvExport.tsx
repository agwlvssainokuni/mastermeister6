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
import { Button, Checkbox, Modal } from 'make-you-chic-ui'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { download } from '../../../api/client'
import { ErrorAlert } from '../../../components/Status'
import { useSubmit } from '../../../components/useSubmit'

export interface CsvExportProps {
  path: string
  /** 今の絞り込みと並びを含む、要求の本文 */
  query: Record<string, unknown>
  table: string
  total: number
  /** 未反映の変更があるか */
  pending: boolean
  onClose: () => void
}

const two = (value: number) => String(value).padStart(2, '0')

/** 例: orders-20261227-0930.csv */
export function csvName(table: string, now: Date): string {
  const date = `${now.getFullYear()}${two(now.getMonth() + 1)}${two(now.getDate())}`
  return `${table}-${date}-${two(now.getHours())}${two(now.getMinutes())}.csv`
}

/** 今の絞り込みの全件を CSV に出力する（REC-040）。 */
export function CsvExport(props: CsvExportProps) {
  const { t } = useTranslation()
  const [guardFormulas, setGuardFormulas] = useState(false)
  const { running, error, run } = useSubmit()
  const save = async () => {
    const done = await run(() =>
      download(props.path, csvName(props.table, new Date()), { ...props.query, guardFormulas }),
    )
    if (done) props.onClose()
  }
  return (
    <Modal
      open
      onClose={props.onClose}
      title={t('records.exportTitle')}
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <div className="stack">
        {error && <ErrorAlert error={error} />}
        <p>{t('records.exportText', { n: props.total.toLocaleString() })}</p>
        {props.pending && <p>{t('records.exportPending')}</p>}
        <Checkbox label={t('records.guardFormulas')} checked={guardFormulas} onChange={setGuardFormulas} />
        <p className="muted">{t('records.guardFormulasHelp')}</p>
      </div>
      <div className="button-row">
        <Button variant="secondary" onClick={props.onClose}>
          {t('common.cancel')}
        </Button>
        <Button loading={running} onClick={() => void save()}>
          {t('records.exportSave')}
        </Button>
      </div>
    </Modal>
  )
}
