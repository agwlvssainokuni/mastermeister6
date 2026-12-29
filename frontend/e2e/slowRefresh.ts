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
import { createServer, request } from 'node:http'
import type { AddressInfo } from 'node:net'

/** 外から済ませられる約束 */
function signal() {
  let resolve!: () => void
  const promise = new Promise<void>((done) => {
    resolve = done
  })
  return { promise, resolve }
}

/**
 * アプリの前に立つ中継。トークンの更新の応答を1つだけ止めて、
 * 「サーバーは処理を終えたが、ブラウザにはまだ届いていない」ところを作る。
 */
export async function slowRefresh(target: string) {
  let hold: { arrived: () => void; released: Promise<void> } | null = null
  const server = createServer((incoming, outgoing) => {
    const { method, url, headers } = incoming
    // Host はそのまま渡す（要求元の確かめは、Host と Origin を比べるため）
    const forwarded = request(new URL(url ?? '/', target), { method, headers }, (response) => {
      const send = () => {
        outgoing.writeHead(response.statusCode ?? 502, response.rawHeaders)
        response.pipe(outgoing)
      }
      if (hold === null || url !== '/api/auth/session/refresh') return send()
      const { arrived, released } = hold
      hold = null
      arrived()
      void released.then(send)
    })
    forwarded.on('error', () => outgoing.destroy())
    incoming.pipe(forwarded)
  })
  await new Promise<void>((resolve) => server.listen(0, resolve))
  return {
    url: `http://localhost:${(server.address() as AddressInfo).port}`,
    /** 次の更新の応答を止める。processed はサーバーが処理を終えたとき。release で応答を流す */
    holdNext() {
      const processed = signal()
      const released = signal()
      hold = { arrived: processed.resolve, released: released.promise }
      return { processed: processed.promise, release: released.resolve }
    },
    close() {
      server.closeAllConnections()
      server.close()
    },
  }
}
