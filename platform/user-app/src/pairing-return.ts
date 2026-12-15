// A WeChat navigation discards page memory. Only the tab holds ciphertext, while
// the one-use state comes back through the server-verified OAuth callback.
const slot = 'pairing-return'

async function returnKey(state: string) {
  if (!/^[0-9a-f]{32}$/.test(state)) throw new Error('微信授权已失效')
  const bytes = new TextEncoder().encode(state)
  return crypto.subtle.importKey('raw', bytes, 'AES-GCM', false, ['encrypt', 'decrypt'])
}

export async function saveReturn(token: string, state: string) {
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, await returnKey(state),
    new TextEncoder().encode(token))
  sessionStorage.setItem(slot, JSON.stringify({ iv: [...iv], data: [...new Uint8Array(data)] }))
}

export async function takeReturn(state: string): Promise<string | undefined> {
  try {
    const value = sessionStorage.getItem(slot)
    sessionStorage.removeItem(slot)
    if (!value) return
    const { iv, data } = JSON.parse(value)
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: new Uint8Array(iv) },
      await returnKey(state), new Uint8Array(data))
    return new TextDecoder().decode(plain)
  } catch {
    // Expired, mismatched or unavailable tab state. Manual entry still works.
    return undefined
  }
}
