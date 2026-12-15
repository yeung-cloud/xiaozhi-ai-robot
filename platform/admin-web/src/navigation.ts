export const pages = [
  { path: '/devices', label: '设备', permission: 'device:read', component: () => import('./Devices.vue') },
  { path: '/users', label: '用户', permission: 'user:manage', component: () => import('./Users.vue') },
  { path: '/bindings', label: '绑定关系', permission: 'device:write', component: () => import('./Bindings.vue') },
  { path: '/personas', label: '角色模板', permission: 'persona:manage', component: () => import('./Personas.vue') },
  { path: '/faces', label: '表情预设', permission: 'face:manage', component: () => import('./Faces.vue') },
  { path: '/audit-logs', label: '审计日志', permission: 'audit:read', component: () => import('./AuditLogs.vue') },
  { path: '/parameters', label: '系统参数', permission: 'parameter:manage', component: () => import('./Parameters.vue') },
]
