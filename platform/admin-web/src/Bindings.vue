<script setup lang="ts">
import { ref } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { date, report } from './devices'
import { useSession } from './session'
import Listing from './Listing.vue'

type Binding = {id:number; deviceId:string; userId:number; nickname?:string; model:string; email?:string; boundAt?:string}
const session = useSession()
const list = ref<{refresh():Promise<void>}>()
const busy = ref(false)
async function release(item: Binding) {
  const warning = '确认解除 '+item.deviceId+' 与用户 #'+item.userId+' 的绑定？设备配置将恢复默认。'
  if (!await ElMessageBox.confirm(warning,'强制解绑',{type:'warning',confirmButtonText:'确认解绑',cancelButtonText:'取消'}).then(()=>true,()=>false)) return
  busy.value = true
  try {
    await session.api('/devices/'+item.id+'/force-unbind?ownerId='+item.userId,'POST')
    ElMessage.success('已解除绑定')
    await list.value?.refresh()
  } catch (e) { report(e) }
  finally { busy.value = false }
}
</script>
<template>
  <!-- @vue-generic {Binding} -->
  <Listing ref="list" path="/bindings" title="绑定关系" placeholder="设备 ID、用户 ID 或邮箱">
    <template #head><th>设备 ID</th><th>设备名称</th><th>用户 ID</th><th>邮箱</th><th>绑定时间</th><th>操作</th></template>
    <template #row="{ item }">
      <td class="mono">{{ item.deviceId }}</td><td>{{ item.nickname || item.model }}</td><td>{{ item.userId }}</td>
      <td>{{ item.email || '—' }}</td><td>{{ date(item.boundAt) }}</td>
      <td><button class="link danger" :disabled="busy" @click="release(item)">强制解绑</button></td>
    </template>
  </Listing>
</template>
