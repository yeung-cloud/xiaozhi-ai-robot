// Profile M (modules/data/qrcode/qrcode.c), byte mode, ASCII HTTPS link.
export function qrVersion(url) {
  const capacities = [14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 287, 331]
  const version = capacities.findIndex((bytes) => url.length <= bytes) + 1
  if (!version) throw new Error('QR_TOO_LONG')
  return version
}

export class Pairing {
  constructor({ wifi, timer, now = () => Date.now(), open, render, reset }) {
    this.wifi = wifi
    this.timer = timer
    this.now = now
    this.open = open
    this.render = render
    this.reset = reset
    this.visible = false
    this.state = 'NO_CREDENTIALS'
    this.unsubscribe = wifi.onStatusChanged(() => {
      if (!this.active) return
      this.disconnect()
      this.connect()
    })
  }
  start(configured) {
    this.pause()
    this.visible = true
    this.confirming = false
    if (!configured) return this.show('NO_CREDENTIALS')
    this.active = true
    this.connect()
  }
  connect() {
    if (!this.active || this.channel || this.retry !== undefined) return
    if (!this.wifi.isConnected()) return this.show('OFFLINE')
    this.show('CONNECTING')
    const channel = this.open((event) => this.result(event))
    this.channel = channel
    channel.closed.then((code) => {
      if (this.channel !== channel) return
      this.disconnect()
      this.show(code)
      if (
        ['TIMEOUT', 'HEARTBEAT_TIMEOUT', 'NETWORK_DISCONNECTED', 'TLS_OR_WEBSOCKET_ERROR', 'SESSION_ENDED'].includes(
          code,
        )
      ) {
        this.retry = this.timer.set(() => {
          this.retry = undefined
          this.connect()
        }, 10000)
      }
    })
  }
  result(event) {
    switch (event.status) {
      case 'UNBOUND':
        this.visible = true
        this.refresh()
        return
      case 'PENDING':
        this.visible = true
        this.ticket = event
        this.tick()
        return
      case 'BOUND':
        if (this.state !== 'BOUND') {
          this.visible = true
          this.show('BOUND')
          this.tickHandle = this.timer.set(() => {
            this.tickHandle = undefined
            if (!this.confirming) this.dismiss()
          }, 1500)
        }
        return
      default:
        this.show(event.status)
    }
  }
  tick() {
    const seconds = Math.ceil((this.ticket.expiresAt - this.now()) / 1000)
    if (seconds <= 0) return this.show('EXPIRED')
    this.state = 'PENDING'
    this.draw(seconds)
    this.tickHandle = this.timer.set(() => this.tick(), 1000)
  }
  draw(seconds) {
    this.render(
      this.confirming ? 'CONFIRM' : this.visible ? this.state : null,
      this.confirming || !this.visible ? undefined : this.ticket,
      seconds,
    )
  }
  show(state) {
    if (this.tickHandle !== undefined) this.timer.clear(this.tickHandle)
    this.tickHandle = this.ticket = undefined
    this.state = state
    this.draw()
  }
  enter() {
    this.visible = true
    if (this.ticket) {
      this.timer.clear(this.tickHandle)
      this.tick()
    } else this.draw()
  }
  dismiss() {
    this.visible = this.confirming = false
    this.draw()
  }
  refresh() {
    if (!this.active || this.confirming) return
    if (this.channel) {
      if (this.channel.refresh()) this.show('CONNECTING')
    } else {
      this.disconnect()
      this.connect()
    }
  }
  askReset() {
    this.confirming = true
    this.draw()
  }
  confirmReset() {
    if (!this.confirming) return
    this.confirming = false
    this.pause()
    this.visible = true
    this.show(this.reset() ? 'NO_CREDENTIALS' : 'RESET_FAILED')
  }
  disconnect() {
    const channel = this.channel
    this.channel = undefined
    channel?.close()
    if (this.retry !== undefined) this.timer.clear(this.retry)
    this.retry = undefined
  }
  pause() {
    this.active = false
    this.disconnect()
    this.dismiss()
    this.show('PAUSED')
  }
  dispose() {
    this.pause()
    this.unsubscribe()
  }
}
