import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { EventEmitter, once } from 'node:events'
import test from 'node:test'
import WebSocket from 'ws'
import { EnvDeviceRegistry } from '../device-registry.js'
import { AIServer } from '../server.js'

const token = randomUUID()
const ticket = {
  qrUrl: `https://app.example.org/bind?t=${'a'.repeat(43)}`,
  shortCode: '012345',
  expiresAt: Date.now() + 300000,
}
async function fixture(t, start = {}) {
  const state = { calls: 0, polls: 0, providers: 0, status: 'UNBOUND', ticket }
  const registry = new (class extends EnvDeviceRegistry {
    async createPairing(id) {
      state.calls++
      state.id = id
      return state.ticket
    }
    async bindingStatus() {
      state.polls++
      return { status: state.status }
    }
  })([{ deviceId: 'bot', tokens: [token] }])
  const server = await new AIServer({
    registry,
    port: 0,
    providerFactory: () => {
      state.providers++
      return Object.assign(new EventEmitter(), { config: {}, async connect() {}, close() {} })
    },
  }).start()
  t.after(() => server.close())
  const socket = new WebSocket(server.url, { headers: { 'x-device-id': 'bot', authorization: `Bearer ${token}` } })
  await once(socket, 'open')
  const send = (event) => socket.send(JSON.stringify(event))
  const receive = async () => {
    const [bytes] = await once(socket, 'message', { signal: AbortSignal.timeout(4000) })
    assert(bytes.byteLength < (start.maxControlBytes ?? 2048))
    return JSON.parse(bytes)
  }
  send({
    type: 'session.start',
    version: 1,
    deviceId: 'bot',
    requestId: 'start',
    mode: 'pairing',
    features: ['pairing.v1'],
    ...start,
  })
  const ready = await receive()
  const request = (fields = {}) =>
    send({ type: 'device.pairing.request', sessionId: ready.sessionId, requestId: 'r1', ...fields })
  return { state, request, ready, receive, send }
}

test('undeclared features never start polling or emit pairing messages, even for a request', async (t) => {
  const { state, request, send, ready, receive } = await fixture(t, { features: undefined, mode: undefined })
  assert.equal(ready.features, undefined)
  request()
  send({ type: 'session.ping', sessionId: ready.sessionId, sequence: 1 })
  assert.equal((await receive()).type, 'session.pong')
  assert.deepEqual([state.calls, state.polls, state.providers], [0, 0, 1])
})

test('negotiated pairing without voice issues a correlated ticket and notifies bind/unbind', async (t) => {
  const { state, request, ready, receive } = await fixture(t)
  assert.deepEqual(ready.features, ['pairing.v1'])
  request({ deviceId: 'untrusted' })
  const base = { type: 'device.pairing.result', sessionId: ready.sessionId }
  assert.deepEqual(await receive(), { ...base, requestId: 'r1', status: 'PENDING', ...ticket })
  assert.equal(state.id, 'bot')
  assert.equal(state.providers, 0)
  state.status = 'BOUND'
  assert.deepEqual(await receive(), { ...base, requestId: 'r1', status: 'BOUND' })
  state.status = 'UNBOUND'
  assert.deepEqual(await receive(), { ...base, status: 'UNBOUND' })
})

test('pairing rejects malformed and oversize messages in UTF-8 without leaking upstream data', async (t) => {
  const { state, request, receive } = await fixture(t, { mode: undefined, maxControlBytes: 512 })
  request({ requestId: 'bad!' })
  assert.equal((await receive()).code, 'INVALID_REQUEST')
  request({ extra: '测'.repeat(180) })
  assert.equal((await receive()).code, 'MESSAGE_TOO_LARGE')
  assert.equal(state.calls, 0)
  state.ticket = { ...ticket, qrUrl: `https://${'a'.repeat(500)}.org/bind?t=${'a'.repeat(43)}` }
  request()
  assert.equal((await receive()).code, 'MESSAGE_TOO_LARGE')
  state.ticket = { ...ticket, shortCode: '12345' }
  request()
  assert.equal((await receive()).code, 'PAIRING_UNAVAILABLE')
  state.ticket = { ...ticket, secret: token }
  request()
  const result = await receive()
  assert.equal(result.status, 'PENDING')
  assert.equal(result.secret, undefined)
})
