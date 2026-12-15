<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { Button as VanButton, Field as VanField } from 'vant'
import { message } from './session'
import { saveReturn, takeReturn } from './pairing-return'
import 'vant/es/button/style'
import 'vant/es/field/style'

type Tokens = { accessToken: string; refreshToken: string }
const props = defineProps<{ pairingToken?: string }>()
const emit = defineEmits<{ login: [tokens: Tokens, pairingToken?: string] }>()
const email = ref('')
const code = ref('')
const error = ref('')
const busy = ref(false)
const wait = ref(0)
const scene = /MicroMessenger/i.test(navigator.userAgent) ? 'mp' : 'open'
const wechat = ref(false)
let timer: number
onUnmounted(() => clearInterval(timer))

async function request(path: string, body?: object) {
  const response = await fetch('/api/app/auth/' + path, body ? {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
  } : {})
  const result = await response.text()
  const data = result ? JSON.parse(result) : null
  if (!response.ok) throw new Error(data?.message || '请求失败')
  return data
}

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

function send() {
  run(async () => {
    await request('email/send-code', { email: email.value })
    wait.value = 60
    timer = window.setInterval(() => { if (--wait.value <= 0) clearInterval(timer) }, 1000)
  })
}

function login() {
  run(async () => emit('login', await request('email/login', { email: email.value, code: code.value })))
}

function authorize() {
  run(async () => {
    const query = new URLSearchParams({ scene, redirect: location.pathname + location.search })
    const url = new URL((await request('wechat/authorize-url?' + query)).url)
    // Keep the QR proof out of the server's OAuth redirect and Redis state.
    if (props.pairingToken) {
      try {
        await saveReturn(props.pairingToken, url.searchParams.get('state') ?? '')
      } catch {
        // Private browsing may block storage. Return to the six-digit form.
      }
    }
    location.assign(url.href)
  })
}

onMounted(() => {
  const query = new URLSearchParams(location.search)
  const state = query.get('state')
  const code = query.get('code')
  if (state && code) {
    history.replaceState(null, '', '/')
    run(async () => {
      const result = await request('wechat/callback?' + new URLSearchParams({ state, code }))
      history.replaceState(null, '', result.redirect)
      const token = result.redirect === '/bind' ? await takeReturn(state) : undefined
      emit('login', result.tokens, token)
    })
  }
  request('wechat/options').then(options => { wechat.value = options[scene] }).catch(() => {})
})
</script>

<template>
  <form @submit.prevent="login">
    <span class="robot" aria-hidden="true"></span>
    <h1>登录我的小智</h1>
    <p v-if="pairingToken">已收到设备配对链接，登录后请核对并确认绑定。</p>
    <section class="panel">
    <VanField aria-label="邮箱地址" v-model.trim="email" type="email" autocomplete="email" placeholder="邮箱地址" maxlength="254" />
    <VanField aria-label="6 位验证码" inputmode="numeric" v-model.trim="code" type="digit" autocomplete="one-time-code" placeholder="6 位验证码" maxlength="6">
      <template #button>
        <VanButton size="small" native-type="button" :disabled="busy || wait > 0 || !email" @click="send">
          {{ wait ? wait + ' 秒后重发' : '发送验证码' }}
        </VanButton>
      </template>
    </VanField>
    </section>
    <p role="status">{{ error || (wait ? '验证码已发送，10 分钟内有效' : '') }}</p>
    <VanButton block round color="#087966" :loading="busy" :disabled="!email || code.length !== 6" native-type="submit">
      登录
    </VanButton>
    <VanButton v-if="wechat" block round native-type="button" :disabled="busy" @click="authorize">
      {{ scene === 'mp' ? '微信授权登录' : '微信扫码登录' }}
    </VanButton>
  </form>
</template>

<style scoped>
form { margin: clamp(16px, 9vh, 96px) auto; max-width: 400px; text-align: center; }
h1 { margin: 25px 0 30px; }
.robot { transform: scale(1.4); }
form .panel { padding: 10px; text-align: left; }
form :deep(.van-field__control) { font-size: 16px; }
form :deep(.van-field) { align-items: center; min-height: 58px; padding-inline: 10px; }
p { min-height: 22px; color: #80512a; font-size: 14px; }
form > button { margin-bottom: 14px; }
</style>
