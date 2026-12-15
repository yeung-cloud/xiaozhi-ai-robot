<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Button as VanButton } from 'vant'
import 'vant/es/button/style'
import { api, message } from './session'

type Device = { deviceId: string; nickname?: string; model: string; online: boolean }
const emit = defineEmits<{ bind: [], navigate: [path: string] }>()
const list = ref<{ items: Device[]; total: number; page: number; size: number }>()
const busy = ref(false)
const error = ref('')

async function load(page = 1) {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try {
    list.value = await api('/devices?page=' + page)
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}
onMounted(() => load())
</script>

<template>
  <div class="row">
    <h1>我的设备</h1>
    <button @click="emit('navigate','/faces')">我的表情库</button>
  </div>
  <p v-if="busy" role="status">正在更新设备…</p>
  <p v-if="error" role="alert">{{ error }} <button @click="load()">刷新</button></p>
  <template v-if="list">
    <p v-if="!list.total">还没有绑定设备。扫描小智屏幕上的二维码，或输入 6 位配对码。</p>
    <article v-for="item in list.items" :key="item.deviceId" class="panel">
      <button class="card" @click="emit('navigate','/devices/'+item.deviceId)">
        <span class="robot" aria-hidden="true"></span>
        <span class="name">{{ item.nickname || item.model }}<small>{{ item.deviceId }}</small></span>
        <span class="presence" :class="{ online: item.online }">{{ item.online ? '在线' : '离线' }}</span>
        <span aria-hidden="true">›</span>
      </button>
    </article>
    <div class="row">
      <button v-if="list.page > 1" :disabled="busy" @click="load(list.page - 1)">上一页</button>
      <button v-if="list.page * list.size < list.total" :disabled="busy" @click="load(list.page + 1)">下一页</button>
    </div>
  </template>
  <VanButton block round color="#087966" @click="emit('bind')">绑定设备</VanButton>
</template>

<style scoped>
h1 { margin: 0; }
article.panel { padding: 6px 16px; }
.card { display: flex; align-items: center; gap: 12px; width: 100%; text-align: left; }
.name { flex: 1; min-width: 0; font-weight: 650; font-size: 18px; color: #173853; overflow-wrap: anywhere; }
small { display: block; font-weight: 400; color: #587079; margin-top: 4px; font-size: 13px; }
</style>
