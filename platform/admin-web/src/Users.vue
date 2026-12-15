<script setup lang="ts">
import { ref } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { date, report } from './devices'
import { useSession } from './session'
import Listing from './Listing.vue'

type User = { id:number; email?:string; nickname?:string; status:string; devices:number; createdAt:string }
const session = useSession()
const list = ref<{ refresh():Promise<void> }>()
const saving = ref(false)
async function toggle(user:User) {
  const ban = user.status === 'ACTIVE'
  const action = ban ? '封禁' : '解封'
  const suffix = ban ? '所有登录会话将失效，设备仍保留绑定。' : '用户可以重新登录。'
  if (!await ElMessageBox.confirm('确认'+action+'用户 #'+user.id+'？'+suffix,action+'用户',
    {confirmButtonText:'确认'+action,cancelButtonText:'取消'}).then(()=>true,()=>false)) return
  saving.value = true
  try {
    await session.api('/users/'+user.id,'PATCH',{status: ban ? 'BANNED' : 'ACTIVE'})
    ElMessage.success('已'+action)
    await list.value?.refresh()
  } catch(e) { report(e) }
  finally { saving.value = false }
}
</script>
<template>
  <!-- @vue-generic {User} -->
  <Listing ref="list" path="/users" title="用户管理" placeholder="用户 ID、昵称或邮箱">
    <template #head><th>用户 ID</th><th>昵称</th><th>邮箱</th><th>设备数</th><th>注册时间</th><th>状态</th><th>操作</th></template>
    <template #row="{ item }">
      <td>{{ item.id }}</td><td>{{ item.nickname || '—' }}</td><td>{{ item.email || '—' }}</td>
      <td>{{ item.devices }}</td><td>{{ date(item.createdAt) }}</td>
      <td><span class="badge" :class="item.status === 'ACTIVE' ? 'ACTIVE' : 'DISABLED'">{{ item.status === 'ACTIVE' ? '正常' : '已封禁' }}</span></td>
      <td><button class="link" :class="{danger:item.status==='ACTIVE'}" :disabled="saving" @click="toggle(item)">{{ item.status === 'ACTIVE' ? '封禁' : '解封' }}</button></td>
    </template>
  </Listing>
</template>
