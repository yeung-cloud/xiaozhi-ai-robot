import { defineStore } from 'pinia'
import { ref } from 'vue'

type Tokens = { accessToken: string; refreshToken: string }
type Admin = { username: string; permissions: string[] }

async function send(path: string, method: string, body?: unknown, access?: string) {
  const headers = new Headers()
  if (access) headers.set('Authorization', 'Bearer ' + access)
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  return fetch('/api/admin' + path, { method, headers, body: JSON.stringify(body) })
}

async function read<T>(response: Response): Promise<T> {
  const text = await response.text()
  let data
  try {
    data = text ? JSON.parse(text) : undefined
  } catch {
    throw new Error('服务响应异常，请检查 API 地址')
  }
  if (!response.ok) throw new Error(data?.message || '服务暂时不可用')
  return data
}

export const useSession = defineStore('session', () => {
  const admin = ref<Admin>()
  let tokens: Tokens | undefined
  let refreshing: Promise<void> | undefined

  function reset() {
    tokens = undefined
    admin.value = undefined
  }

  async function renew(current: Tokens) {
    const response = await send('/auth/refresh', 'POST', { refreshToken: current.refreshToken })
    if (response.status === 401 && tokens === current) reset()
    const next = await read<Tokens>(response)
    if (tokens !== current) throw new Error('会话已变更')
    tokens = next
  }

  async function api<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
    if (!tokens) throw new Error('请重新登录')
    const owner = admin.value
    const current = tokens
    let response = await send(path, method, body, current.accessToken)
    if (response.status === 401 && owner && admin.value === owner) {
      if (tokens === current) {
        refreshing ??= renew(current).finally(() => { refreshing = undefined })
        await refreshing
      }
      if (!tokens || admin.value !== owner) throw new Error('请重新登录')
      response = await send(path, method, body, tokens.accessToken)
      if (response.status === 401 && admin.value === owner) reset()
    }
    return read<T>(response)
  }

  async function login(username: string, password: string) {
    tokens = await read<Tokens>(await send('/auth/login', 'POST', { username, password }))
    admin.value = await api<Admin>('/me')
  }

  async function logout() {
    await api('/auth/logout', 'POST')
    reset()
  }

  function can(permission: string) {
    return !!admin.value?.permissions.includes(permission)
  }

  return { admin, api, login, logout, can }
})
