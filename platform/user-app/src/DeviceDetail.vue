<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { api, message } from './session'

type Detail = {
  deviceId: string; nickname?: string; model: string; online: boolean; status: string
  modVersion?: string; firmwareVersion?: string; lastSeenAt?: string; version: number
}
const props = defineProps<{deviceId: string}>()
const emit = defineEmits<{navigate: [path:string]}>()
const device = ref<Detail>()
const base = '/devices/'+props.deviceId
const busy = ref(false)
const error = ref('')
async function load(remove = false) {
  if (busy.value) return
  if (remove && !confirm('确认解绑 '+props.deviceId+'？配置将恢复默认。解绑后将无法查看记录，如需删除请先清空。')) return
  busy.value = true
  error.value = ''
  try {
    if (remove) {
      await api(base+'/binding','DELETE')
      emit('navigate','/')
    } else device.value = await api(base)
  } catch (e) { error.value = message(e) }
  finally { busy.value = false }
}
onMounted(()=>load())
</script>
<template>
  <div class="row"><h1>设备详情</h1><button @click="load()" :disabled="busy">刷新</button></div>
  <p role="alert" v-if="error">{{ error }}</p>
  <template v-if="device">
    <section class="panel">
      <div class="row">
        <strong>{{ device.nickname || device.model }}</strong>
        <span class="presence" :class="{ online: device.online }">{{ device.online ? '在线' : '离线' }}</span>
      </div>
      <dl>
        <dt>设备 ID</dt><dd>{{ device.deviceId }}</dd>
        <dt>型号</dt><dd>{{ device.model }}</dd>
        <dt>上次连接</dt><dd>{{ device.lastSeenAt ? new Date(device.lastSeenAt).toLocaleString() : '暂无记录' }}</dd>
        <dt>固件版本</dt><dd>{{ device.firmwareVersion || '未上报' }}</dd>
        <dt>MOD 版本</dt><dd>{{ device.modVersion || '未上报' }}</dd>
        <dt>配置版本</dt><dd>{{ device.version }}</dd>
      </dl>
    </section>
    <section class="panel menu">
      <p v-if="device.status === 'DISABLED'">设备已禁用，配置暂不可用。</p>
      <template v-else>
        <button @click="emit('navigate',base+'/config')">设备配置 <span>昵称、角色与音量 ›</span></button>
        <button @click="emit('navigate',base+'/faces')">表情库 <span>编辑与应用 ›</span></button>
      </template>
      <button @click="emit('navigate',base+'/chats')">聊天记录 <span>查看与删除 ›</span></button>
    </section>
    <button class="remove" :disabled="busy" @click="load(true)">解除绑定</button>
  </template>
</template>
<style scoped>
h1 { margin: 0; }
dl { display: grid; grid-template-columns: auto minmax(0,1fr); margin-bottom: 0; gap: 12px; font-size: 14px; }
dt, button span { color: #587079; }
dd { margin: 0; text-align: right; }
.menu { padding-block: 8px; }
.menu button { display: flex; align-items: center; justify-content: space-between; min-height: 52px; width: 100%; }
.menu button + button { border-top: 1px solid #edf4f3; }
.menu span { font-size: 13px; }
button.remove { display: block; margin: auto; color: #ae4137; }
</style>
