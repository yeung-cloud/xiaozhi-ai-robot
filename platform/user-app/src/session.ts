import { shallowRef } from 'vue'

export type Tokens = { accessToken: string; refreshToken: string }
export const tokens = shallowRef<Tokens>()
let refreshing: Promise<void> | undefined

async function refresh(current: Tokens) {
  const response = await fetch('/api/app/auth/refresh', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken: current.refreshToken }),
  })
  if (!response.ok && response.status !== 401) throw new Error('暂时无法刷新登录，请重试')
  const next = response.ok ? await response.json() : undefined
  if (tokens.value === current) tokens.value = next
}

export async function api<T>(path: string, method = 'GET', body?: object): Promise<T> {
  const current = tokens.value
  if (!current) throw new Error('请重新登录')
  const send = (access: string) => fetch('/api/app' + path, {
    method, headers: { Authorization: 'Bearer ' + access, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  let response = await send(current.accessToken)
  if (response.status === 401 && tokens.value === current) {
    refreshing ??= refresh(current).finally(() => { refreshing = undefined })
    await refreshing
    if (!tokens.value) throw new Error('请重新登录')
    response = await send(tokens.value.accessToken)
    if (response.status === 401) tokens.value = undefined
  }
  const text = await response.text()
  const data = text ? JSON.parse(text) : undefined
  if (!response.ok) throw new Error(data?.message || '服务暂时不可用')
  return data
}

export function message(e: unknown) {
  return e instanceof Error && !(e instanceof TypeError || e instanceof SyntaxError)
    ? e.message : '网络异常，请稍后重试'
}
