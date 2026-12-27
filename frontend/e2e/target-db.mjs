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
// 対象DB の見本。H2 をサーバーとして起動し、seed.sql を流す。
import { spawn, spawnSync } from 'node:child_process'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const jar = process.env.H2_JAR
const port = process.env.TARGET_PORT
const seed = join(dirname(fileURLToPath(import.meta.url)), 'seed.sql')
// 用意ができてからポートを開けるため、見本は同じ JVM の中で先に作る
const server = spawn('java', ['-cp', jar, 'org.h2.tools.Server', '-tcp', '-tcpPort', port, '-ifNotExists'], {
  stdio: 'inherit',
})
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => server.kill())
server.on('exit', (code) => process.exit(code ?? 0))

const url = `jdbc:h2:tcp://localhost:${port}/mem:sales;DB_CLOSE_DELAY=-1`
const load = () =>
  spawnSync('java', [
    '-cp',
    jar,
    'org.h2.tools.RunScript',
    '-url',
    url,
    '-user',
    'sa',
    '-password',
    'test',
    '-script',
    seed,
  ])
let result = load()
for (let i = 0; i < 20 && result.status !== 0; i++) result = load()
if (result.status !== 0) {
  process.stderr.write(result.stderr)
  server.kill()
}
