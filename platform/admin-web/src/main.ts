import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import { pages } from './navigation'
import App from './App.vue'
import Login from './Login.vue'
import { useSession } from './session'
import 'element-plus/theme-chalk/base.css'
import 'element-plus/es/components/button/style/css'
import 'element-plus/es/components/input/style/css'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/drawer/style/css'
import 'element-plus/es/components/pagination/style/css'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import './style.css'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/login', component: Login },
    ...pages.map(({ path, component }) => ({ path, component })),
    { path: '/:pathMatch(.*)*', redirect: '/devices' },
  ],
})
router.beforeEach(to => {
  const session = useSession()
  if (!session.admin) return to.path === '/login' || { path: '/login', query: { next: to.path } }
  const allowed = pages.filter(page => session.can(page.permission))
  if (!allowed.some(page => page.path === to.path)) return allowed[0]?.path ?? false
})

createApp(App).use(createPinia()).use(router).mount('#app')
