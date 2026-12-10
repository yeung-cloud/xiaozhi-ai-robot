import Time from 'time'
import Timer from 'timer'

// host/modules/connectivity/network-service.ts uses the ECMA-419 NTP client for unauthenticated time.
export function createTimeRuntime(host = 'pool.ntp.org') {
  return {
    timer: Timer,
    now: () => Time.ticks,
    elapsed: (start, end) => Time.delta(start, end),
    unixTime: () => Date.now(),
    setTime: (seconds) => Time.set(seconds),
    sync(callback) {
      if (typeof host !== 'string' || !/^[a-zA-Z0-9.-]{1,253}$/.test(host)) throw new Error('INVALID_TIME_CONFIG')
      let closed = false
      let client
      const close = () => {
        if (closed) return
        closed = true
        const current = client
        client = null
        current?.close()
      }
      const provider = device.network.ntp.client
      client = new provider.io({ ...provider, servers: [host] })
      try {
        client.getTime((error, value) => {
          if (closed) return
          close()
          if (error || typeof value !== 'number' || !Number.isFinite(value)) {
            callback('TIME_SYNC_ERROR')
            return
          }
          callback(null, Math.floor(value / 1000))
        })
      } catch (error) {
        close()
        throw error
      }
      return { close }
    },
  }
}
