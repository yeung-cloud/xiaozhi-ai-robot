import assert from 'node:assert/strict'
import { createHash, randomUUID } from 'node:crypto'
import { once } from 'node:events'
import http from 'node:http'
import test from 'node:test'
import { setTimeout as delay } from 'node:timers/promises'
import { openDeviceChannel } from '../../ai/device-channel.js'
import { realtimeOptions } from '../../ai/realtime-config.js'
import { createProviderFactory } from '../config.js'
import { PlatformDeviceRegistry } from '../device-registry.js'
import { createDeviceRuntime } from '../node-runtime.js'
import { AIServer } from '../server.js'
import { configPush } from '../session-config.js'

function snapshot(version = 1, status = 'BOUND') {
  return {
    status,
    version,
    config: {
      nickname: 'private',
      persona: { name: '小智', prompt: '请用短句回答', language: 'zh-CN', greeting: '早上好' },
      voice: { provider: 'apiyi', voiceId: 'Tina' },
      audio: { volume: 30 },
      face: { preset: 'SLEEPY', colors: { primary: '#aabbcc', secondary: '#102030' } },
    },
  }
}
async function waitFor(condition) {
  const deadline = Date.now() + 5000
  while (!condition()) {
    assert(Date.now() < deadline, 'timed out')
    await delay(10)
  }
}

async function fixture(t) {
  const token = randomUUID(),
    service = randomUUID()
  const state = { reads: 0, current: snapshot(), providers: [], presence: [], logs: [], messages: [] }
  const api = http.createServer(async (req, res) => {
    assert.equal(req.headers.authorization, `Bearer ${service}`)
    res.setHeader('content-type', 'application/json')
    switch (req.url) {
      case '/internal/devices/bot/credentials':
        return res.end(
          JSON.stringify({
            deviceId: 'bot',
            requireNonce: true,
            credentials: [
              {
                tokenHash: createHash('sha256').update(token).digest('hex'),
                notBefore: 0,
                expiresAt: Date.now() + 60000,
              },
            ],
          }),
        )
      case '/internal/devices/bot/presence': {
        let data = ''
        for await (const chunk of req) data += chunk
        state.presence.push(JSON.parse(data))
        return res.end()
      }
      case '/internal/devices/bot/config':
        state.reads++
        if (!state.current) res.writeHead(503)
        return res.end(JSON.stringify(state.current))
      case '/internal/devices/bot/pairing-sessions':
        if (state.current.status === 'BOUND') {
          res.writeHead(409)
          return res.end(JSON.stringify({ code: 'DEVICE_BOUND' }))
        }
        return res.end(
          JSON.stringify({
            qrUrl: `https://app.example.org/bind?t=${'x'.repeat(43)}`,
            shortCode: '012345',
            expiresAt: Date.now() + 30000,
          }),
        )
      default:
        assert.fail(req.url)
    }
  })
  api.listen(0, '127.0.0.1')
  await once(api, 'listening')
  const registry = new PlatformDeviceRegistry({ baseUrl: `http://127.0.0.1:${api.address().port}`, token: service })
  const create = createProviderFactory({ AI_REALTIME_INSTRUCTIONS: 'fallback', AI_REALTIME_VOICE: 'Fallback' })
  const server = await new AIServer({
    registry,
    port: 0,
    log: (item) => state.logs.push(item),
    providerFactory(identity) {
      const provider = create(identity)
      provider.connect = async () => {}
      state.providers.push(provider.config)
      return provider
    },
  }).start()
  t.after(async () => {
    await server.close()
    api.close()
  })
  const limits = realtimeOptions({ deviceId: 'bot', maxControlBytes: 512 })
  const runtime = createDeviceRuntime(() => ({ deviceId: 'bot', token }))
  const connect = runtime.connect
  runtime.connect = (url, events, options) =>
    connect(
      url,
      {
        ...events,
        message(text) {
          assert(Buffer.byteLength(text) < limits.maxControlBytes)
          state.messages.push(JSON.parse(text))
          events.message(text)
        },
      },
      options,
    )
  async function voice(features) {
    const messages = []
    const socket = runtime.connect(
      server.url,
      {
        open() {
          socket.send(
            JSON.stringify({
              type: 'session.start',
              version: 1,
              requestId: 'start',
              deviceId: 'bot',
              features,
              maxControlBytes: 512,
              voiceId: 'untrusted',
            }),
          )
        },
        message: (text) => messages.push(JSON.parse(text)),
        close() {},
        error: (code) => assert.fail(code),
      },
      limits,
    )
    await waitFor(() => messages.length > 0)
    const ready = messages[0]
    assert.equal(ready.type, 'session.ready')
    return {
      messages,
      ready,
      ping: () => socket.send(JSON.stringify({ type: 'session.ping', sequence: 1, sessionId: ready.sessionId })),
      async stop() {
        socket.close()
        await waitFor(() => !server.sessions.size)
      },
    }
  }
  return { state, voice, options: { runtime, limits, url: server.url } }
}

test('legacy voice clients receive only v1 ready/pong, platform settings are fresh on every provider session', async (t) => {
  const { state, voice } = await fixture(t)
  const old = await voice()
  assert.equal(old.ready.features, undefined)
  state.current.config.persona.prompt = '更新后的提示'
  state.current.config.voice.voiceId = 'NewVoice'
  state.current.version++
  old.ping()
  await waitFor(() => old.messages.length > 1)
  assert.deepEqual(
    old.messages.map((e) => e.type),
    ['session.ready', 'session.pong'],
  )
  assert.equal(state.reads, 1)
  assert.equal(state.providers[0].voice, 'Tina')
  assert.match(state.providers[0].instructions, /请用短句回答/)
  await old.stop()
  const next = await voice(['config.push.v1'])
  await waitFor(() => next.messages.length > 1)
  assert.equal(state.providers[1].voice, 'NewVoice')
  assert.match(state.providers[1].instructions, /更新后的提示/)
  assert.deepEqual(next.ready.features, ['config.push.v1'])
  assert.equal(next.messages[1].type, 'device.config.push')
  assert(!JSON.stringify([state.messages, state.logs]).includes('更新后的提示'))
  await next.stop()
  state.current = null
  const fallback = await voice()
  assert.equal(state.providers[2].instructions, 'fallback')
  await fallback.stop()
})

test('authenticated device channel syncs initial settings, binding then config, updates and unbind reset without voice', async (t) => {
  const { state, options } = await fixture(t)
  state.current = snapshot(0, 'UNBOUND')
  const events = []
  const channel = openDeviceChannel({
    ...options,
    pairing: {
      onResult: (event) => events.push(event.status),
      onConfig: (config) => events.push(config.audio.volume),
    },
  })
  t.after(() => channel.close())
  await channel.ready
  await waitFor(() => events.includes('PENDING') && events.includes(30))
  assert(state.presence.some((value) => value.maxControlBytes === 512))
  state.current = snapshot(1)
  state.current.config.audio.volume = 83
  await waitFor(() => events.includes(83))
  assert.deepEqual(events.slice(-2), ['BOUND', 83])
  state.current.version = 2
  state.current.config.audio.volume = 0
  await waitFor(() => events.includes(0))
  state.current = snapshot(3, 'UNBOUND')
  state.current.config.audio.volume = 50
  await waitFor(() => events.includes(50))
  assert.deepEqual(events.slice(-2), ['UNBOUND', 50])
  assert.equal(state.providers.length, 0)
  assert.equal(JSON.stringify(state.messages).includes('请用短句回答'), false)
})

test('config projection omits every private field and the complete UTF-8 frame must fit strictly', () => {
  const value = snapshot()
  value.config.audio.secret = 'private'
  const push = configPush('sid', value, 512)
  assert.deepEqual(push.config, { audio: { volume: 30 }, face: value.config.face })
  assert.throws(() => configPush('sid', value, Buffer.byteLength(JSON.stringify(push))), /MESSAGE_TOO_LARGE/)
  value.config.face.preset = 'bad'
  assert.throws(() => configPush('sid', value, 512))
})

test('env does not acknowledge push even for a capable voice client', async (t) => {
  const token = randomUUID()
  const create = createProviderFactory({})
  const server = await new AIServer({
    port: 0,
    devices: [{ deviceId: 'bot', tokens: [token] }],
    providerFactory(identity) {
      const provider = create(identity)
      provider.connect = async () => {}
      return provider
    },
  }).start()
  t.after(() => server.close())
  const runtime = createDeviceRuntime(() => ({ deviceId: 'bot', token }))
  const messages = []
  const socket = runtime.connect(
    server.url,
    {
      open() {
        socket.send(
          JSON.stringify({
            type: 'session.start',
            version: 1,
            deviceId: 'bot',
            requestId: 'env',
            features: ['config.push.v1', 'pairing.v1'],
          }),
        )
      },
      message(text) {
        const event = JSON.parse(text)
        messages.push(event)
        if (event.type === 'session.ready')
          socket.send(JSON.stringify({ type: 'session.ping', sessionId: event.sessionId, sequence: 1 }))
      },
      error: (code) => assert.fail(code),
      close() {},
    },
    realtimeOptions(),
  )
  t.after(() => socket.close())
  await waitFor(() => messages.length >= 2)
  assert.deepEqual(
    messages.map((m) => m.type),
    ['session.ready', 'session.pong'],
  )
  assert.equal(messages[0].features, undefined)
})
