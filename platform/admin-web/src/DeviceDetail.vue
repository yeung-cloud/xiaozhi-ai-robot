<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElButton, ElDialog, ElDrawer, ElInput, ElMessage, ElMessageBox, ElPagination } from 'element-plus'
import { useSession } from './session'
import { date, labels, report, type Device, type Credential, type Page } from './devices'

const props = defineProps<{ id: number }>()
const emit = defineEmits(['close', 'change'])
const session = useSession()
const base = '/devices/' + props.id
const path = base + '/credentials'
const device = ref<Device>()
const list = ref<Page<Credential>>()
const editing = ref(false)
const model = ref('')
const serial = ref('')
const busy = ref(false)
const issuing = ref(false)
const previous = ref<number>()
const days = ref(365)
const grace = ref(0)
const secret = ref('')
const secretId = ref(0)
let sequence = 0

async function load(page = 1) {
  const seq = ++sequence
  try {
    const [details, result] = await Promise.all([
      session.api<Device>(base), session.api<Page<Credential>>(path + '?size=5&page=' + page),
    ])
    if (seq !== sequence) return
    device.value = details
    list.value = result
  } catch (e) {
    report(e)
  }
}

async function mutate(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  try {
    await action()
    emit('change')
    await load()
  } catch (e) {
    report(e)
  } finally {
    busy.value = false
  }
}

function edit() {
  model.value = device.value!.model
  serial.value = device.value!.serialNo || ''
  editing.value = true
}

function save() {
  mutate(async () => {
    await session.api(base, 'PUT', { model: model.value, serialNo: serial.value })
    editing.value = false
  })
}

async function confirmRemoval(cid?: number) {
  try {
    await ElMessageBox.confirm(cid ? '吊销后该凭证将失效，无法恢复。' : '将永久删除此设备的注册记录。',
      cid ? '吊销凭证 #' + cid : '删除设备', { type: 'warning', confirmButtonText: cid ? '确认吊销' : '确认删除', cancelButtonText: '取消' })
    if (cid) {
      await mutate(async () => { await session.api(path + '/' + cid, 'DELETE') })
    } else {
      await session.api(base, 'DELETE')
      emit('change')
      emit('close')
    }
  } catch (e) {
    report(e)
  }
}

async function forceUnbind() {
  try {
    await ElMessageBox.confirm('当前用户将失去设备访问权限，设备配置将恢复默认。', '强制解绑 ' + device.value?.deviceId,
      { type: 'warning', confirmButtonText: '确认解绑', cancelButtonText: '取消' })
    await mutate(async () => { await session.api(base + '/force-unbind', 'POST') })
  } catch (e) {
    report(e)
  }
}

function prepare(cid?: number) {
  previous.value = cid
  days.value = 365
  grace.value = 0
  issuing.value = true
}

function issue() {
  mutate(async () => {
    const rotation = previous.value
    const response = await session.api<{ token: string; credential: Credential }>(
      rotation ? path + '/' + rotation + '/rotate' : path, 'POST',
      rotation ? { validDays: days.value, graceSeconds: grace.value } : { validDays: days.value },
    )
    secretId.value = response.credential.id
    secret.value = response.token
    issuing.value = false
  })
}

async function copy() {
  try {
    await navigator.clipboard.writeText(secret.value)
    ElMessage.success('已复制，请安全保存')
  } catch {
    ElMessage.warning('浏览器无法访问剪贴板，请手动复制')
  }
}

onMounted(() => load())
</script>

<template>
  <ElDrawer :model-value="true" title="设备详情" size="min(580px, 100vw)" :show-close="!busy"
    :close-on-click-modal="!busy && !secret" :close-on-press-escape="!busy && !secret" @closed="emit('close')">
    <template v-if="device && list">
      <div class="row">
        <h2 class="mono">{{ device.deviceId }}</h2>
        <span class="badge" :class="device.status">{{ labels[device.status] }}</span>
      </div>
      <dl>
        <dt>型号</dt><dd>{{ device.model }}</dd>
        <dt>序列号</dt><dd>{{ device.serialNo || '—' }}</dd>
        <dt>昵称</dt><dd>{{ device.nickname || '—' }}</dd>
        <dt>固件 / MOD</dt><dd>{{ device.firmwareVersion || '—' }} / {{ device.modVersion || '—' }}</dd>
        <dt>连接状态</dt><dd>{{ device.online ? '在线' : '离线' }}</dd>
        <dt>最近连接</dt><dd>{{ date(device.lastSeenAt) }} · {{ device.lastIp || '—' }}</dd>
        <dt>注册时间</dt><dd>{{ date(device.createdAt) }}</dd>
      </dl>
      <div v-if="session.can('device:write')" class="row">
        <button class="link" @click="edit">编辑资料</button>
        <button v-if="device.status === 'BOUND'" class="link danger" :disabled="busy" @click="forceUnbind">强制解绑</button>
        <button v-if="!list.total && device.status === 'UNBOUND'" class="link danger" @click="confirmRemoval()">删除设备</button>
      </div>
      <div class="row section">
        <h3>凭证 · {{ device.activeCredentials }} / 4 有效</h3>
        <ElButton v-if="session.can('credential:write')" type="primary"
          :disabled="busy || device.activeCredentials >= 4 || device.status === 'DISABLED'" @click="prepare()">签发凭证</ElButton>
      </div>
      <p v-if="!list.total">尚未签发凭证</p>
      <article v-for="item in list.items" :key="item.id">
        <div class="row">
          <strong>#{{ item.id }}</strong>
          <span class="badge" :class="item.status">{{ labels[item.status] }}</span>
          <div v-if="session.can('credential:write')" class="tools">
            <button v-if="item.status === 'ACTIVE' && device.status !== 'DISABLED'" class="link"
              :disabled="busy" @click="prepare(item.id)">轮换</button>
            <button v-if="!['EXPIRED','REVOKED'].includes(item.status)" class="link danger"
              :disabled="busy" @click="confirmRemoval(item.id)">吊销</button>
          </div>
        </div>
        <p>{{ date(item.notBefore) }} 生效 · {{ date(item.revokedAt || item.expiresAt) }} {{ item.revokedAt ? '吊销' : '到期' }}</p>
      </article>
      <ElPagination v-if="list.total > 5" :total="list.total" :current-page="list.page" :page-size="5"
        layout="prev, pager, next" @current-change="load" />
    </template>
  </ElDrawer>
  <ElDialog v-model="editing" title="编辑设备资料" width="min(430px, 94vw)">
    <label>型号<ElInput v-model.trim="model" maxlength="64" /></label>
    <label>序列号<ElInput v-model.trim="serial" maxlength="128" /></label>
    <div class="actions"><ElButton type="primary" :disabled="!model" :loading="busy" @click="save">保存</ElButton></div>
  </ElDialog>
  <ElDialog v-model="issuing" :title="previous ? '轮换凭证 #' + previous : '签发凭证'" width="min(430px, 94vw)"
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
    <form @submit.prevent="issue">
      <label>新凭证有效期（天）<input type="number" v-model.number="days" required min="1" max="3650" /></label>
      <label v-if="previous">旧凭证交接期
        <select v-model.number="grace">
          <option :value="0">立即吊销</option><option :value="600">10 分钟</option><option :value="3600">1 小时</option>
        </select>
      </label>
      <p>新凭证明文仅在本次操作后显示一次。</p>
      <div class="actions"><ElButton type="primary" native-type="submit" :loading="busy">{{ previous ? '确认轮换' : '确认签发' }}</ElButton></div>
    </form>
  </ElDialog>
  <ElDialog :model-value="!!secret" :title="'凭证 #' + secretId + ' 已签发'" width="min(470px, 94vw)" destroy-on-close
    :show-close="false" :close-on-click-modal="false" :close-on-press-escape="false">
    <p>请立即安全保存。关闭后无法再次查看，如遗失请吊销并重新签发。</p>
    <code class="secret">{{ secret }}</code>
    <div class="actions">
      <ElButton @click="copy">复制凭证</ElButton>
      <ElButton type="primary" @click="secret = ''">已保存，关闭</ElButton>
    </div>
  </ElDialog>
</template>

<style scoped>
dl { display: grid; grid-template-columns: 112px 1fr; gap: 13px; margin: 22px 0; }
dt, p { color: #62768b; }
dd { margin: 0; overflow-wrap: anywhere; }
.section { margin-top: 28px; border-top: 1px solid #dce3ea; padding: 18px 0; justify-content: space-between; }
article { border: 1px solid #dce3ea; border-radius: 12px; padding: 16px; margin-bottom: 12px; }
article p { margin-bottom: 0; font-size: 13px; }
.tools { margin-left: auto; display: flex; gap: 16px; }
.secret { display: block; padding: 16px; background: #eff7f6; color: #124744; font-size: 16px; user-select: all; overflow-wrap: anywhere; }
</style>
