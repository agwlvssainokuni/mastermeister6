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
import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import { ja } from '../../i18n/ja'

/** サーバーの enum の名前。Java のソースから読む */
function names(path: string): string[] {
  const source = readFileSync(`../backend/src/main/java/cherry/mastermeister/${path}`, 'utf8')
  const body = source.slice(source.indexOf('enum '))
  return [...body.matchAll(/^ {4}([A-Z][A-Z_]+)(?:\(.*\))?[,;]?$/gm)].map((match) => match[1]!)
}

it('監査の種類のすべてに、名前がある（UI-010・UI-030）', () => {
  const types = names('audit/AuditType.java')
  expect(types.length).toBeGreaterThan(40)
  expect(Object.keys(ja.audit.types).toSorted()).toEqual(types.toSorted())
})

it('失敗の理由になるエラーと、断る理由のすべてに、名前がある', () => {
  const reasons = [...names('query/sql/Rejection.java'), ...names('connection/dialect/ConnectFailure.java')]
  expect(reasons.length).toBeGreaterThan(10)
  expect(reasons.filter((reason) => !Object.hasOwn(ja.audit.reasons, reason))).toEqual([])
})
