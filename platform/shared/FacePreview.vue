<script setup lang="ts">
import { computed } from 'vue'
import type { Face } from './face'
const props = defineProps<{ face: Face }>()
const lips = computed(() => {
  const { x, y, minWidth, maxWidth, minHeight, maxHeight } = props.face.shape.mouth
  const width = maxWidth - props.face.mouth * (maxWidth - minWidth)
  const height = minHeight + props.face.mouth * (maxHeight - minHeight)
  return { x: x-width/2, y: y-height/2, width, height }
})
</script>
<template>
  <svg viewBox="0 0 320 240" role="img" :aria-label="face.name" :style="{ background: face.colors.secondary }">
    <g :transform="'translate('+face.canvas.left+' '+face.canvas.top+')'" :fill="face.colors.primary">
      <template v-for="(eye,key) in face.shape.eyes" :key="key">
        <rect v-if="eye.shape === 'roundRect'" :x="eye.x-(eye.width ?? 0)/2" :y="eye.y-(eye.height ?? 0)/2"
          :width="eye.width" :height="eye.height" :rx="eye.r" />
        <circle v-else :cx="eye.x" :cy="eye.y" :r="eye.radius" />
      </template>
      <rect v-if="face.shape.mouth.visible !== false" v-bind="lips" />
    </g>
  </svg>
</template>
<style scoped>
svg { display: block; width: 100%; max-width: 260px; border-radius: 16px; margin: auto; }
</style>
