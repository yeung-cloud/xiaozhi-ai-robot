<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, message } from './session'

type Chat = { id: number; role: 'USER' | 'ASSISTANT'; content: string; at: string }
const props = defineProps<{ deviceId: string }>()
const path = '/devices/' + props.deviceId + '/chats'
const items = ref<Chat[]>([])
const cursor = ref<number | null>()
const busy = ref(false)
const error = ref('')

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) { error.value = message(e) }
  finally { busy.value = false }
}
function load(older = false) {
  run(async () => {
    const page = await api<{items:Chat[];nextCursor:number|null}>(path + (older ? '?cursor='+cursor.value : ''))
    items.value = older ? items.value.concat(page.items) : page.items
    cursor.value = page.nextCursor
  })
}
function remove(id?: number) {
  if (!confirm(id ? '永久删除这条消息？' : '永久清空此设备的全部聊天记录？')) return
  run(async () => {
    await api(path + (id ? '/'+id : ''), 'DELETE')
    items.value = id ? items.value.filter(m => m.id !== id) : []
    if (!id) cursor.value = null
  })
}
onMounted(() => load())
</script>
<template>
  <h1>聊天记录</h1>
  <p>{{ deviceId }} · 最新消息在前，仅保存文字转写</p>
  <div class="row">
    <button :disabled="busy" @click="load()">刷新</button>
    <button v-if="items.length || cursor" :disabled="busy" @click="remove()">清空全部</button>
  </div>
  <p v-if="error" role="alert">{{ error }}</p>
  <p v-else-if="!items.length && cursor === null">暂无聊天记录</p>
  <article v-for="m in items" :key="m.id" class="panel" :class="{ mine: m.role === 'USER' }">
    <strong>{{ m.role === 'USER' ? '我' : '小智' }}</strong>
    <p>{{ m.content }}</p>
    <div class="row"><small>{{ new Date(m.at).toLocaleString() }}</small>
      <button :disabled="busy" @click="remove(m.id)">删除</button>
    </div>
  </article>
  <button v-if="cursor" :disabled="busy" @click="load(true)">查看更早消息</button>
  <p v-if="busy" role="status">正在更新…</p>
</template>
<style scoped>
.mine { background: #daf4ec; }
article p { color: inherit; white-space: pre-wrap; }
</style>
