import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { setTimeout as delay } from 'node:timers/promises'
import { serverEnvironment } from '../../firmware/mods/my_companion/server/config.js'
import { AIServer } from '../../firmware/mods/my_companion/server/server.js'
import { connect, reply, transcript, VoiceFixture } from './device.mjs'

const [work, container, api, adminWeb, h5] = process.argv.slice(2)
for (const host of [api, adminWeb, h5]) assert.match(host, /^127\.0\.0\.1:\d+$/)
assert.match(container, /^[a-f0-9]{64}$/)
// Check the target container itself even when invoked separately from run.sh.
execFileSync('docker', ['exec', container, 'sh', '-ec',
  'test "$SPRING_PROFILES_ACTIVE" = dev && test "$MAIL_MODE" = log'], { stdio: 'ignore', timeout: 5000 })
const cert = readFileSync(work + '/cert.pem')
const key = readFileSync(work + '/key.pem')
const { PLATFORM_INTERNAL_TOKEN, ADMIN_BOOTSTRAP_PASSWORD } = process.env
const options = serverEnvironment({
  DEVICE_REGISTRY_MODE: 'platform', PLATFORM_BASE_URL: 'http://' + api, PLATFORM_INTERNAL_TOKEN,
})
const records = []
const gateway = new AIServer({
  ...options, port: 0, tls: { cert, key },
  providerFactory: () => new VoiceFixture(),
  log: record => records.push(record),
})

function client(host, realm) {
  let bearer
  return async (method, path, body, expected = 200) => {
    const res = await fetch('http://' + host + '/api/' + realm + path, {
      method, redirect: 'error', signal: AbortSignal.timeout(8000),
      headers: {
        Origin: realm === 'app' ? 'https://app.example.org' : 'https://admin.example.org',
        'Content-Type': 'application/json',
        ...(bearer && { Authorization: 'Bearer ' + bearer }),
      },
      body: JSON.stringify(body),
    })
    assert.equal(res.status, expected, method + ' ' + path + ' HTTP ' + res.status)
    const text = await res.text()
    const result = text ? JSON.parse(text) : null
    if (result?.accessToken) bearer = result.accessToken
    return result
  }
}

function apiLogs() {
  const result = spawnSync('docker', ['logs', container], { encoding: 'utf8', timeout: 5000 })
  assert.equal(result.status, 0)
  return result.stdout + result.stderr
}

async function login(user, email) {
  // The container is isolated. Never accept a stale code or log the retrieved one.
  const codes = () => [...apiLogs().matchAll(/DEV login code: (\d{6})\b/g)]
  const before = codes().length
  await user('POST', '/auth/email/send-code', { email })
  let next = codes()
  for (let i = 0; i < 10 && next.length === before; i++) {
    await delay(100)
    next = codes()
  }
  assert.equal(next.length, before + 1)
  return user('POST', '/auth/email/login', { email, code: next.at(-1)[1] })
}

const admin = client(adminWeb, 'admin')
const user = client(h5, 'app')
const other = client(h5, 'app')
const deviceId = 'm10-robot'
const path = '/devices/' + deviceId
const config = path + '/config'
const chats = path + '/chats'
const prompt = '仅用于服务端的测试提示词'
let stage
function step(name) {
  stage = name
  console.log('[e2e]', name)
}

async function run() {
  step('验证 nginx 内网隔离与 CORS')
  for (const host of [adminWeb, h5]) {
    for (const route of ['/internal', '/internal/devices/m10-robot/credentials',
      host === h5 ? '/api/admin/me' : '/api/app/me']) {
      const res = await fetch('http://' + host + route, { redirect: 'error' })
      assert.equal(res.status, 404)
    }
  }
  const denied = await fetch('http://' + h5 + '/api/app/auth/wechat/options', {
    headers: { Origin: 'https://untrusted.example.org' },
  })
  assert.equal(denied.status, 403)
  assert.ok(!denied.headers.has('Access-Control-Allow-Origin'))

  step('管理员登录、注册设备、签发凭证')
  const operator = await admin('POST', '/auth/login', { username: 'operator', password: ADMIN_BOOTSTRAP_PASSWORD })
  const { id } = await admin('POST', '/devices', { deviceId, model: 'CoreS3' })
  const { token } = await admin('POST', '/devices/' + id + '/credentials', {})
  const device = mode => connect(gateway.url, cert, deviceId, token, mode)
  step('platform 鉴权、WSS 能力协商、请求配对')
  const wrong = (token[0] === 'A' ? 'B' : 'A') + token.slice(1)
  await assert.rejects(connect(gateway.url, cert, deviceId, wrong, 'pairing'), /Unexpected server response: 401/)
  const pairing = await device('pairing')
  const defaults = await pairing.expect('device.config.push')
  const proof = await pairing.ticket()

  step('dev 邮箱登录、扫码令牌解析与确认')
  const owner = await login(user, 'owner@example.org')
  const preview = await user('POST', '/pairing/resolve', proof)
  assert.equal(preview.suffix, deviceId.slice(-4))
  assert.equal(preview.status, 'UNBOUND')
  assert.equal((await user('POST', '/pairing/confirm', proof)).status, 'BOUND')
  assert.equal((await pairing.expect('device.pairing.result')).status, 'BOUND')
  await pairing.expect('device.config.push')
  await user('POST', '/pairing/confirm', proof, 409)

  step('修改配置、检查推送版本与设备白名单')
  const draft = await user('GET', config)
  draft.config.audio.volume = 37
  draft.config.face.preset = 'HAPPY'
  draft.config.persona.prompt = prompt
  const saved = await user('PUT', config, draft)
  const push = await pairing.expect('device.config.push')
  assert.equal(push.version, saved.version)
  assert.deepEqual(push.config, { audio: draft.config.audio, face: draft.config.face })
  await pairing.close()

  step('语音重连、双向 PCM、网关归档与跨用户隔离')
  const voice = await device('voice')
  assert.equal((await voice.expect('device.pairing.result')).status, 'BOUND')
  assert.equal((await voice.expect('device.config.push')).version, saved.version)
  await voice.turn(1)
  let items
  for (let i = 0; i < 40; i++) {
    items = (await user('GET', chats)).items
    if (items.length === 2) break
    await delay(100)
  }
  assert.deepEqual(items.map(m => [m.sessionId, m.role, m.content]), [
    [voice.sessionId, 'ASSISTANT', reply], [voice.sessionId, 'USER', transcript],
  ])
  await login(other, 'other@example.org')
  await other('PUT', config, saved, 404)
  await other('GET', chats, undefined, 404)
  await other('DELETE', chats + '/' + items[0].id, undefined, 404)
  await other('DELETE', path + '/binding', undefined, 404)

  step('单删、清空、解绑、恢复默认配置')
  await user('DELETE', chats + '/' + items[0].id)
  assert.equal((await user('GET', chats)).items.length, 1)
  await user('DELETE', chats)
  assert.equal((await user('GET', chats)).items.length, 0)
  await user('DELETE', path + '/binding')
  assert.equal((await voice.expect('device.pairing.result')).status, 'UNBOUND')
  assert.deepEqual((await voice.expect('device.config.push')).config, defaults.config)
  await user('GET', config, undefined, 404)
  const second = await voice.ticket()
  await voice.close()

  step('旧固件不声明 features，绑定、改配置和解绑期间保持 v1 心跳与双向 PCM')
  const old = await device('legacy')
  await old.turn(1)
  await user('POST', '/pairing/confirm', second)
  const update = await user('GET', config)
  update.config.audio.volume = 19
  await user('PUT', config, update)
  await delay(3000) // Longer than the gateway's maximum normal poll interval.
  await old.ping(1)
  await old.turn(2)
  await user('DELETE', path + '/binding')
  await delay(3000)
  await old.ping(2)
  await old.turn(3)
  await old.close()

  step('复查日志脱敏')
  const logs = apiLogs() + JSON.stringify(records)
  for (const value of [PLATFORM_INTERNAL_TOKEN, ADMIN_BOOTSTRAP_PASSWORD, token, proof.token, second.token,
    operator.accessToken, operator.refreshToken, owner.accessToken, owner.refreshToken, prompt, transcript, reply]) {
    assert.ok(value && !logs.includes(value), 'sensitive log data')
  }
}

try {
  await gateway.start()
  await run()
  console.log('[e2e] PASS 2/2')
} catch (error) {
  // Assertion details and upstream errors can contain credentials, URLs or transcripts.
  const frame = error.stack?.match(/(?:flow|device)\.mjs:\d+:\d+/)?.[0]
  console.error('[e2e] FAIL', stage, frame, error.name, error.message?.match(/HTTP \d{3}/)?.[0] ?? '')
  process.exitCode = 1
} finally {
  await gateway.close()
}
