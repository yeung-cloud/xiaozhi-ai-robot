<script setup lang="ts">
import { Empty as VanEmpty } from 'vant'
import 'vant/es/empty/style'
</script>

<template>
  <main>
    <h1>我的小智</h1>
    <VanEmpty description="还没有绑定设备">
      <template #image>
        <svg viewBox="0 0 160 160" aria-hidden="true">
          <ellipse cx="80" cy="137" rx="45" ry="5" fill="#dceae7" />
          <path d="M80 52V30" stroke="#173853" stroke-width="5" />
          <circle cx="80" cy="25" r="7" fill="#10a789" />
          <rect x="20" y="42" width="120" height="86" rx="28" fill="white" />
          <rect x="30" y="52" width="100" height="66" rx="20" fill="#173853" />
          <path d="M58 77v11m44-11v11M74 96q6 6 12 0" stroke="#74ead3"
            stroke-width="5" stroke-linecap="round" fill="none" />
        </svg>
      </template>
    </VanEmpty>
  </main>
</template>

<style>
body {
  margin: 0;
  background: #f3f9f8;
  color: #173853;
  font-family: system-ui, sans-serif;
}

main {
  --van-empty-description-color: #526c73;
  margin: auto;
  max-width: 480px;
  padding: calc(28px + env(safe-area-inset-top)) 24px env(safe-area-inset-bottom);
}

h1 {
  font-size: 26px;
  margin: 0 0 12vh;
}
</style>
