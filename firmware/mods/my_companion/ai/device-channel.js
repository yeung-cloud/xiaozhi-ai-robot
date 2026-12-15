import { controlBytes, parseEvent, validateStart } from 'my-companion/realtime-protocol'

// One authenticated, audio-free setup connection. Caller owns bounded timeout/cancel.
export function openDeviceChannel({ runtime, url, limits, pairing = undefined }) {
  let transport,
    stopped = false,
    opened = false,
    request,
    readyResolve,
    readyReject,
    configResolve,
    configReject,
    closedResolve,
    deadline,
    heartbeat,
    sessionId,
    ticketId,
    pendingPing
  let sequence = 0
  const closed = new Promise((resolve) => {
    closedResolve = resolve
  })
  const features = ['pairing.v1']
  if (pairing?.onConfig) features.push('config.push.v1')
  let negotiated = []
  let version = -1
  const send = (event) => {
    const text = JSON.stringify(event)
    if (controlBytes(text) >= limits.maxControlBytes) throw new Error()
    transport.send(text)
  }
  const ready = new Promise((resolve, reject) => {
    readyResolve = resolve
    readyReject = reject
  })
  // Attach a handler immediately so synchronous adapter errors cannot be unhandled.
  ready.catch(() => {})
  const finish = (code) => {
    if (stopped) return
    stopped = true
    if (deadline !== undefined) runtime.timer.clear(deadline)
    if (heartbeat !== undefined) runtime.timer.clear(heartbeat)
    closedResolve(code)
    const error = new Error(code)
    readyReject(error)
    configReject?.(error)
    const owned = transport
    transport = null
    try {
      owned?.close()
    } catch {}
  }
  function timeout() {
    if (deadline !== undefined) runtime.timer.clear(deadline)
    deadline = runtime.timer.set(() => finish('TIMEOUT'), limits.connectionTimeoutMs)
  }
  function ping() {
    if (stopped) return
    try {
      if (pendingPing) return finish('HEARTBEAT_TIMEOUT')
      pendingPing = ++sequence
      send({ type: 'session.ping', sessionId, sequence })
      heartbeat = runtime.timer.set(ping, limits.heartbeatMs)
    } catch {
      finish('NETWORK_DISCONNECTED')
    }
  }
  function refresh() {
    if (!pairing || stopped || !sessionId || deadline !== undefined) return false
    try {
      ticketId = runtime.id()
      timeout()
      send({ type: 'device.pairing.request', sessionId, requestId: ticketId })
      return true
    } catch {
      finish('NETWORK_DISCONNECTED')
      return false
    }
  }
  function receive(text) {
    if (!opened || controlBytes(text) >= limits.maxControlBytes) throw new Error()
    const event = parseEvent(text, limits.maxControlBytes, negotiated)
    if (event.type === 'error') return finish(event.code === 'DEVICE_UNAUTHORIZED' ? event.code : 'SESSION_ENDED')
    if (!sessionId) {
      if (event.type !== 'session.ready' || event.requestId !== request) throw new Error()
      if (!Array.isArray(event.features) || !event.features.includes('pairing.v1')) return finish('UNSUPPORTED')
      negotiated = features.filter((feature) => event.features.includes(feature))
      sessionId = event.sessionId
      runtime.timer.clear(deadline)
      deadline = undefined
      heartbeat = runtime.timer.set(ping, limits.heartbeatMs)
      readyResolve()
      refresh()
      return
    }
    if (event.sessionId !== sessionId) throw new Error()
    if (event.type === 'device.config.push') {
      if (event.version > version) {
        pairing.onConfig(event.config)
        version = event.version
      }
      return
    }
    if (event.type === 'session.pong' && pendingPing === event.sequence) {
      pendingPing = undefined
      return
    }
    if (event.type !== 'device.pairing.result' || (event.requestId !== undefined && event.requestId !== ticketId))
      throw new Error()
    if (event.status === 'PENDING' && deadline === undefined) throw new Error()
    if (deadline !== undefined) runtime.timer.clear(deadline)
    deadline = undefined
    pairing.onResult(event)
  }
  const events = {
    open() {
      if (!stopped) {
        opened = true
        if (!pairing) return readyResolve()
        try {
          request = runtime.id()
          send(
            validateStart({
              type: 'session.start',
              version: 1,
              deviceId: limits.deviceId,
              requestId: request,
              mode: 'pairing',
              features,
              maxControlBytes: limits.maxControlBytes,
            }),
          )
        } catch {
          finish('INVALID_PROTOCOL')
        }
      }
    },
    error(code) {
      finish(
        ['DEVICE_UNAUTHORIZED', 'TLS_OR_WEBSOCKET_ERROR', 'NETWORK_ERROR'].includes(code)
          ? code
          : 'TLS_OR_WEBSOCKET_ERROR',
      )
    },
    close() {
      finish('NETWORK_DISCONNECTED')
    },
    message(text) {
      if (stopped) return
      try {
        if (typeof text !== 'string' || text.length > limits.maxControlBytes) throw new Error()
        if (pairing) return receive(text)
        if (!request || !configResolve || controlBytes(text) > limits.maxControlBytes) throw new Error()
        const event = JSON.parse(text)
        if (
          event.type !== 'device.config' ||
          event.requestId !== request ||
          !event.config ||
          typeof event.config !== 'object' ||
          Array.isArray(event.config)
        )
          throw new Error()
        configResolve(event.config)
        configResolve = configReject = null
      } catch {
        finish('INVALID_PROTOCOL')
      }
    },
  }
  try {
    if (pairing) timeout()
    transport = runtime.connect(url, events, limits)
    if (stopped) {
      transport?.close()
      transport = null
    }
  } catch (error) {
    finish(
      [
        'DEVICE_UNAUTHORIZED',
        'CREDENTIAL_EXPIRED',
        'NONCE_UNAVAILABLE',
        'TIME_UNVERIFIED',
        'INSECURE_TRANSPORT',
        'INVALID_ENDPOINT',
        'WSS_UNAVAILABLE',
      ].includes(error?.code)
        ? error.code
        : 'TLS_OR_WEBSOCKET_ERROR',
    )
  }
  return {
    ready,
    closed,
    refresh,
    getConfig() {
      if (pairing || stopped || !opened || request) return Promise.reject(new Error('CONFIG_UNAVAILABLE'))
      request = runtime.id()
      const pending = new Promise((resolve, reject) => {
        configResolve = resolve
        configReject = reject
      })
      try {
        transport.send(JSON.stringify({ type: 'device.config.get', requestId: request }))
      } catch {
        finish('CONFIG_UNAVAILABLE')
      }
      return pending
    },
    close: () => finish('CANCELLED'),
  }
}
