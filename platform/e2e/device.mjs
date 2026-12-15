import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { EventEmitter, on, once } from 'node:events'
import { createRequire } from 'node:module'
import { decodeAudio, encodeAudio, parseEvent } from '../../firmware/mods/my_companion/ai/realtime-protocol.js'

const WebSocket = createRequire(new URL('../../firmware/mods/my_companion/server/package.json', import.meta.url))('ws')
const features = ['pairing.v1', 'config.push.v1']
export const transcript = '模拟设备问候'
export const reply = '收到问候'

// Only the paid upstream is replaced. Exercise DeviceSession, TurnHistory and the real internal HTTP client.
export class VoiceFixture extends EventEmitter {
  config = { vad: 'manual' }
  connect() {}
  close() {}
  sendAudioChunk(pcm) {
    assert.equal(pcm.length, 640)
    this.received = true
  }
  commitInput() {
    assert.ok(this.received)
    this.received = false
    this.emit('input_transcript_done', { text: transcript })
  }
  createResponse() {
    const responseId = randomBytes(8).toString('hex')
    this.emit('response_started', { responseId })
    this.emit('text_delta', { responseId, delta: reply })
    this.emit('audio_delta', { responseId, pcm: Buffer.alloc(960) })
    this.emit('response_done', { responseId, status: 'completed' })
  }
}

export async function connect(url, ca, deviceId, token, mode) {
  const legacy = mode === 'legacy'
  const ws = new WebSocket(url, {
    ca, rejectUnauthorized: true, handshakeTimeout: 5000,
    headers: {
      'X-Device-Id': deviceId, Authorization: 'Bearer ' + token,
      'X-Device-Nonce': randomBytes(32).toString('base64url'),
      'X-Device-Issued-At': String(Date.now()),
    },
  })
  ws.binaryType = 'arraybuffer'
  await once(ws, 'open')
  const frames = on(ws, 'message', { close: ['close'], signal: AbortSignal.timeout(60000) })
  let sessionId
  function send(type, fields) {
    ws.send(JSON.stringify({ type, sessionId, ...fields }))
  }
  // Consume every frame in order. In particular, never skip an unsolicited event on a v1 connection.
  async function expect(type) {
    const { value, done } = await frames.next()
    assert.ok(!done, 'unexpected disconnect')
    const [data, binary] = value
    if (binary) {
      assert.equal(type, 'pcm')
      return decodeAudio(data, 2, 1920)
    }
    const event = type === 'device.config' ? JSON.parse(data) : parseEvent(data.toString(), 2048, legacy ? [] : features)
    assert.equal(event.type, type)
    if (sessionId) assert.equal(event.sessionId, sessionId)
    return event
  }

  if (legacy) {
    send('device.config.get', { requestId: 'setup' })
    const setup = await expect('device.config')
    assert.equal(setup.requestId, 'setup')
    assert.equal(setup.config.deviceId, deviceId)
  }
  send('session.start', {
    version: 1, requestId: 'start', deviceId,
    ...(!legacy && { features, maxControlBytes: 2048 }),
    ...(mode === 'pairing' && { mode }),
  })
  const ready = await expect('session.ready')
  sessionId = ready.sessionId
  assert.equal(ready.requestId, 'start')
  assert.deepEqual(ready.features, legacy ? undefined : features)

  return {
    expect, sessionId,
    async ticket() {
      send('device.pairing.request', { requestId: 'bind' })
      const ticket = await expect('device.pairing.result')
      assert.equal(ticket.status, 'PENDING')
      assert.equal(ticket.requestId, 'bind')
      assert.ok(ticket.expiresAt > Date.now())
      const qr = new URL(ticket.qrUrl)
      assert.equal(qr.origin, 'https://app.example.org')
      return { token: qr.searchParams.get('t') }
    },
    async ping(sequence) {
      send('session.ping', { sequence })
      assert.equal((await expect('session.pong')).sequence, sequence)
    },
    async turn(turnId) {
      send('input.begin', { turnId })
      ws.send(encodeAudio(1, turnId, 1, new ArrayBuffer(640), 1280))
      send('audio.input.commit', { turnId, sequence: 1 })
      assert.equal((await expect('response.begin')).turnId, turnId)
      assert.equal((await expect('response.text.delta')).delta, reply)
      const audio = await expect('pcm')
      assert.equal(audio.turnId, turnId)
      assert.equal(audio.pcm.byteLength, 960)
      assert.equal((await expect('response.done')).turnId, turnId)
    },
    async close() {
      const closed = once(ws, 'close')
      ws.close()
      await closed
      assert.ok((await frames.next()).done, 'unexpected extra message')
    },
  }
}
