import { realtimeDefaults } from '../ai/realtime-config.js'
import { identifier } from '../ai/realtime-protocol.js'

export class PairingChannel {
  constructor(session, registry, maxBytes = realtimeDefaults.maxControlBytes) {
    this.session = session
    this.registry = registry
    this.maxBytes = Math.min(maxBytes, realtimeDefaults.maxControlBytes)
    this.deviceId = session.identity.deviceId
  }

  result(requestId, status, fields = {}) {
    if (this.session.closed) return
    const event = { type: 'device.pairing.result', sessionId: this.session.sessionId, requestId, status, ...fields }
    if (Buffer.byteLength(JSON.stringify(event)) >= this.maxBytes) {
      if (status === 'ERROR') return
      return this.result(requestId, 'ERROR', { code: 'MESSAGE_TOO_LARGE' })
    }
    try {
      this.session.send(event)
    } catch {
      this.session.close()
    }
  }

  async request(event, bytes) {
    if (!identifier(event.requestId) || event.sessionId !== this.session.sessionId)
      return this.result(undefined, 'ERROR', { code: 'INVALID_REQUEST' })
    const { requestId } = event
    if (bytes >= this.maxBytes) return this.result(requestId, 'ERROR', { code: 'MESSAGE_TOO_LARGE' })
    if (this.busy) return this.result(requestId, 'ERROR', { code: 'PAIRING_BUSY' })
    this.busy = true
    this.generation = (this.generation ?? 0) + 1
    try {
      const { qrUrl, shortCode, expiresAt } = await this.registry.createPairing(this.deviceId)
      if (
        typeof qrUrl !== 'string' ||
        !/^https:\/\/[A-Za-z0-9.-]+\/bind\?t=[A-Za-z0-9_-]{43}$/.test(qrUrl) ||
        typeof shortCode !== 'string' ||
        !/^[0-9]{6}$/.test(shortCode) ||
        !Number.isSafeInteger(expiresAt) ||
        expiresAt <= Date.now()
      )
        throw new Error()
      this.requestId = requestId
      this.status = 'UNBOUND'
      this.result(requestId, 'PENDING', { qrUrl, shortCode, expiresAt })
    } catch (error) {
      if (error instanceof Error && error.message === 'DEVICE_BOUND') {
        this.status = 'BOUND'
        this.result(requestId, 'BOUND')
      } else this.result(requestId, 'ERROR', { code: 'PAIRING_UNAVAILABLE' })
    } finally {
      this.busy = false
    }
  }

  async poll() {
    if (this.session.closed) return
    const generation = this.generation
    try {
      if (!this.busy) {
        const { status } = await this.registry.bindingStatus(this.deviceId)
        if (
          !this.busy &&
          this.generation === generation &&
          ['BOUND', 'UNBOUND', 'DISABLED'].includes(status) &&
          this.status !== status
        ) {
          if (this.status || status !== 'UNBOUND') this.result(this.requestId, status)
          this.status = status
          this.requestId = undefined
        }
      }
    } catch {
      // A transient read failure cannot establish that ownership changed.
    }
    if (!this.session.closed) this.timer = setTimeout(() => this.poll(), 2000)
  }

  close() {
    clearTimeout(this.timer)
  }
}
