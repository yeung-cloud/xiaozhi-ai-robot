<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import Chats from './Chats.vue'
import FaceLibrary from '../../shared/FaceLibrary.vue'
import Login from './Login.vue'
import Bind from './Bind.vue'
import Devices from './Devices.vue'
import DeviceConfig from './DeviceConfig.vue'
import { api, message, tokens, type Tokens } from './session'

const view = ref('')
const bind = ref(false)
const deviceId = ref<string>()
const proof = ref<string>()
const error = ref('')

function readLocation() {
  bind.value = location.pathname === '/bind'
  const route = /^\/devices\/([A-Za-z0-9_-]{1,64})\/(config|faces|chats)$/.exec(location.pathname)
  deviceId.value = route?.[1]
  view.value = route?.[2] ?? location.pathname
  const params = new URLSearchParams(location.search)
  proof.value = bind.value ? params.get('t') ?? undefined : undefined
  if (bind.value && params.has('t')) history.replaceState(null, '', '/bind')
}

function login(value: Tokens, returned?: string) {
  const pending = proof.value
  readLocation()
  if (bind.value) proof.value = returned ?? proof.value ?? pending
  tokens.value = value
}

function navigate(path: string) {
  history.pushState(null, '', path)
  readLocation()
}

async function logout() {
  try {
    await api('/auth/logout', 'POST')
    tokens.value = undefined
    proof.value = undefined
    error.value = ''
  } catch (e) {
    error.value = message(e)
  }
}

readLocation()
window.addEventListener('popstate', readLocation)
onUnmounted(() => window.removeEventListener('popstate', readLocation))
</script>

<template>
  <main>
    <Login v-if="!tokens" :pairing-token="proof" @login="login" />
    <template v-else>
      <header>
        <button v-if="bind || deviceId || view === '/faces'" @click="navigate('/')">‹ 我的设备</button>
        <strong v-else>我的小智</strong>
        <button @click="logout">退出登录</button>
      </header>
      <p v-if="error" role="alert">{{ error }}</p>
      <Bind v-if="bind" :token="proof" @done="navigate('/')" @clear="proof = undefined" />
      <FaceLibrary v-else-if="view === 'faces' || view === '/faces'" :api="api" :device-id="deviceId" />
      <Chats v-else-if="deviceId && view === 'chats'" :key="deviceId" :device-id="deviceId" />
      <DeviceConfig v-else-if="deviceId" :key="deviceId" :device-id="deviceId" />
      <Devices v-else @bind="navigate('/bind')" @navigate="navigate" />
    </template>
  </main>
</template>

<style>
body { margin: 0; background: #f3f9f8; color: #173853; font-family: system-ui, sans-serif; }
main { margin: auto; max-width: 460px; padding: calc(24px + env(safe-area-inset-top)) 22px calc(28px + env(safe-area-inset-bottom)); }
h1 { font-size: 26px; margin: 0 0 20px; }
header, .row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
header { margin-bottom: 40px; }
header strong { font-size: 22px; }
button:not(.van-button) { background: transparent; border: 0; padding: 10px 0; font: inherit; color: #087966; cursor: pointer; }
button:disabled { opacity: .45; }
.panel { padding: 22px; margin: 16px 0; background: white; border-radius: 20px; box-shadow: 0 5px 20px #164e4409; overflow-wrap: anywhere; }
p { color: #526c73; line-height: 1.65; }
[role=alert] { color: #a33c22; }
</style>
