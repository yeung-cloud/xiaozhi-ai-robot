<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { createFaceAsset, parseFaceAsset } from '../../web/editor/face-assets.mjs'
import FacePreview from './FacePreview.vue'
import { emotions, type Face } from './face'

type Asset = { id: number; system: boolean; status: 'PENDING'|'APPROVED'|'REJECTED'; sha256: string; content: Face }
const props = defineProps<{
  api: <T>(path: string, method?: string, body?: object) => Promise<T>
  admin?: boolean
  deviceId?: string
}>()
const status = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已拒绝' }
const path = '/assets/faces'
const page = ref(1)
const rows = ref<{items: Asset[]; more: boolean}>()
const draft = ref<Face>()
const editId = ref<number>()
const busy = ref(false)
const error = ref('')
const notice = ref('')
const source = ref('')

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = notice.value = ''
  try { await action() }
  catch (e) { window.scrollTo(0,0); error.value = e instanceof Error && !(e instanceof TypeError) ? e.message : '请求失败，请重试' }
  finally { busy.value = false }
}
async function load(n = 1) {
  rows.value = await props.api(path + '?size=12&page=' + n)
  page.value = n
}
function edit(item?: Asset) {
  editId.value = item?.id
  draft.value = createFaceAsset(item?.content ?? { name: '我的表情', primary: '#a3f6dc', secondary: '#13344d' })
  source.value = error.value = notice.value = ''
  window.scrollTo(0,0)
}
function importJson() {
  try {
    draft.value = parseFaceAsset(source.value)
    error.value = ''
  } catch { error.value = '表情格式或尺寸有误，请检查 v1 JSON。' }
}
function save() {
  run(async () => {
    const id = editId.value
    await props.api(id ? path+'/'+id : path, id ? 'PUT' : 'POST', draft.value)
    draft.value = undefined
    notice.value = '表情已保存'
    await load(id ? page.value : 1)
  })
}
function remove(item: Asset) {
  if (!confirm('删除「' + item.content.name + '」？已应用的设备配置会保留。')) return
  run(async () => {
    await props.api(path+'/'+item.id, 'DELETE')
    await load()
  })
}
function apply(item: Asset) {
  run(async () => {
    const base = '/devices/'+props.deviceId
    const { version } = await props.api<{version:number}>(base+'/config')
    await props.api(base+'/face','POST',{version,assetId:item.id})
    window.scrollTo(0,0)
    notice.value = '已将「' + item.content.name + '」的情绪和配色应用到 ' + props.deviceId
  })
}
function review(item: Asset, status: string) {
  run(async () => {
    await props.api(path+'/'+item.id+'/review','POST',{status,sha256:item.sha256})
    await load(page.value)
  })
}
onMounted(() => run(() => load()))
</script>

<template>
  <section class="library">
    <div class="tools">
      <h1>{{ admin ? '表情预设与审核' : '表情库' }}</h1>
      <button :disabled="busy" @click="draft ? draft = undefined : edit()">{{ draft ? '取消编辑' : admin ? '新建预设' : '创建表情' }}</button>
    </div>
    <p>网页预览展示静态几何形状。{{ deviceId ? '应用到 ' + deviceId + ' 时，' : '' }}设备同步情绪和双色。</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }} <button v-if="!draft" @click="run(() => load(page))">刷新</button></p>
    <form v-if="draft" class="panel" @submit.prevent="save">
      <FacePreview :face="draft" />
      <label>名称<input v-model.trim="draft.name" required maxlength="64" /></label>
      <label>情绪<select v-model="draft.emotion">
        <option v-for="(name,id) in emotions" :key="id" :value="id">{{ name }}</option>
      </select></label>
      <div class="tools">
        <label>主色<input type="color" v-model="draft.colors.primary" /></label>
        <label>辅色<input type="color" v-model="draft.colors.secondary" /></label>
      </div>
      <label>嘴部开合<input type="range" min="0" max="1" step="0.01" v-model.number="draft.mouth" /></label>
      <label v-for="(eye,key) in draft.shape.eyes" :key="key">{{ key === 'left' ? '左眼' : '右眼' }}水平位置
        <input type="range" :min="eye.eyelidWidth/2" :max="draft.canvas.width-eye.eyelidWidth/2" v-model.number="eye.x" />
      </label>
      <details>
        <summary @click="source = JSON.stringify(draft, null, 2)">高级参数 · v1 JSON</summary>
        <textarea aria-label="表情 JSON" v-model="source" rows="9" spellcheck="false"></textarea>
        <button type="button" @click="importJson">将 JSON 载入预览</button>
      </details>
      <button class="primary" :disabled="busy" type="submit">保存表情</button>
    </form>
    <p role="status" v-else-if="busy && !rows">正在加载表情…</p>
    <template v-else-if="rows">
      <p v-if="!rows.items.length">还没有表情，可以创建第一个表情。</p>
      <div class="gallery">
        <article v-for="item in rows.items" :key="item.id" class="panel">
          <FacePreview :face="item.content" />
          <h3>{{ item.content.name }} · {{ emotions[item.content.emotion] }}</h3>
          <small>{{ item.system ? '系统预设' : status[item.status] }}</small>
          <div class="tools">
            <template v-if="!!admin === item.system">
              <button :disabled="busy" @click="edit(item)">编辑</button>
              <button :disabled="busy" @click="remove(item)">删除</button>
            </template>
            <template v-else-if="admin">
              <button :disabled="busy || item.status === 'APPROVED'" @click="review(item,'APPROVED')">通过</button>
              <button :disabled="busy || item.status === 'REJECTED'" @click="review(item,'REJECTED')">拒绝</button>
            </template>
            <button v-if="deviceId" :disabled="busy || item.status === 'REJECTED'" @click="apply(item)">应用到设备</button>
          </div>
        </article>
      </div>
      <div class="tools">
        <button :disabled="busy || page === 1" @click="run(() => load(page-1))">上一页</button>
        <span>第 {{ page }} 页</span>
        <button :disabled="busy || !rows.more" @click="run(() => load(page+1))">下一页</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.library { overflow-wrap: anywhere; }
.tools { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
h1 { margin: 0; font-size: 24px; }
.gallery { display:grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,260px),1fr)); gap: 14px; margin-bottom: 20px; }
.panel { padding: 20px; margin: 0; }
form { max-width: 500px; }
h3 { margin: 15px 0 4px; }
small { color: #526c73; }
label { display: grid; gap: 6px; margin: 12px 0; flex: 1; }
input, select, textarea { box-sizing: border-box; border-radius: 8px; border: 1px solid #b5d6d2; padding: 7px; width: 100%; min-height: 40px; font-size: 16px; accent-color: #087966; }
summary { cursor: pointer; margin: 12px 0; }
button { background: transparent; font: inherit; border: 0; cursor: pointer; color: #087966; min-height: 44px; }
button.primary { width: 100%; border-radius: 24px; background: #087966; color: white; margin-top: 10px; }
button:disabled { opacity: .45; }
</style>
