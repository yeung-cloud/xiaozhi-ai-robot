<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { copyRole, type Definition, type Template } from '../../shared/persona'
import { api, message } from './session'
const props = defineProps<{ current: Definition }>()
const emit = defineEmits<{ choose:[value: Definition] }>()
const list = ref<Template[]>([])
const selected = ref<Template>()
const more = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
let page = 0
async function load(next = false, operation?: 'create'|'edit'|'delete') {
  if (busy.value) return
  if (operation === 'delete' && !confirm('删除此个人模板？已保存的设备配置会保留。')) return
  busy.value = true
  notice.value = error.value = ''
  try {
    if (operation) {
      const url = operation === 'create' ? '/personas' : '/personas/'+selected.value?.id
      if (operation === 'delete') await api(url,'DELETE')
      else await api(url,operation === 'create' ? 'POST' : 'PUT',copyRole(props.current))
      notice.value = operation === 'delete' ? '已删除个人模板' : '已保存个人模板'
    }
    const n = next ? page+1 : 1
    const data = await api<{ items:Template[]; more:boolean }>('/personas?page='+n)
    if (!next) selected.value = undefined
    list.value = next ? [...list.value,...data.items] : data.items
    more.value = data.more
    page = n
  } catch (e) { error.value = message(e) }
  finally { busy.value = false }
}
function choose() {
  notice.value = ''
  if (selected.value) emit('choose',copyRole(selected.value))
}
onMounted(()=>load())
</script>
<template>
  <section>
    <label>从模板填入角色与音色
      <select v-model="selected" :disabled="busy" @change="choose">
        <option :value="undefined">选择模板</option>
        <option v-for="t in list" :key="t.id" :value="t">{{ t.system ? '系统' : '个人' }} · {{ t.persona.name }}</option>
      </select>
    </label>
    <button type="button" v-if="more" :disabled="busy" @click="load(true)">加载更多模板</button>
    <div class="row">
      <button type="button" :disabled="busy" @click="load(false,'create')">另存为个人模板</button>
      <template v-if="selected && !selected.system">
        <button type="button" :disabled="busy" @click="load(false,'edit')">更新模板</button>
        <button type="button" :disabled="busy" @click="load(false,'delete')">删除模板</button>
      </template>
    </div>
    <p v-if="notice" role="status">{{ notice }}，设备配置需单独保存。</p>
    <p v-if="error" role="alert">{{ error }} <button type="button" @click="load()">刷新</button></p>
  </section>
</template>
<style scoped>
section { margin-top: 16px; font-size: 14px; }
select { margin-top: 8px; display: block; width: 100%; border-radius: 10px; border: 1px solid #bddbd6;
  font-size: 16px; padding: 11px; color: inherit; background: white; }
.row { flex-wrap: wrap; gap: 4px; }
</style>
