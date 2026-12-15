<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElButton, ElInput, ElMessage, ElDialog, ElPagination } from 'element-plus'
import { useSession } from './session'
import { date, labels, report, type Device, type Page } from './devices'
import DeviceDetail from './DeviceDetail.vue'

const session = useSession()
const results = ref<Page<Device>>({ items: [], total: 0, page: 1, size: 15 })
const q = ref('')
const status = ref('')
const selected = ref<number>()
const loading = ref(false)
const saving = ref(false)
const dialog = ref(false)
const batch = ref(false)
const text = ref('')
const form = ref({ deviceId: '', model: '', serialNo: '' })
const error = ref('')
let sequence = 0

async function load(page = 1) {
  const current = ++sequence
  loading.value = true
  try {
    const params = new URLSearchParams({ q: q.value, status: status.value, page: String(page), size: '15' })
    const data = await session.api<Page<Device>>('/devices?' + params)
    if (current === sequence) {
      if (!data.items.length && page > 1) return await load(1)
      results.value = data
    }
  } catch (e) {
    report(e)
  } finally {
    if (current === sequence) loading.value = false
  }
}

function open(multiple: boolean) {
  batch.value = multiple
  error.value = text.value = ''
  form.value = { deviceId: '', model: 'CoreS3', serialNo: '' }
  dialog.value = true
}

async function readFile(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  text.value = ''
  if (file.size > 128 * 1024) {
    error.value = '文件不能超过 128 KB'
    return
  }
  try {
    text.value = await file.text()
    error.value = ''
  } catch {
    error.value = '文件读取失败，请重试'
  }
}

function rows() {
  const lines = text.value.trim().split(/\r?\n/)
  if (lines.length > 100) throw new Error('每次最多导入 100 台')
  return lines.map((line, i) => {
    const [deviceId, model, serialNo = '', extra] = line.split(/[,\t]/).map(v => v.trim())
    if (!/^[A-Za-z0-9_-]{1,64}$/.test(deviceId) || !model || model.length > 64 || serialNo.length > 128 || extra !== undefined) {
      throw new Error('请检查第 ' + (i + 1) + ' 行的设备 ID、型号和序列号')
    }
    return { deviceId, model, serialNo }
  })
}

async function save() {
  if (saving.value) return
  saving.value = true
  error.value = ''
  try {
    if (batch.value) {
      const devices = rows()
      await session.api('/devices/import', 'POST', { devices })
      ElMessage.success('已导入 ' + devices.length + ' 台设备')
    } else {
      const created = await session.api<Device>('/devices', 'POST', form.value)
      ElMessage.success('设备已注册')
      selected.value = created.id
    }
    dialog.value = false
    q.value = status.value = ''
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败'
  } finally {
    saving.value = false
  }
}
onMounted(() => load())
</script>

<template>
  <main class="layout">
    <div class="row heading">
      <h1>设备管理</h1>
      <div v-if="session.can('device:write')">
        <ElButton @click="open(true)">批量导入</ElButton>
        <ElButton type="primary" @click="open(false)">＋ 注册设备</ElButton>
      </div>
    </div>
    <section class="panel">
      <form class="row search" @submit.prevent="load()">
        <ElInput v-model.trim="q" placeholder="搜索设备 ID、型号或序列号" maxlength="128" clearable @clear="load()" />
        <select v-model="status" aria-label="设备状态" @change="load()">
          <option value="">全部状态</option>
          <option value="UNBOUND">未绑定</option><option value="BOUND">已绑定</option><option value="DISABLED">已禁用</option>
        </select>
        <ElButton native-type="submit" :loading="loading">查询</ElButton>
      </form>
      <div class="scroll">
        <table>
          <thead><tr><th>设备 ID</th><th>型号</th><th>序列号</th><th>状态</th><th>有效凭证</th><th>注册时间</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="device in results.items" :key="device.id">
              <td><button class="link mono" @click="selected = device.id">{{ device.deviceId }}</button></td>
              <td>{{ device.model }}</td><td>{{ device.serialNo || '—' }}</td>
              <td><span class="badge" :class="device.status">{{ labels[device.status] }}</span></td>
              <td>{{ device.activeCredentials }} / 4</td><td>{{ date(device.createdAt) }}</td>
              <td><button class="link" @click="selected = device.id">详情</button></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="!results.items.length" class="empty">
        <span class="logo"></span>
        {{ loading ? '正在读取设备…' : (status || q) ? '没有符合条件的设备' : '暂无设备' }}
      </div>
      <div class="row foot">
        <span>共 {{ results.total }} 台设备</span>
        <ElPagination layout="prev, pager, next" :pager-count="5" :page-size="results.size" :total="results.total"
          :current-page="results.page" @current-change="load" />
      </div>
    </section>

    <ElDialog v-model="dialog" :title="batch ? '批量导入' : '注册设备'" width="min(480px, 94vw)" destroy-on-close
      :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
      <form @submit.prevent="save">
        <template v-if="batch">
          <p>每行填写设备 ID、型号、可选序列号，用英文逗号或制表符分隔。无需表头，每批最多 100 台。任一行失败时整批不导入。</p>
          <input type="file" accept=".csv,.txt,.tsv" @change="readFile" />
          <label>导入内容<ElInput v-model="text" type="textarea" :rows="7" placeholder="robot-01,CoreS3,SN001" /></label>
        </template>
        <template v-else>
          <label>设备 ID<ElInput v-model.trim="form.deviceId" placeholder="1–64 位英数、下划线或连字符" maxlength="64" /></label>
          <label>型号<ElInput v-model.trim="form.model" maxlength="64" /></label>
          <label>序列号（可选）<ElInput v-model.trim="form.serialNo" maxlength="128" /></label>
        </template>
        <p role="alert">{{ error }}</p>
        <div class="actions">
          <ElButton :disabled="saving" @click="dialog = false">取消</ElButton>
          <ElButton type="primary" native-type="submit" :loading="saving" :disabled="batch ? !text.trim() : !form.deviceId || !form.model">
            {{ batch ? '确认导入' : '确认注册' }}
          </ElButton>
        </div>
      </form>
    </ElDialog>
    <DeviceDetail v-if="selected" :id="selected" :key="selected" @close="selected = undefined" @change="load(results.page)" />
  </main>
</template>
