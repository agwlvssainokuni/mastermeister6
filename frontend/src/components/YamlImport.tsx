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
import { Button, Modal, useToast } from 'make-you-chic-ui'
import { useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { call } from '../api/client'
import { FileField } from './FileField'
import { LocatedErrors } from './LocatedErrors'
import { ErrorAlert } from './Status'
import { useSubmit } from './useSubmit'

/** 取込の API が返す、調べた結果のうち共通のもの */
export interface YamlPreview {
  revision: string
  added: number
  changed: number
  removed: number
  unchanged: number
}

export interface YamlImportProps<P extends YamlPreview> {
  /** この後ろに /import/preview と /import を付けて呼ぶ */
  path: string
  title: string
  intro: string
  done: string
  /** 変わるところの一覧など、調べた結果の中身 */
  children: (preview: P) => ReactNode
  onDone: () => void
  onClose: () => void
}

const form = (file: File) => {
  const data = new FormData()
  data.append('file', file)
  return data
}

/** YAML の取込（PRM-031・REC-052）。ファイルを選ぶ → 調べる → 変わるところを見る → 置き換える、の順に進める。 */
export function YamlImport<P extends YamlPreview>(props: YamlImportProps<P>) {
  const { t } = useTranslation()
  const toast = useToast()
  const [file, setFile] = useState<File | null>(null)
  const [preview, setPreview] = useState<P | null>(null)
  const { running, error, run } = useSubmit()
  const errors = error?.problem.errors
  const total = preview === null ? 0 : preview.added + preview.changed + preview.removed

  const check = (chosen: File) =>
    void run(async () => setPreview(await call<P>('POST', `${props.path}/import/preview`, form(chosen))))
  const apply = (chosen: File, { revision }: P) =>
    void run(async () => {
      await call('POST', `${props.path}/import?${new URLSearchParams({ revision })}`, form(chosen))
      toast.show({ message: props.done, variant: 'success' })
      props.onDone()
    })

  return (
    <Modal
      open
      onClose={props.onClose}
      title={props.title}
      size="lg"
      closeLabel={t('common.close')}
      closeOnBackdropClick={false}
    >
      <div className="stack">
        {errors ? <LocatedErrors errors={errors} /> : error && <ErrorAlert error={error} />}
        {preview === null ? (
          <>
            <p>{props.intro}</p>
            <FileField label={t('yaml.file')} accept=".yaml,.yml" onChange={setFile} />
          </>
        ) : (
          <>
            <p>
              {total === 0
                ? t('yaml.noChange')
                : t('yaml.summary', {
                    added: preview.added,
                    changed: preview.changed,
                    removed: preview.removed,
                    unchanged: preview.unchanged,
                  })}
            </p>
            {props.children(preview)}
          </>
        )}
      </div>
      <div className="button-row">
        {preview !== null && (
          <Button
            variant="ghost"
            className="button-row-start"
            disabled={running}
            onClick={() => {
              setPreview(null)
              setFile(null)
            }}
          >
            {t('yaml.other')}
          </Button>
        )}
        <Button variant="secondary" onClick={props.onClose}>
          {t('common.cancel')}
        </Button>
        {preview === null ? (
          <Button disabled={file === null} loading={running} onClick={() => file && check(file)}>
            {t('yaml.check')}
          </Button>
        ) : (
          <Button
            variant="danger"
            disabled={total === 0}
            loading={running}
            onClick={() => file && apply(file, preview)}
          >
            {t('yaml.apply')}
          </Button>
        )}
      </div>
    </Modal>
  )
}
