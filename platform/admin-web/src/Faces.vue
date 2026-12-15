<script setup lang="ts">
import FaceLibrary from '../../shared/FaceLibrary.vue'
import { useSession } from './session'
const session = useSession()
</script>
<template>
  <main class="layout" style="margin-block: 32px">
    <FaceLibrary v-if="session.can('face:manage')" admin :api="session.api" />
  </main>
</template>
