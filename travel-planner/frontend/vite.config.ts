import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const configDir = fileURLToPath(new URL('.', import.meta.url))

/** 与后端、智能体共用项目根目录的 .env.local；进程环境变量优先。 */
function readLocalEnv(): Record<string, string> {
  try {
    const content = readFileSync(resolve(configDir, '..', '.env.local'), 'utf8')
    const values: Record<string, string> = {}
    for (const raw of content.split(/\r?\n/)) {
      const line = raw.trim()
      if (!line || line.startsWith('#')) continue
      const separator = line.indexOf('=')
      if (separator < 1) continue
      const key = line
        .slice(0, separator)
        .trim()
        .replace(/^export\s+/, '')
      let value = line.slice(separator + 1).trim()
      if (value.length >= 2 && value[0] === value[value.length - 1] && `"'`.includes(value[0])) {
        value = value.slice(1, -1)
      }
      if (!value.startsWith('CHANGE_ME')) values[key] = value
    }
    return values
  } catch {
    return {}
  }
}

// 开发端口与后端地址可由 .env.local 或进程环境变量覆盖，方便换端口或并行运行。
const env = {
  ...readLocalEnv(),
  ...((globalThis as unknown as { process?: { env?: Record<string, string | undefined> } }).process
    ?.env ?? {})
}
const proxyTarget = env.VITE_API_TARGET ?? 'http://localhost:8080'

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
        target: proxyTarget,
        changeOrigin: true,
        configure(proxy) {
          // 浏览器 POST 会带 Origin / Referer；代理请求由 Vite 发起，不应再触发后端 CORS 与来源校验。
          proxy.on('proxyReq', (proxyRequest) => {
            proxyRequest.removeHeader('origin')
            proxyRequest.removeHeader('referer')
          })
        }
      },
      // WebSocket 默认也走同源代理，后端端口变化时不需要改前端代码。
      '/ws': {
        target: proxyTarget,
        ws: true,
        changeOrigin: true
      }
    }
  }
})
