import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { EventEmitter, once } from 'node:events'
import http from 'node:http'
import test from 'node:test'
import { setTimeout as delay } from 'node:timers/promises'
import { PlatformDeviceRegistry } from '../device-registry.js'
import { DeviceSession } from '../device-session.js'
import { TurnHistory } from '../turn-history.js'

test('late ASR is correlated by item, final replaces partial and a cancelled turn cannot leak', async () => {
  const batches = []
  const history = new TurnHistory((items) => batches.push(items), assert.fail)
  history.begin('cancelled')
  history.reply('discard')
  history.begin('one')
  history.transcript({ itemId: 'one', delta: 'partial' })
  history.reply('first')
  history.finish()
  history.begin('two')
  history.transcript({ itemId: 'cancelled', text: 'discard' })
  history.transcript({ itemId: 'one', text: 'final' })
  history.reply('second')
  history.finish()
  history.close()
  await delay(0)
  assert.deepEqual(
    batches.map((batch) => batch.map((m) => m.content)),
    [['final', 'first'], ['second']],
  )
})

test('legacy voice completes before private batch POST, failed writes leave heartbeat and subsequent turns intact', async (t) => {
  const secret = randomUUID()
  const batches = [],
    events = [],
    logs = []
  const api = http.createServer(async (req, res) => {
    assert.equal(req.headers.authorization, `Bearer ${secret}`)
    assert.equal(req.url, '/internal/devices/bot/chat-messages')
    let body = ''
    for await (const chunk of req) body += chunk
    batches.push(JSON.parse(body))
    res.writeHead(503).end('secret-error')
  })
  api.listen(0, '127.0.0.1')
  await once(api, 'listening')
  const registry = new PlatformDeviceRegistry({ baseUrl: `http://127.0.0.1:${api.address().port}`, token: secret })
  registry.deviceConfig = async () => ({
    status: 'BOUND',
    bindingId: 17,
    config: {
      persona: { name: 'bot', prompt: '', language: 'zh-CN', greeting: '' },
      voice: { provider: 'apiyi', voiceId: '' },
    },
  })
  const socket = Object.assign(new EventEmitter(), {
    readyState: 1,
    bufferedAmount: 0,
    send(data) {
      events.push(JSON.parse(data))
    },
    terminate() {},
  })
  const provider = Object.assign(new EventEmitter(), { config: {}, async connect() {}, close() {} })
  const session = new DeviceSession(
    socket,
    { deviceId: 'bot' },
    { registry, providerFactory: () => provider, log: (e) => logs.push(e), onClose() {} },
  )
  t.after(() => {
    session.close()
    api.close()
  })
  await session.connectProvider()
  const sessionId = session.sessionId
  for (const turnId of [1, 2]) {
    session.control({ type: 'input.begin', sessionId, turnId })
    const responseId = `r${turnId}`
    provider.emit('speech_stopped', { itemId: responseId })
    session.input = null
    provider.emit('input_transcript_done', { text: 'secret-in', itemId: responseId })
    provider.emit('response_started', { responseId })
    provider.emit('text_delta', { responseId, delta: 'secret-' })
    provider.emit('text_delta', { responseId, delta: 'out' })
    provider.emit('response_done', { responseId })
    assert.equal(events.at(-1).type, 'response.done')
    for (let i = 0; i < 200 && logs.filter((e) => e.type === 'chat_write_failed').length < turnId; i++) await delay(10)
    assert.equal(batches.length, turnId)
    const batch = batches.at(-1)
    assert.equal(batch.sessionId, sessionId)
    assert.equal(batch.bindingId, 17)
    assert.deepEqual(
      batch.messages.map(({ role, content }) => [role, content]),
      [
        ['USER', 'secret-in'],
        ['ASSISTANT', 'secret-out'],
      ],
    )
    session.control({ type: 'session.ping', sequence: turnId, sessionId })
    assert.equal(events.at(-1).type, 'session.pong')
  }
  assert(!JSON.stringify(logs).includes('secret'))
})
