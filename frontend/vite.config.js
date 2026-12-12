import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/**
 * §71 离线可用：把构建产物清单写成 asset-manifest.json，
 * 前端点「离线可用」时按这份清单一次性预缓存**全部** js/css。
 * 不这么做的话，懒加载的其他页面（人员管理、事项记录…）断网时打不开。
 */
function offlineAssetManifest() {
  return {
    name: 'duty-offline-manifest',
    apply: 'build',
    generateBundle(_options, bundle) {
      const files = Object.keys(bundle).filter((f) => /\.(js|css)$/.test(f))
      this.emitFile({
        type: 'asset',
        fileName: 'asset-manifest.json',
        source: JSON.stringify(files, null, 2)
      })
    }
  }
}

export default defineConfig({
  plugins: [vue(), offlineAssetManifest()],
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
