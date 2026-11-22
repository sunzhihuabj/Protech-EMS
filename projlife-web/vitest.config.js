import { defineConfig } from 'vitest/config'
import path from 'path'

// D3 前端第一测：仅测请求层（request.js 为纯 JS，无需 vue 插件）。
// element-ui 与 @/store 由测试文件内 vi.mock 打桩（Message/MessageBox/forceLogout 均不触真 UI）。
export default defineConfig({
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src')
    }
  },
  test: {
    environment: 'node',
    include: ['tests/**/*.test.js'],
    globals: false
  }
})
