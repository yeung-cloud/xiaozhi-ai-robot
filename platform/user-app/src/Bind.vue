<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Button as VanButton } from 'vant'
import 'vant/es/button/style'
import { api, message } from './session'

type Proof = { token: string } | { shortCode: string }
type Preview = { model: string; suffix: string; status: string }
const props = defineProps<{ token?: string }>()
const emit = defineEmits(['done', 'clear'])
const code = ref('')
const busy = ref(false)
const error = ref('')
const preview = ref<Preview>()
let proof: Proof | undefined

async function resolve(value: Proof) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    preview.value = await api<Preview>('/pairing/resolve', 'POST', value)
    proof = value
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

async function confirm() {
  if (busy.value || !proof) return
  busy.value = true
  error.value = ''
  try {
    preview.value = await api<Preview>('/pairing/confirm', 'POST', proof)
    resetProof()
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

function resetProof() {
  proof = undefined
  code.value = ''
  emit('clear')
}

onMounted(() => {
  if (props.token) resolve({ token: props.token })
})
</script>

<template>
  <h1>{{ preview?.status === 'BOUND' ? '绑定成功' : '绑定小智' }}</h1>
  <section v-if="preview" class="panel">
    <h2>{{ preview.model }}</h2>
    <p>设备尾号 ···· {{ preview.suffix }}</p>
    <template v-if="preview.status === 'BOUND'">
      <p>这台小智已绑定到你的账号。</p>
      <VanButton block round color="#087966" @click="emit('done')">查看我的设备</VanButton>
    </template>
    <template v-else>
      <p>设备尚未绑定。请核对型号和尾号，确认是你面前的这台小智。</p>
      <VanButton block round color="#087966" :loading="busy" @click="confirm">确认绑定</VanButton>
      <button :disabled="busy" @click="resetProof(); preview = undefined; error = ''">改用其他配对码</button>
    </template>
  </section>
  <form v-else class="panel" @submit.prevent="resolve({ shortCode: code })">
    <label for="pair-code">输入小智屏幕上的 6 位配对码</label>
    <input id="pair-code" v-model="code" type="text" inputmode="numeric" autocomplete="off"
      maxlength="6" pattern="[0-9]{6}" placeholder="000000" required />
    <VanButton block round color="#087966" native-type="submit" :loading="busy"
      :disabled="!/^[0-9]{6}$/.test(code)">查找设备</VanButton>
    <p>配对码有时效，请勿转发给他人。</p>
  </form>
  <p v-if="error" role="alert">{{ error }}</p>
</template>

<style scoped>
input { display: block; box-sizing: border-box; width: 100%; border: 1px solid #bddbd6;
  border-radius: 14px; padding: 16px 0 16px .32em; color: #173853; text-align: center;
  font: 600 28px monospace; letter-spacing: .32em; margin: 20px 0; }
input:focus { outline: 2px solid #087966; }
input::placeholder { color: #93ada9; }
form p { margin-bottom: 0; text-align: center; font-size: 14px; }
</style>
