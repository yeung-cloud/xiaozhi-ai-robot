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

async function load(page = 1, remove?: Device) {
  if (busy.value) return
  if (remove && !window.confirm('确认解绑 ' + remove.deviceId + '？设备配置将恢复默认。')) return
  error.value = ''
  busy.value = true
  try {
    if (remove) await api('/devices/' + encodeURIComponent(remove.deviceId) + '/binding', 'DELETE')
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
  <button @click="emit('navigate','/faces')">我的表情库</button>
  <p v-if="busy" role="status">正在更新设备…</p>
  <p v-if="error" role="alert">{{ error }} <button @click="load()">刷新</button></p>
  <template v-if="list">
    <p v-if="!list.total">还没有绑定设备。扫描小智屏幕上的二维码，或输入 6 位配对码。</p>
    <article v-for="item in list.items" :key="item.deviceId" class="panel">
      <div class="row"><strong>{{ item.nickname || item.model }}</strong>{{ item.online ? '在线' : '离线' }}</div>
      <p>{{ item.deviceId }}</p>
      <div class="row">
        <button :disabled="busy" @click="emit('navigate','/devices/'+item.deviceId+'/config')">配置设备</button>
        <button @click="emit('navigate','/devices/'+item.deviceId+'/faces')">表情库</button>
        <button @click="emit('navigate','/devices/'+item.deviceId+'/chats')">聊天记录</button>
      </div>
      <div class="row">
        <button :disabled="busy" @click="load(1, item)">解除绑定</button>
      </div>
    </article>
    <div class="row">
      <button v-if="list.page > 1" :disabled="busy" @click="load(list.page - 1)">上一页</button>
      <button v-if="list.page * list.size < list.total" :disabled="busy" @click="load(list.page + 1)">下一页</button>
    </div>
  </template>
  <VanButton block round color="#087966" @click="emit('bind')">绑定设备</VanButton>
</template>
