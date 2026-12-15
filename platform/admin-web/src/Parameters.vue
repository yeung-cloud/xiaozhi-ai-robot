<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElButton, ElMessage } from 'element-plus'
import { useSession } from './session'
import { report } from './devices'

type Parameter = {key:string; value:number; description:string}
const session = useSession()
const items = ref<Parameter[]>([])
const busy = ref(false)
async function sync(item?:Parameter) {
  busy.value = true
  try {
    if (item) {
      await session.api('/parameters/'+item.key,'PUT',{value:item.value})
      ElMessage.success('已保存，新配对会话将使用此有效期')
    }
    items.value = await session.api('/parameters')
  } catch(e) { report(e) }
  finally { busy.value = false }
}
onMounted(()=>sync())
</script>
<template>
  <main class="layout">
    <div class="heading row"><h1>系统参数</h1><ElButton :disabled="busy" @click="sync()">刷新</ElButton></div>
    <form class="panel search" v-for="item in items" :key="item.key" @submit.prevent="sync(item)">
      <h2>{{ item.description }}</h2>
      <label>{{ item.key }}<input type="number" v-model.number="item.value" min="1" max="3600" required /></label>
      <p>仅影响新签发的配对码，已有配对码的过期时间保持不变。</p>
      <ElButton native-type="submit" type="primary" :loading="busy">保存参数</ElButton>
    </form>
  </main>
</template>
<style scoped>
form { max-width: 520px; }
</style>
