<script setup lang="ts">
import { ElEmpty } from 'element-plus'
import 'element-plus/es/components/empty/style/css'
</script>

<template>
  <h1>设备概览</h1>
  <ElEmpty description="暂无设备数据" />
</template>

<style scoped>
h1 {
  font-size: 24px;
  margin-bottom: 20px;
}

.el-empty {
  --el-text-color-secondary: #53657b;
  background: white;
  border: 1px solid #dfe6ec;
  border-radius: 16px;
  min-height: 320px;
}
</style>
