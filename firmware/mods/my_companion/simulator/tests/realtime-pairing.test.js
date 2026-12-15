import assert from 'node:assert/strict'
import test from 'node:test'
import { openDeviceChannel } from '../../ai/device-channel.js'
import { audioFormat, controlBytes, parseEvent } from '../../ai/realtime-protocol.js'
import { deviceStore } from '../../app/device-store.js'
import { Pairing, qrVersion } from '../../app/pairing.js'

const ticket = {
  type: 'device.pairing.result',
  requestId: 'r2',
  sessionId: 'sid',
  status: 'PENDING',
  qrUrl: `https://app.example.org/bind?t=${'x'.repeat(43)}`,
  shortCode: '001234',
  expiresAt: 3000,
}
const record = {
  url: 'wss://example.org/api/realtime',
  credentials: { deviceId: 'bot', token: 'z'.repeat(32), notBefore: 0, expiresAt: 5000 },
}
test('Preference round trip, rotation, corrupt storage and erase', () => {
  const data = new Map()
  const prefs = {
    set: (d, k, v) => data.set(d + k, v),
    get: (d, k) => data.get(d + k),
    delete: (d, k) => data.delete(d + k),
  }
  const store = deviceStore(prefs)
  assert.equal(store.load(), null)
  store.save({ ...record, extra: 'ignored' })
  assert.deepEqual(deviceStore(prefs).load(), record)
  const rotated = { ...record, credentials: { ...record.credentials, token: 'r'.repeat(32) } }
  store.save(rotated)
  assert.throws(() => store.save({ ...record, url: 'ws://example.org' }))
  assert.throws(() => store.save({ ...record, credentials: {} }))
  assert.deepEqual(store.load(), rotated)
  for (const corrupt of ['{', '{}', JSON.stringify({ ...record, url: 'wss://u:p@host/' })]) {
    data.set([...data.keys()][0], corrupt)
    assert.equal(store.load(), null)
  }
  assert(store.clear())
  assert.equal(data.size, 0)
})
test('Preference errors are fail closed without exposing values', () => {
  const fail = () => {
    throw new Error(record.credentials.token)
  }
  const store = deviceStore({ set: fail, get: fail, delete: fail })
  assert.equal(store.load(), null)
  assert.throws(() => store.save(record), /^Error: STORAGE_FAILED$/)
  assert.equal(store.clear(), false)
})
function clock() {
  const jobs = new Map()
  return {
    jobs,
    set(fn, ms) {
      jobs.set(fn, ms)
      return fn
    },
    clear(fn) {
      jobs.delete(fn)
    },
    run(ms) {
      const [fn] = [...jobs].find(([, delay]) => delay === ms)
      jobs.delete(fn)
      fn()
    },
  }
}
function fixture() {
  const timer = clock()
  const sent = [],
    results = []
  let events,
    serial = 0
  const channel = openDeviceChannel({
    runtime: {
      timer,
      id: () => `r${++serial}`,
      connect(_url, e) {
        events = e
        return { send: (text) => sent.push(JSON.parse(text)), close() {} }
      },
    },
    url: record.url,
    limits: { deviceId: 'bot', maxControlBytes: 512, connectionTimeoutMs: 5000, heartbeatMs: 10000 },
    pairing: { onResult: (e) => results.push(e) },
  })
  events.open()
  const receive = (e) => events.message(JSON.stringify(e))
  const ready = (features = ['pairing.v1']) =>
    receive({ type: 'session.ready', requestId: 'r1', sessionId: 'sid', audio: audioFormat, features })
  return { channel, timer, sent, results, ready, receive, events }
}
test('old ready without pairing acknowledgement closes probe without requests', async () => {
  const f = fixture()
  assert(f.sent[0].features.includes('pairing.v1'))
  assert.equal(f.sent[0].mode, 'pairing')
  f.ready(null)
  assert.equal(await f.channel.closed, 'UNSUPPORTED')
  assert.equal(f.sent.length, 1)
  assert.equal(f.timer.jobs.size, 0)
})
test('only acknowledged and correlated messages reach UI, refresh is single flight and heartbeat is bounded', async () => {
  const f = fixture()
  f.ready()
  await f.channel.ready
  assert.equal(f.sent[1].type, 'device.pairing.request')
  assert.equal(f.channel.refresh(), false)
  f.receive(ticket)
  assert.deepEqual(f.results, [ticket])
  assert(f.channel.refresh())
  assert.notEqual(f.sent[1].requestId, f.sent[2].requestId)
  f.receive({ ...ticket, requestId: f.sent[2].requestId })
  for (const status of ['BOUND', 'UNBOUND', 'DISABLED']) f.receive({ type: ticket.type, sessionId: 'sid', status })
  assert.equal(f.results.length, 5)
  f.timer.run(10000)
  f.receive({ type: 'session.pong', sessionId: 'sid', sequence: 1 })
  f.timer.run(10000)
  f.timer.run(10000)
  assert.equal(await f.channel.closed, 'HEARTBEAT_TIMEOUT')
  f.receive(ticket)
  assert.equal(f.results.length, 5)
  assert.equal(f.timer.jobs.size, 0)
})
test('strict UTF-8 limit includes JSON envelope and rejects unsupported or malformed results', async () => {
  const raw = JSON.stringify(ticket)
  assert.throws(() => parseEvent(raw, 512))
  assert.throws(() => parseEvent(raw, controlBytes(raw), ['pairing.v1']))
  assert.equal(controlBytes('你好🎉'), Buffer.byteLength('你好🎉'))
  for (const change of [
    { requestId: 'old' },
    { sessionId: 'old' },
    { shortCode: 123456 },
    { qrUrl: 'http://app/bind?t=x' },
    { type: 'other' },
    { status: 'OTHER' },
    { status: 'BOUND' },
    { expiresAt: 1.5 },
  ]) {
    const f = fixture()
    f.ready()
    f.receive({ ...ticket, ...change })
    assert.equal(await f.channel.closed, 'INVALID_PROTOCOL')
    assert.deepEqual(f.results, [])
  }
  const f = fixture()
  f.ready()
  f.receive({ type: 'session.pong', sessionId: 'sid', sequence: 1, padding: '测'.repeat(155) })
  assert.equal(await f.channel.closed, 'INVALID_PROTOCOL')
})
test('pending request times out, QR uses minimum M byte capacity', async () => {
  const f = fixture()
  f.ready()
  f.timer.run(5000)
  assert.equal(await f.channel.closed, 'TIMEOUT')
  assert.equal(qrVersion(ticket.qrUrl), 5)
  assert.equal(qrVersion('x'.repeat(85)), 6)
  assert.throws(() => qrVersion('x'.repeat(332)))
})
test('automatic pairing, expiry, refresh, bound return, unbind, reconnect and two-step reset', () => {
  const timer = clock()
  let online = false,
    changed,
    now = 1000,
    display,
    refreshes = 0,
    resets = 0,
    opens = 0
  const page = new Pairing({
    timer,
    now: () => now,
    wifi: {
      isConnected: () => online,
      onStatusChanged: (fn) => {
        changed = fn
        return () => {
          changed = null
        }
      },
    },
    open() {
      opens++
      return {
        closed: new Promise(() => {}),
        close() {},
        refresh() {
          refreshes++
          return true
        },
      }
    },
    render: (...values) => {
      display = values
    },
    reset() {
      resets++
      return true
    },
  })
  page.start(false)
  assert.equal(display[0], 'NO_CREDENTIALS')
  assert.equal(opens, 0)
  page.start(true)
  assert.equal(display[0], 'OFFLINE')
  online = true
  changed()
  page.result(ticket)
  assert.deepEqual(display, ['PENDING', ticket, 2])
  now = 3000
  timer.run(1000)
  assert.equal(display[0], 'EXPIRED')
  assert.equal(display[1], undefined)
  page.refresh()
  assert.equal(refreshes, 1)
  page.result({ status: 'BOUND' })
  timer.run(1500)
  assert.equal(display[0], null)
  page.result({ status: 'UNBOUND' })
  assert.equal(refreshes, 2)
  assert.equal(display[0], 'CONNECTING')
  online = false
  changed()
  online = true
  changed()
  assert.equal(opens, 2)
  page.askReset()
  page.dismiss()
  page.confirmReset()
  assert.equal(resets, 0)
  page.askReset()
  page.confirmReset()
  assert.equal(resets, 1)
  assert.equal(display[0], 'NO_CREDENTIALS')
  page.dispose()
  assert.equal(timer.jobs.size, 0)
  assert.equal(changed, null)
})
