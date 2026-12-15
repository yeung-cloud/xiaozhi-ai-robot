<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElButton, ElDialog, ElInput, ElMessageBox, ElMessage } from 'element-plus'
import { useSession } from './session'
import { report } from './devices'
import { copyRole, type Template } from '../../shared/persona'
import Listing from './Listing.vue'

const session = useSession()
const list = ref<{reset():Promise<void>}>()
const dialog = ref(false)
const saving = ref(false)
const id = ref<number>()
const draft = ref(copyRole())
const voices = ref<string[]>([])
onMounted(async () => {
  try { voices.value = await session.api('/voices') }
  catch (e) { report(e) }
})
function edit(item?:Template) {
  draft.value = copyRole(item)
  id.value = item?.id
  dialog.value = true
}
async function save(remove?:Template) {
  if (saving.value) return
  if (remove && !await ElMessageBox.confirm('删除「'+remove.persona.name+'」？已保存的设备配置不受影响。','删除模板', {confirmButtonText:'确认删除',cancelButtonText:'取消'})
    .then(()=>true,()=>false)) return
  saving.value = true
  try {
    if (remove) await session.api('/personas/'+remove.id,'DELETE')
    else await session.api(id.value ? '/personas/'+id.value : '/personas', id.value ? 'PUT' : 'POST',draft.value)
    dialog.value = false
    ElMessage.success(remove ? '已删除' : '已保存')
    await list.value?.reset()
  } catch(e) { report(e) }
  finally { saving.value = false }
}
</script>
<template>
  <!-- @vue-generic {Template} -->
  <Listing ref="list" path="/personas" title="角色模板" placeholder="搜索角色名">
    <template #actions><ElButton type="primary" @click="edit()">新建模板</ElButton></template>
    <template #head><th>角色名</th><th>开场问候</th><th>语言</th><th>音色</th><th>操作</th></template>
    <template #row="{item}">
      <td>{{ item.persona.name }}</td><td>{{ item.persona.greeting || '—' }}</td><td>{{ item.persona.language }}</td>
      <td>{{ item.voice.voiceId || '默认' }}</td>
      <td><ElButton link type="primary" @click="edit(item)">编辑</ElButton>
        <ElButton link type="danger" :disabled="saving" @click="save(item)">删除</ElButton></td>
    </template>
  </Listing>
  <ElDialog v-model="dialog" :title="id ? '编辑模板' : '新建模板'" width="min(92vw, 500px)">
    <form @submit.prevent="save()">
      <label>角色名<ElInput required maxlength="32" v-model.trim="draft.persona.name" /></label>
      <label>性格提示词<ElInput type="textarea" :rows="5" maxlength="1024" v-model="draft.persona.prompt" /></label>
      <label>开场问候<ElInput maxlength="128" v-model="draft.persona.greeting" /></label>
      <label>语言<select v-model="draft.persona.language">
        <option value="zh-CN">中文</option><option value="en-US">英语</option><option value="ja-JP">日语</option>
      </select></label>
      <label>音色<select v-model="draft.voice.voiceId">
        <option value="">默认</option><option v-for="v in voices" :key="v">{{ v }}</option>
      </select></label>
      <div class="actions"><ElButton @click="dialog=false">取消</ElButton>
        <ElButton native-type="submit" type="primary" :loading="saving">保存模板</ElButton></div>
    </form>
  </ElDialog>
</template>
