import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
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
    { path: '/devices', component: () => import('./Devices.vue') },
    { path: '/faces', component: () => import('./Faces.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/devices' },
  ],
})
router.beforeEach(to => {
  const signedIn = !!useSession().admin
  if (!signedIn && to.path !== '/login') return '/login'
  if (signedIn && to.path === '/login') return '/devices'
})

createApp(App).use(createPinia()).use(router).mount('#app')
