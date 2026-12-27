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

// 段2 の画面モックの入口。開発のときだけ使い、本番のビルドには含めない。
import '@fontsource/noto-sans-jp/japanese-400.css'
import '@fontsource/noto-sans-jp/japanese-500.css'
import '@fontsource/noto-sans-jp/japanese-600.css'
import '@fontsource/noto-serif-jp/japanese-400.css'
import '@fontsource/noto-serif-jp/japanese-600.css'
import '@fontsource/noto-sans-mono/latin-400.css'
import 'make-you-chic-ui/style.css'
import '../app/app.css'
import '../i18n'
import { ModalStackProvider, ThemeProvider, ToastProvider } from 'make-you-chic-ui'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { HashRouter } from 'react-router'
import { MockApp } from './MockApp'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ThemeProvider>
      <ToastProvider>
        <ModalStackProvider>
          <HashRouter>
            <MockApp />
          </HashRouter>
        </ModalStackProvider>
      </ToastProvider>
    </ThemeProvider>
  </StrictMode>,
)
