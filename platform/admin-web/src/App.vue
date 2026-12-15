<script setup lang="ts">
import { watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useSession } from './session'

const session = useSession()
const router = useRouter()
watch(() => session.admin, admin => { router.replace(admin ? '/devices' : '/login') })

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
    <RouterLink to="/devices">设备</RouterLink>
    <RouterLink v-if="session.can('face:manage')" to="/faces">表情预设</RouterLink>
  </nav>
  <RouterView />
</template>
