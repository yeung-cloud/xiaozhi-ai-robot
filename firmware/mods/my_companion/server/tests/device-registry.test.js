import assert from 'node:assert/strict'
import { createHash, randomUUID } from 'node:crypto'
import { once } from 'node:events'
import http from 'node:http'
import test from 'node:test'
import WebSocket from 'ws'
import { serverEnvironment } from '../config.js'
import { PlatformDeviceRegistry } from '../device-registry.js'
import { AIServer } from '../server.js'

const token = randomUUID()
const secret = randomUUID()
const headers = { 'x-device-id': 'bot', authorization: `Bearer ${token}` }
const record = {
  deviceId: 'bot',
  requireNonce: true,
  credentials: [
    {
      tokenHash: createHash('sha256').update(token).digest('hex'),
      notBefore: 0,
      expiresAt: Date.now() + 60000,
    },
  ],
}

async function fixture(t) {
  const state = { record, requests: 0, reports: [] }
  const api = http.createServer(async (req, res) => {
    assert.equal(req.headers.authorization, `Bearer ${secret}`)
    if (req.url === '/internal/devices/bot/credentials') {
      state.requests++
      res.writeHead(state.record ? 200 : 503)
      res.end(JSON.stringify(state.record))
    } else {
      assert.equal(req.url, '/internal/devices/bot/presence')
      let body = ''
      for await (const chunk of req) body += chunk
      state.reports.push(JSON.parse(body))
      res.end()
    }
  })
  api.listen(0, '127.0.0.1')
  await once(api, 'listening')
  t.after(() => api.close())
  state.baseUrl = `http://127.0.0.1:${api.address().port}`
  return state
}

test('default and explicit env use legacy credentials without contacting platform', async (t) => {
  for (const mode of [undefined, 'env']) {
    const options = serverEnvironment({
      DEVICE_REGISTRY_MODE: mode,
      DEVICE_CREDENTIALS_JSON: JSON.stringify([{ deviceId: 'bot', tokens: [token] }]),
    })
    const server = await new AIServer({ ...options, port: 0 }).start()
    t.after(() => server.close())
    const ws = new WebSocket(server.url, { headers })
    await once(ws, 'open')
    ws.close()
    await once(ws, 'close')
  }
  assert.throws(() => serverEnvironment({ DEVICE_REGISTRY_MODE: 'unknown' }))
  assert.throws(() =>
    serverEnvironment({ DEVICE_REGISTRY_MODE: 'platform', PLATFORM_BASE_URL: 'http://127.0.0.1:8080' }),
  )
})

test('platform coalesces fetches, preserves nonce replay protection and fails closed after TTL', async (t) => {
  const api = await fixture(t)
  let now = Date.now()
  const registry = new PlatformDeviceRegistry({ baseUrl: api.baseUrl, token: secret, now: () => now })
  const [identity] = await Promise.all([registry.authenticate(headers), registry.authenticate(headers)])
  assert.equal(api.requests, 1)
  const admission = { 'x-device-nonce': randomUUID(), 'x-device-issued-at': String(now) }
  assert.equal(registry.acceptConnection(identity, {}), false)
  assert.equal(registry.acceptConnection(identity, admission), true)
  now += 10000
  assert(await registry.refresh(identity))
  assert.equal(registry.acceptConnection(identity, admission), false)
  api.record = null
  assert(await registry.authenticate(headers))
  assert.equal(api.requests, 2)
  now += 10000
  assert.equal(await registry.authenticate(headers), null)
  api.record = { ...record, deviceId: 'other' }
  assert.equal(await registry.authenticate(headers), null)
  api.record = { ...record, requireNonce: false }
  assert.equal(await registry.authenticate(headers), null)
})

test('platform mode authenticates HTTP, disconnects revoked WS and reports presence in order', {
  timeout: 5000,
}, async (t) => {
  const api = await fixture(t)
  const { registry } = serverEnvironment({
    DEVICE_REGISTRY_MODE: 'platform',
    PLATFORM_INTERNAL_TOKEN: secret,
    PLATFORM_BASE_URL: api.baseUrl,
    DEVICE_CREDENTIALS_JSON: 'invalid',
  })
  registry.ttlMs = 150
  const server = await new AIServer({ registry, port: 0 }).start()
  t.after(() => server.close())
  const url = `http://127.0.0.1:${server.port}/api/device/config`
  assert.equal((await fetch(url, { headers })).status, 200)
  const ws = new WebSocket(server.url, {
    headers: { ...headers, 'x-device-nonce': randomUUID(), 'x-device-issued-at': String(Date.now()) },
  })
  await once(ws, 'open')
  api.record = { ...record, credentials: [] }
  await once(ws, 'close')
  await server.close()
  assert.equal(api.reports[0].online, true)
  assert.equal(api.reports.at(-1).online, false)
  assert.equal(api.reports[0].ip, '127.0.0.1')
})
