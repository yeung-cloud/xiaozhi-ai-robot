import { validateCredentials } from 'my-companion/device-identity'

// A single Preference record avoids mixing a rotated token with the previous endpoint.
// Treat this as plaintext Flash. Never include it in logs, diagnostics or BLE preferences.
export function deviceRecord(value) {
  if (
    typeof value?.url !== 'string' ||
    value.url.length > 256 ||
    !/^wss:\/\/[A-Za-z0-9.-]+(?::[0-9]{1,5})?(?:\/[^?#\s]*)?$/.test(value.url)
  )
    throw new Error('INVALID_ENDPOINT')
  return { url: value.url, credentials: validateCredentials(value.credentials) }
}

export function deviceStore(preference) {
  const domain = 'companion'
  const key = 'device'
  return {
    load() {
      try {
        const data = preference.get(domain, key)
        if (typeof data === 'string' && data.length <= 1024) return deviceRecord(JSON.parse(data))
      } catch {}
      return null
    },
    save(value) {
      const record = deviceRecord(value)
      const data = JSON.stringify(record)
      try {
        preference.set(domain, key, data)
        if (preference.get(domain, key) !== data) throw new Error()
      } catch {
        throw new Error('STORAGE_FAILED')
      }
      return record
    },
    clear() {
      try {
        preference.delete(domain, key)
        return preference.get(domain, key) == null
      } catch {
        return false
      }
    },
  }
}
