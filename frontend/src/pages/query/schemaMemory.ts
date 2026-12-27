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
/** 接続ごとに、前に使ったスキーマを覚える（QRY-001）。覚えられなくても、選び直せばよいだけなので失敗は無視する。 */
const key = (connectionId: string) => `mm-query-schema-${connectionId}`

export function recallSchema(connectionId: string): string | null {
  try {
    return localStorage.getItem(key(connectionId))
  } catch {
    return null
  }
}

export function rememberSchema(connectionId: string, schema: string): void {
  try {
    localStorage.setItem(key(connectionId), schema)
  } catch {
    // 保存を止めているブラウザ
  }
}
