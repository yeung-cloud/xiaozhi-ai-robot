<script setup lang="ts" generic="T extends { id: number }">
import { onMounted, ref, shallowRef } from 'vue'
import { ElButton, ElInput } from 'element-plus'
import { useSession } from './session'
import { report } from './devices'

const props = defineProps<{ title: string; path: string; placeholder: string }>()
defineSlots<{
  head(): unknown
  row(props: { item: T }): unknown
  filters?(): unknown
  actions?(): unknown
}>()
const session = useSession()
const page = ref(1)
const q = ref('')
const busy = ref(false)
const data = shallowRef<{ items: T[]; more: boolean }>()
let sequence = 0

async function load(n = 1) {
  const current = ++sequence
  busy.value = true
  try {
    const params = new URLSearchParams({ q: q.value, page: String(n) })
    const url = props.path + (props.path.includes('?') ? '&' : '?') + params
    const result = await session.api<{ items:T[]; more:boolean }>(url)
    if (current !== sequence) return
    if (n > 1 && !result.items.length) return await load(n-1)
    data.value = result
    page.value = n
  } catch (e) { report(e) }
  finally { if (current === sequence) busy.value = false }
}
defineExpose({ refresh: () => load(page.value), reset: () => load() })
onMounted(() => load())
</script>

<template>
  <main class="layout">
    <div class="heading row"><h1>{{ title }}</h1><slot name="actions" /></div>
    <section class="panel">
      <form class="search row" @submit.prevent="load()">
        <ElInput v-model.trim="q" clearable :placeholder="placeholder" maxlength="100" />
        <slot name="filters" />
        <ElButton type="primary" native-type="submit" :loading="busy">查询</ElButton>
      </form>
      <div class="scroll">
        <table>
          <thead><tr><slot name="head" /></tr></thead>
          <tbody><tr v-for="item in data?.items" :key="item.id"><slot name="row" :item="item" /></tr></tbody>
        </table>
      </div>
      <div v-if="data && !data.items.length" class="empty">暂无匹配记录</div>
      <div class="foot row">
        <span>第 {{ page }} 页</span>
        <div>
          <ElButton :disabled="busy || page === 1" @click="load(page-1)">上一页</ElButton>
          <ElButton :disabled="busy || !data?.more" @click="load(page+1)">下一页</ElButton>
        </div>
      </div>
    </section>
  </main>
</template>
