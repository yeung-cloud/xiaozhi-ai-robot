import assert from 'node:assert/strict'
import test from 'node:test'
import { Emotion } from 'face-state'
import { openDeviceChannel } from '../../ai/device-channel.js'
import { audioFormat, parseEvent } from '../../ai/realtime-protocol.js'
import { RealtimeSession } from '../../ai/realtime-session.js'
import { AudioOutput } from '../../hardware/audio-output.js'
import { FaceController } from '../../hardware/face.js'
import { timer } from '../runtime.js'

const push = {
  type: 'device.config.push',
  sessionId: 'sid',
  version: 2,
  config: {
    audio: { volume: 25 },
    face: { preset: 'SLEEPY', colors: { primary: '#FF8001', secondary: '#0123ab' } },
  },
}
const features = ['pairing.v1', 'config.push.v1']
const ready = { type: 'session.ready', sessionId: 'sid', requestId: 'r1', audio: audioFormat, features }

test('config parser requires explicit capability, exact whitelist, integer ranges and byte budget', () => {
  const raw = JSON.stringify(push)
  assert.deepEqual(parseEvent(raw, 512, features), push)
  assert.throws(() => parseEvent(raw, 512, ['pairing.v1']))
  assert.throws(() => parseEvent(raw, Buffer.byteLength(raw), features))
  for (const mutate of [
    (x) => {
      x.version = -1
    },
    (x) => {
      x.version = 1.5
    },
    (x) => {
      x.config.persona = { prompt: 'private' }
    },
    (x) => {
      x.config.audio.volume = '25'
    },
    (x) => {
      x.config.audio.volume = 101
    },
    (x) => {
      x.config.audio.volume = -1
    },
    (x) => {
      x.config.face.preset = 'constructor'
    },
    (x) => {
      x.config.face.colors.secondary = 'red'
    },
    (x) => {
      x.config.face.colors.extra = '#ffffff'
    },
    (x) => {
      x.config.face = null
    },
  ]) {
    const value = structuredClone(push)
    mutate(value)
    assert.throws(() => parseEvent(JSON.stringify(value), 512, features))
  }
})

function wire() {
  const sent = []
  let events,
    serial = 0
  const runtime = {
    timer,
    now: Date.now,
    elapsed: (a, b) => b - a,
    id: () => `r${++serial}`,
    connect(_url, e) {
      events = e
      return { send: (text) => sent.push(JSON.parse(text)), close() {} }
    },
  }
  return { runtime, sent, open: () => events.open(), message: (e) => events.message(JSON.stringify(e)) }
}
test('pairing-only acknowledgement does not permit config even when the device offered both', async () => {
  const w = wire()
  const channel = openDeviceChannel({
    url: 'wss://example.org/api/realtime',
    runtime: w.runtime,
    limits: { deviceId: 'bot', maxControlBytes: 512, connectionTimeoutMs: 5000, heartbeatMs: 10000 },
    pairing: { onConfig: () => assert.fail(), onResult: () => {} },
  })
  w.open()
  assert(w.sent[0].features.includes('config.push.v1'))
  w.message({ ...ready, features: ['pairing.v1'] })
  w.message(push)
  assert.equal(await channel.closed, 'INVALID_PROTOCOL')
})
test('voice negotiates only implemented features, ignores stale config and preserves v1 invalid message threshold', () => {
  const w = wire(),
    applied = []
  const session = new RealtimeSession({
    options: { deviceId: 'bot' },
    runtime: w.runtime,
    wifi: { isConnected: () => true, onStatusChanged: () => () => {} },
    input: { start() {}, stop() {}, dispose() {} },
    output: { stop() {}, dispose() {} },
    onConfig: (c) => applied.push(c.audio.volume),
  })
  try {
    session.start()
    w.open()
    assert.deepEqual(w.sent[0].features, ['config.push.v1'])
    w.message(ready)
    w.message(push)
    w.message(push)
    w.message({ ...push, version: 1 })
    w.message({ ...push, version: 3, sessionId: 'previous' })
    assert.deepEqual(applied, [25])
    for (let i = 0; i < 2; i++) w.message({ type: 'unrecognized', sessionId: 'sid' })
    assert.equal(session.status, 'CONNECTED')
    w.message({ type: 'unrecognized', sessionId: 'sid' })
    assert.equal(session.metrics.protocolErrors, 3)
    assert.notEqual(session.status, 'CONNECTED')
  } finally {
    session.dispose()
  }
})
test('face palette is decoded to RGB and the configured idle preset returns after conversation', () => {
  const colors = [],
    emotions = []
  const face = new FaceController(
    { setColor: (...args) => colors.push(args), setEmotion: (value) => emotions.push(value) },
    { debug() {} },
  )
  face.configure(push.config.face)
  face.apply('speaking')
  face.apply('neutral')
  assert.deepEqual(colors, [
    ['primary', 255, 128, 1],
    ['secondary', 1, 35, 171],
  ])
  assert.deepEqual(emotions, [Emotion.SLEEPY, Emotion.HAPPY, Emotion.SLEEPY])
})
test('volume changes coalesce at playback boundaries and survive a native output restart', () => {
  const volumes = []
  class Out {
    callback
    static Volume = 'volume'
    static Callback = 'callback'
    enqueue(_, action, value) {
      if (action === Out.Volume) volumes.push(value)
      if (action === Out.Callback) this.callback(value)
    }
    start() {}
    stop() {}
    close() {}
  }
  const output = new AudioOutput(Out)
  const write = () => output.write(new ArrayBuffer(2), () => {})
  assert.throws(() => output.setVolume(101))
  output.setVolume(push.config.audio.volume)
  write()
  output.setVolume(100)
  output.setVolume(0)
  write()
  write()
  output.stop()
  write()
  output.dispose()
  assert.deepEqual(volumes, [64, 0, 0])
})
