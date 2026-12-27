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
import { Select } from 'make-you-chic-ui'
import { useTranslation } from 'react-i18next'
import type { Language } from '../i18n'

/** 言語の選択。FormField の中に置くため、受け取った属性（id など）をそのまま渡す。 */
export function LanguageSelect({ value, onChange, ...rest }: { value: Language; onChange: (value: Language) => void }) {
  const { t } = useTranslation()
  return (
    <Select
      {...rest}
      value={value}
      options={(['ja', 'en'] as const).map((language) => ({
        value: language,
        label: t(`profile.languages.${language}`),
      }))}
      onChange={(next) => onChange(next as Language)}
    />
  )
}
