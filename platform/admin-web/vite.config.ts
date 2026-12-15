import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [vue()],
  resolve: { dedupe: ['vue'] },
  server: { fs: { allow: ['.', '../shared', '../../web/editor/face-assets.mjs'] }, proxy: { "/api": "http://127.0.0.1:8080" } },
})
