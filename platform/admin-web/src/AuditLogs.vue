<script setup lang="ts">
import { ref } from 'vue'
import Listing from './Listing.vue'
import { date } from './devices'
type Entry = {id:number; actorType:string; actorId?:string; action:string; targetType:string; targetId?:string; ip?:string; at:string}
const actor = ref('')
</script>
<template>
  <!-- @vue-generic {Entry} -->
  <Listing :path="'/audit-logs?actorType='+actor" title="审计日志" placeholder="操作、目标类型、操作者或目标 ID">
    <template #filters>
      <select aria-label="操作者类型" v-model="actor">
        <option value="">全部操作者</option><option value="ADMIN">管理员</option><option value="APP">用户</option>
      </select>
    </template>
    <template #head><th>时间</th><th>操作者</th><th>操作</th><th>目标</th><th>来源 IP</th></template>
    <template #row="{ item }">
      <td>{{ date(item.at) }}</td><td>{{ item.actorType }} {{ item.actorId }}</td>
      <td class="mono">{{ item.action }}</td><td>{{ item.targetType }} {{ item.targetId }}</td><td>{{ item.ip || '—' }}</td>
    </template>
  </Listing>
</template>
