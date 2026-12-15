<script setup lang="ts">
import { ref } from 'vue'
import { ElButton, ElInput } from 'element-plus'
import { useSession } from './session'

const session = useSession()
const username = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)

async function submit() {
  if (!username.value || !password.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await session.login(username.value, password.value)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '登录失败，请重试'
  } finally {
    password.value = ''
    busy.value = false
  }
}
</script>

<template>
  <main class="welcome">
    <div class="login-card">
      <div class="art">
        <span class="brand"><span class="logo"></span>小智管理台</span>
        <svg viewBox="0 0 320 260" aria-hidden="true">
          <g fill="none" stroke="#66dbc9" opacity=".36">
            <ellipse cx="160" cy="207" rx="140" ry="37"/>
            <ellipse cx="160" cy="207" rx="110" ry="26"/>
          </g>
          <ellipse cx="160" cy="207" rx="75" ry="14" fill="#081e32"/>
          <g stroke-width="7" stroke-linecap="round">
            <path d="M160 80V35" stroke="#cee6f0"/>
            <circle cx="160" cy="35" r="10" fill="#75efc7"/>
            <rect x="67" y="65" width="186" height="139" rx="41" fill="#9fc6da"/>
            <rect x="67" y="59" width="186" height="133" rx="41" fill="#effaff"/>
            <rect x="79" y="71" width="162" height="109" rx="32" fill="#102e47"/>
            <path d="M119 111v16m82-16v16m-55 11q14 16 28 0" fill="none" stroke="#75efc7"/>
            <path d="M105 139h12m86 0h12" stroke="#edab9c"/>
          </g>
        </svg>
      </div>
      <form @submit.prevent="submit">
        <h1>管理员登录</h1>
        <label>账号<ElInput v-model.trim="username" size="large" placeholder="管理员账号" autocomplete="username" maxlength="64" /></label>
        <label>密码<ElInput v-model="password" type="password" size="large" show-password placeholder="请输入密码" autocomplete="current-password" maxlength="72" /></label>
        <p role="alert">{{ error }}</p>
        <ElButton size="large" type="primary" native-type="submit" :loading="busy" :disabled="!username || !password">登录</ElButton>
      </form>
    </div>
  </main>
</template>

<style scoped>
.welcome { display: grid; min-height: 100dvh; place-items: center; padding: 24px; }
.login-card { width: min(100%, 820px); display: grid; grid-template-columns: 1fr 1.1fr; background: white;
  border-radius: 22px; overflow: hidden; box-shadow: 0 20px 64px #18365015; }
.art { background: radial-gradient(circle at 50% 65%, #1c5966, #122d46 72%); color: white; padding: 38px; }
.art svg { width: 100%; margin-top: 34px; }
form { padding: 54px; }
form button { width: 100%; }
h1 { margin-bottom: 32px; }
p { color: #b02c36; min-height: 20px; }
@media (max-width: 680px) {
  .login-card { display: block; max-width: 420px; }
  .art, form { padding: 26px; }
  .art svg { display: none; }
}
</style>
