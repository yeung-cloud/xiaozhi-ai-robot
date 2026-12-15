import http from 'node:http'
import https from 'node:https'
import { WebSocketServer } from 'ws'
import { EnvDeviceRegistry } from './device-registry.js'
import { DeviceSession } from './device-session.js'
import { ServerTools } from './tools.js'

export class AIServer {
  constructor({
    devices = undefined,
    registry = undefined,
    providerFactory = undefined,
    port = 8787,
    host = '127.0.0.1',
    tls = undefined,
    maxSessions = 8,
    maxRetries = 2,
    retryDelayMs = 250,
    maxSessionMs = undefined,
    tools = new ServerTools(),
    log = (_record) => {},
  }) {
    if (
      (!tls && host !== '127.0.0.1') ||
      !Number.isInteger(port) ||
      port < 0 ||
      port > 65535 ||
      !Number.isInteger(maxRetries) ||
      maxRetries < 0 ||
      maxRetries > 2 ||
      !Number.isInteger(maxSessions) ||
      maxSessions < 1 ||
      maxSessions > 64
    )
      throw new Error('INVALID_SERVER_CONFIG')
    this.registry = registry ?? new EnvDeviceRegistry(devices)
    this.options = { providerFactory, log, maxRetries, retryDelayMs, maxSessionMs, tools }
    this.port = port
    this.host = host
    this.secure = Boolean(tls)
    this.sessions = new Map()
    this.rates = new Map()
    this.maxSessions = maxSessions
    const handler = async (request, response) => {
      if (request.method === 'GET' && request.url === '/api/health') return this.json(response, 200, { status: 'ok' })
      const device = await this.registry.authenticate(request.headers)
      if (!device) return this.json(response, 401, { error: { code: 'DEVICE_UNAUTHORIZED' } })
      if (request.method === 'GET' && request.url === '/api/device/config')
        return this.json(response, 200, {
          deviceId: device.deviceId,
          persona: {},
          features: { voiceChat: true, vision: false },
        })
      this.json(response, 404, { error: { code: 'NOT_FOUND' } })
    }
    const config = { maxHeaderSize: 8192, headersTimeout: 5000, requestTimeout: 5000 }
    this.server = tls
      ? https.createServer({ ...config, ...tls, minVersion: 'TLSv1.2' }, handler)
      : http.createServer(config, handler)
    this.server.maxConnections = 64
    this.server.on('clientError', (_error, socket) => socket.destroy())
    this.wss = new WebSocketServer({
      noServer: true,
      maxPayload: 4096,
      perMessageDeflate: false,
      maxFragments: 16,
      closeTimeout: 1000,
    })
    this.server.on('upgrade', async (request, socket, head) => {
      socket.on('error', () => {})
      const device = await this.registry.authenticate(request.headers)
      if (socket.destroyed || this.closing) return socket.destroy()
      if (!device) return this.reject(socket, 401, 'DEVICE_UNAUTHORIZED')
      if (request.url !== '/api/realtime') return this.reject(socket, 404, 'NOT_FOUND')
      if (this.sessions.has(device.deviceId)) return this.reject(socket, 409, 'DEVICE_BUSY')
      const now = performance.now()
      if (this.registry.refresh) {
        for (const [id, rate] of this.rates) if (now - rate.start > 60000) this.rates.delete(id)
      }
      let rate = this.rates.get(device.deviceId)
      if (!rate || now - rate.start > 60000) {
        rate = { start: now, count: 0 }
        this.rates.set(device.deviceId, rate)
      }
      if (++rate.count > 6 || this.sessions.size >= this.maxSessions) return this.reject(socket, 429, 'RATE_LIMIT')
      if (!this.registry.acceptConnection(device, request.headers))
        return this.reject(socket, 401, 'DEVICE_UNAUTHORIZED')
      this.wss.handleUpgrade(request, socket, head, (ws) => {
        const session = new DeviceSession(ws, device, {
          ...this.options,
          registry: this.registry,
          onClose: () => {
            clearTimeout(session.credentialTimer)
            clearTimeout(session.refreshTimer)
            this.report(session, false)
            this.sessions.delete(device.deviceId)
          },
        })
        session.ip = request.socket.remoteAddress
        this.sessions.set(device.deviceId, session)
        this.report(session, true)
        this.scheduleRefresh(session)
        this.scheduleCredentialExpiry(session)
      })
    })
  }

  report(session, online) {
    this.registry
      .presence?.(session.identity.deviceId, {
        online,
        ip: session.ip,
        modVersion: session.modVersion,
        maxControlBytes: session.configLimit,
      })
      .then((ok) => {
        if (!ok) this.options.log({ type: 'presence_failed' })
      })
  }

  scheduleRefresh(session) {
    if (!this.registry.refresh) return
    session.refreshTimer = setTimeout(async () => {
      const valid = await this.registry.refresh(session.identity)
      if (session.closed) return
      if (!valid) return session.close()
      this.scheduleCredentialExpiry(session)
      this.report(session, true)
      this.scheduleRefresh(session)
    }, this.registry.refreshDelay(session.identity.deviceId))
  }

  scheduleCredentialExpiry(session) {
    clearTimeout(session.credentialTimer)
    const expiry = session.identity.credentialExpiresAt
    if (expiry === null) return
    const remaining = expiry - Date.now()
    if (remaining <= 0 || this.registry.isCurrent?.(session.identity) === false) {
      session.close()
      return
    }
    session.credentialTimer = setTimeout(() => this.scheduleCredentialExpiry(session), Math.min(remaining, 2147483647))
  }
  updateDevices(records) {
    this.registry.replace(records)
    for (const id of this.rates.keys()) if (!this.registry.records.has(id)) this.rates.delete(id)
    // Revoke active sessions as well as future handshakes. No provider retry on revocation.
    for (const session of [...this.sessions.values()]) {
      if (!this.registry.isCurrent(session.identity)) session.close()
      else {
        const key = this.registry.currentKey(session.identity)
        session.identity.credentialExpiresAt = key.expiresAt
        this.scheduleCredentialExpiry(session)
      }
    }
  }

  json(response, status, body) {
    response.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
    response.end(JSON.stringify(body))
  }
  reject(socket, status, code) {
    this.options.log({ type: 'handshake_rejected', code, httpStatus: status })
    const body = JSON.stringify({ error: { code } })
    socket.end(
      `HTTP/1.1 ${status} ${code}\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(body)}\r\n\r\n${body}`,
    )
  }
  async start() {
    await new Promise((resolve, reject) => {
      this.server.once('error', reject)
      this.server.listen(this.port, this.host, () => {
        this.server.off('error', reject)
        resolve()
      })
    })
    this.port = this.server.address().port
    this.url = `${this.secure ? 'wss' : 'ws'}://${this.host}:${this.port}/api/realtime`
    return this
  }
  close() {
    if (this.closing) return this.closing
    for (const session of [...this.sessions.values()]) session.close()
    this.wss.close()
    this.server.closeAllConnections()
    this.rates.clear()
    this.closing = Promise.all([new Promise((resolve) => this.server.close(resolve)), this.registry.drain?.()])
    return this.closing
  }
}
