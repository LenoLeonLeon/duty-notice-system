import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      // 开发期把 /api 转发到后端 8080；前端代码里只出现相对路径 /api
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true
      }
    }
  },
  build: {
    // 现场有 Win7 + Chrome 109 的机器，构建目标锁到 chrome87
    target: 'chrome87',
    cssTarget: 'chrome87',
    chunkSizeWarningLimit: 1500
  }
})
