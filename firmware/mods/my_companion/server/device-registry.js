import { DeviceAuth } from './auth.js'

// Both registries authenticate HTTP requests and enforce nonce admission on WS upgrades.
export class EnvDeviceRegistry extends DeviceAuth {}

export class PlatformDeviceRegistry {
  #token
  #cache = new Map()
  #pending = new Map()
  #reports = new Map()

  constructor({ baseUrl, token, ttlMs = 10000, now = Date.now }) {
    const url = new URL(baseUrl)
    if (
      (url.protocol !== 'https:' && !(url.protocol === 'http:' && url.hostname === '127.0.0.1')) ||
      url.origin !== baseUrl ||
      typeof token !== 'string' ||
      !/^[A-Za-z0-9_-]{32,256}$/.test(token)
    )
      throw new Error('INVALID_PLATFORM_CONFIG')
    this.baseUrl = baseUrl
    this.#token = token
    this.ttlMs = ttlMs
    this.now = now
  }

  async request(deviceId, path, body) {
    const response = await fetch(`${this.baseUrl}/internal/devices/${deviceId}/${path}`, {
      method: body ? 'POST' : 'GET',
      headers: { Authorization: `Bearer ${this.#token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
      redirect: 'error',
      signal: AbortSignal.timeout(2000),
    })
    if (!response.ok) {
      if (response.status === 409 && path === 'pairing-sessions' && (await response.json()).code === 'DEVICE_BOUND')
        throw new Error('DEVICE_BOUND')
      await response.body?.cancel()
      throw new Error('PLATFORM_REQUEST_FAILED')
    }
    return response
  }

  async deviceConfig(deviceId) {
    return (await this.request(deviceId, 'config')).json()
  }

  async chatMessages(deviceId, batch) {
    const response = await this.request(deviceId, 'chat-messages', batch)
    await response.body?.cancel()
  }

  async createPairing(deviceId) {
    return (await this.request(deviceId, 'pairing-sessions', {})).json()
  }

  async bindingStatus(deviceId) {
    return (await this.request(deviceId, 'binding')).json()
  }

  async #load(deviceId, previous) {
    const data = await (await this.request(deviceId, 'credentials')).json()
    if (data.deviceId !== deviceId || data.requireNonce !== true || !Array.isArray(data.credentials))
      throw new Error('INVALID_DEVICE_CONFIG')
    const credentials = data.credentials.map(({ tokenHash, notBefore, expiresAt }) => ({
      tokenHash,
      notBefore,
      expiresAt,
    }))
    const records = [{ deviceId, requireNonce: true, credentials }]
    const auth = previous?.auth ?? new DeviceAuth(records, { now: this.now })
    if (previous) auth.replace(records) // Keep the replay window across cache refreshes.
    if (!previous && this.#cache.size >= 1000) {
      for (const [id, entry] of this.#cache) {
        if (entry.until + 60001 <= this.now() && !this.#pending.has(id)) this.#cache.delete(id)
      }
      if (this.#cache.size >= 1000) throw new Error('REGISTRY_FULL')
    }
    const entry = { auth, until: this.now() + this.ttlMs }
    this.#cache.set(deviceId, entry)
    return entry
  }

  async #lookup(deviceId) {
    const entry = this.#cache.get(deviceId)
    if (entry && entry.until > this.now()) return entry
    if (!this.#pending.has(deviceId)) {
      this.#pending.set(
        deviceId,
        this.#load(deviceId, entry)
          .catch(() => null)
          .finally(() => this.#pending.delete(deviceId)),
      )
    }
    return this.#pending.get(deviceId)
  }

  async authenticate(headers) {
    const id = headers['x-device-id']
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(id ?? '') || !/^Bearer [A-Za-z0-9_-]{32,256}$/.test(headers.authorization ?? ''))
      return null
    const entry = await this.#lookup(id)
    return entry?.auth.authenticate(headers) ?? null
  }

  acceptConnection(identity, headers) {
    const entry = this.#cache.get(identity.deviceId)
    return entry?.until > this.now() && entry.auth.acceptConnection(identity, headers)
  }

  async refresh(identity) {
    const entry = await this.#lookup(identity.deviceId)
    const key = entry?.auth.currentKey(identity)
    if (!key) return false
    identity.credentialExpiresAt = key.expiresAt
    return true
  }

  refreshDelay(deviceId) {
    return Math.max(1, this.#cache.get(deviceId).until - this.now())
  }

  // Sequence close/reconnect reports per device without blocking WS admission.
  presence(deviceId, data) {
    const report = (this.#reports.get(deviceId) ?? Promise.resolve())
      .then(() => this.request(deviceId, 'presence', data))
      .then(
        () => true,
        () => false,
      )
      .finally(() => {
        if (this.#reports.get(deviceId) === report) this.#reports.delete(deviceId)
      })
    this.#reports.set(deviceId, report)
    return report
  }

  drain() {
    return Promise.all(this.#reports.values())
  }
}
