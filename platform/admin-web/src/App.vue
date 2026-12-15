<script setup lang="ts">
import { pages } from './navigation'
import { watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElConfigProvider, ElMessage } from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { useSession } from './session'

const session = useSession()
const router = useRouter()
watch(() => session.admin, admin => {
  const next = pages.find(page => page.path === router.currentRoute.value.query.next)
  router.replace(admin ? next?.path ?? '/devices' : '/login')
})

async function logout() {
  try {
    await session.logout()
  } catch (error) {
    if (session.admin) ElMessage.error('退出失败，请重试')
  }
}
</script>

<template>
  <header v-if="session.admin" class="bar">
    <div class="layout row">
      <span class="brand"><span class="logo"></span>小智管理台</span>
      <span class="user">{{ session.admin.username }}</span>
      <button class="link" @click="logout">退出登录</button>
    </div>
  </header>
  <nav class="layout row" v-if="session.admin">
    <template v-for="page in pages" :key="page.path">
      <RouterLink v-if="session.can(page.permission)" :to="page.path">{{ page.label }}</RouterLink>
    </template>
  </nav>
  <ElConfigProvider :locale="zhCn"><RouterView /></ElConfigProvider>
</template>

<style scoped>
nav { padding-top: 16px; flex-wrap: wrap; gap: 4px; }
nav a { padding: 9px 16px; color: #47617a; text-decoration: none; border-radius: 10px; }
nav a:hover { background: #e4efee; }
nav .router-link-active { color: white; background: #087a71; }
</style>
