import { ElMessage } from 'element-plus'

export type Page<T> = { items: T[]; total: number; page: number; size: number }
export type Device = {
  id: number
  deviceId: string
  model: string
  serialNo: string | null
  status: 'UNBOUND' | 'BOUND' | 'DISABLED'
  activeCredentials: number
  online: boolean
  nickname: string | null
  firmwareVersion: string | null
  modVersion: string | null
  lastSeenAt: string | null
  lastIp: string | null
  createdAt: string
}
export type Credential = {
  id: number
  status: 'ACTIVE' | 'REVOKED' | 'EXPIRED' | 'PENDING' | 'RETIRING'
  expiresAt: string
  notBefore: string
  revokedAt: string | null
}
export const labels = {
  UNBOUND: '未绑定', BOUND: '已绑定', DISABLED: '已禁用',
  ACTIVE: '有效', REVOKED: '已吊销', EXPIRED: '已过期', PENDING: '待生效', RETIRING: '交接中',
}

export function date(value?: string | null) {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
}

export function report(error: unknown) {
  if (error instanceof Error) ElMessage.error(error.message)
}
