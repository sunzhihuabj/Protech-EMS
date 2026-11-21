import { defineConfig } from 'vite'
import vue2 from '@vitejs/plugin-vue2'
import path from 'path'

// S0 前端：Vue 2.7 + Element UI 2.15；/api 代理到主应用 8080
export default defineConfig({
  plugins: [vue2()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src')
    }
  },
  server: {
    port: 8088,
    proxy: {
      '/api': { target: 'http://localhost:8080', changeOrigin: true },
      '/fs': { target: 'http://localhost:8091', changeOrigin: true }
    }
  },
  build: {
    rollupOptions: {
      output: {
        // R24 P2-1 安全方案：element-ui 独立 chunk（缓存分离，主包变更不再拉全量 vendor 重下）
        // 按需引入（babel-plugin-component/unplugin）与 L0 element-neutral 令牌编译架构冲突，
        // 52 页全量 el-* 模板 + $message/$confirm JS API 混用下收益为负，单列技术债不做
        manualChunks: {
          'element-ui': ['element-ui']
        }
      }
    },
    outDir: 'dist',
    chunkSizeWarningLimit: 1200
  }
})
