<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Button as VanButton } from 'vant'
import 'vant/es/button/style'
import RoleTemplates from './RoleTemplates.vue'
import { api, message } from './session'

import { emotions as presets } from '../../shared/face'
import type { Definition } from '../../shared/persona'

type Snapshot = {
  version: number
  config: Definition & {
    chatHistory: { enabled: boolean }
    nickname: string
    audio: { volume: number }
    face: { preset: string; colors: { primary: string; secondary: string } }
  }
}
const props = defineProps<{ deviceId: string }>()
const path = '/devices/' + encodeURIComponent(props.deviceId) + '/config'
const snapshot = ref<Snapshot>()
const config = computed(() => snapshot.value?.config)
const voices = ref<string[]>([])
const error = ref('')
const busy = ref(false)
const saved = ref(false)

function chooseRole(role: Definition) {
  if (config.value) Object.assign(config.value,role)
  saved.value = false
}

async function sync(save: boolean) {
  if (busy.value || (save && !snapshot.value)) return
  busy.value = true
  error.value = ''
  saved.value = false
  try {
    if (save) {
      snapshot.value = await api<Snapshot>(path, 'PUT', snapshot.value)
      saved.value = true
    } else {
      const [settings, list] = await Promise.all([api<Snapshot>(path), api<string[]>('/voices')])
      snapshot.value = settings
      voices.value = list
    }
  } catch (e) {
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

onMounted(() => sync(false))
</script>

<template>
  <h1>设备配置</h1>
  <div class="row device">{{ deviceId }} <span v-if="snapshot">版本 {{ snapshot.version }}</span></div>
  <p v-if="busy && !snapshot" role="status">正在获取配置…</p>
  <form v-if="config" @submit.prevent="sync(true)" @input="saved = false">
    <fieldset class="panel" :disabled="busy">
      <h2>称呼与对话</h2>
      <label>设备昵称<input v-model.trim="config.nickname" maxlength="64" placeholder="在我的设备中显示" /></label>
      <RoleTemplates :current="config" @choose="chooseRole" />
      <label>角色名<input v-model.trim="config.persona.name" required maxlength="32" /></label>
      <label>性格提示词<textarea v-model="config.persona.prompt" rows="4" maxlength="1024"
        placeholder="例如，语气轻松，每次只问一个问题。"></textarea></label>
      <label>开场问候<input v-model="config.persona.greeting" maxlength="128" /></label>
      <label>语言<select v-model="config.persona.language">
        <option value="zh-CN">中文</option><option value="en-US">英语</option><option value="ja-JP">日语</option>
      </select></label>
      <label>音色<select v-model="config.voice.voiceId">
        <option value="">跟随网关默认音色</option>
        <option v-for="id in voices" :key="id" :value="id">{{ id }}</option>
      </select></label>
      <p>角色和音色在下次语音会话生效。提示词只在服务器使用。</p>
    </fieldset>
    <fieldset class="panel" :disabled="busy">
      <h2>聊天记录</h2>
      <label class="row">保存文字转写<input type="checkbox" v-model="config.chatHistory.enabled" /></label>
      <p>关闭后停止保存，已有记录可在聊天记录页删除。重新开启后请新建语音会话。</p>
    </fieldset>
    <fieldset class="panel" :disabled="busy">
      <h2>音量与表情</h2>
      <label>对话音量 · {{ config.audio.volume }}%
        <input v-model.number="config.audio.volume" type="range" min="0" max="100" step="1" />
      </label>
      <label>待机表情<select v-model="config.face.preset">
        <option v-for="(label, key) in presets" :key="key" :value="key">{{ label }}</option>
      </select></label>
      <div class="row">
        <label>主色<input v-model="config.face.colors.primary" type="color" /></label>
        <label>辅色<input v-model="config.face.colors.secondary" type="color" /></label>
      </div>
      <p>新版设备在线时自动同步，离线时会在下次连接后同步。</p>
    </fieldset>
    <VanButton native-type="submit" block round color="#087966" :loading="busy">保存配置</VanButton>
    <p v-if="saved" role="status">已保存版本 {{ snapshot?.version }}</p>
  </form>
  <p v-if="error" role="alert">{{ error }}
    <button :disabled="busy" @click="sync(false)">{{ config ? '放弃本次修改并重新加载' : '重试' }}</button>
  </p>
</template>

<style scoped>
.device { overflow-wrap: anywhere; font-size: 14px; color: #526c73; }
.device span { flex-shrink: 0; }
fieldset { border: none; min-width: 0; }
h2 { margin: 0; font-size: 19px; }
label { display: block; margin-top: 20px; font-size: 15px; flex: 1; }
input, textarea, select { display: block; width: 100%; box-sizing: border-box; margin-top: 8px;
  border: 1px solid #bddbd6; border-radius: 10px; padding: 11px; background: white;
  font: inherit; font-size: 16px; color: inherit; accent-color: #087966; }
input:focus, textarea:focus, select:focus { outline: 2px solid #087966; }
input[type=checkbox] { width: 22px; height: 22px; }
input[type=color] { padding: 4px; height: 44px; }
input[type=range] { padding: 0; height: 32px; margin-inline: 0; }
p { font-size: 14px; margin-bottom: 0; }
</style>
