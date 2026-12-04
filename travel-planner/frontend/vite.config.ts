import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 允许用环境变量覆盖开发端口与后端地址，方便同一台机器并行跑多套（如 5175 -> 8081）
const env = (globalThis as unknown as { process?: { env?: Record<string, string | undefined> } }).process?.env ?? {}

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': '/src'
    }
  },
  server: {
    port: Number(env.VITE_DEV_PORT ?? 5174),
    strictPort: true,
    proxy: {
      // 后端接口统一走 /api，开发时由 Vite 代理，避免跨域配置
      '/api': {
        target: env.VITE_API_TARGET ?? 'http://localhost:8080',
        changeOrigin: true,
        configure(proxy) {
          // 浏览器 POST 会带 Origin；代理请求由 Vite 发起，不应再触发后端 CORS 校验。
          proxy.on('proxyReq', (proxyRequest) => {
            proxyRequest.removeHeader('origin')
          })
        }
      }
    }
  }
})
