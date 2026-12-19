import axios, { type AxiosInstance, type InternalAxiosRequestConfig } from 'axios'

import type { ApiResponseAuthTokenResponse } from '@/api/schema'
import { clearTokens, getAccessToken, getRefreshToken, saveTokens } from '@/auth/tokenStorage'

/** 后端 API 前缀；独立部署时通过 VITE_API_BASE_URL 覆盖，不在页面里写死地址。 */
export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '/api'

/** 统一的 axios 实例：组件不要直接调用 axios，一律通过 src/api 下的模块调用。 */
export const http: AxiosInstance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 15000
})

interface RetryableConfig extends InternalAxiosRequestConfig {
  _retried?: boolean
}

let refreshInFlight: Promise<string> | null = null

/**
 * 刷新访问令牌。多个并发 401 共用同一个刷新请求，避免刷新令牌被重复消费。
 */
export function refreshAccessToken(): Promise<string> {
  if (!refreshInFlight) {
    refreshInFlight = requestRefreshToken().finally(() => {
      refreshInFlight = null
    })
  }
  return refreshInFlight
}

/**
 * 带 Bearer 认证的 fetch。SSE 需要读取 ReadableStream，axios 的浏览器适配器做不到，
 * 因此这里复用同一套令牌与刷新逻辑，避免页面各自处理 401。
 */
export async function authorizedFetch(
  input: RequestInfo | URL,
  init: RequestInit = {}
): Promise<Response> {
  const headers = new Headers(init.headers)
  const token = getAccessToken()
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`)
  }
  const response = await fetch(input, { ...init, headers })
  if (response.status !== 401) {
    return response
  }
  try {
    const refreshed = await refreshAccessToken()
    headers.set('Authorization', `Bearer ${refreshed}`)
    return await fetch(input, { ...init, headers })
  } catch {
    expireSession()
    return response
  }
}

const MUTATING_METHODS = ['POST', 'PUT', 'PATCH', 'DELETE']

function toHex(buffer: ArrayBuffer): string {
  return Array.from(new Uint8Array(buffer), (byte) => byte.toString(16).padStart(2, '0')).join('')
}

/**
 * 计算 JSON 请求体的 SHA-256 摘要（十六进制小写），用于 X-Content-SHA256 头。
 * 普通对象按 axios 默认序列化（JSON.stringify）计算；字符串按原字节计算；
 * FormData、Blob、ArrayBuffer 等二进制请求体不摘要。
 * 浏览器需要安全上下文（https 或 localhost）才提供 crypto.subtle，缺失时交由后端决定是否放行。
 */
export async function computeContentDigest(data: unknown): Promise<string | null> {
  if (data === undefined || data === null) {
    return null
  }
  if (typeof data === 'string') {
    if (typeof crypto === 'undefined' || !crypto.subtle) {
      return null
    }
    return toHex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(data)))
  }
  if (
    typeof data !== 'object' ||
    (typeof FormData !== 'undefined' && data instanceof FormData) ||
    (typeof Blob !== 'undefined' && data instanceof Blob) ||
    data instanceof ArrayBuffer ||
    ArrayBuffer.isView(data)
  ) {
    return null
  }
  if (typeof crypto === 'undefined' || !crypto.subtle) {
    return null
  }
  const bytes = new TextEncoder().encode(JSON.stringify(data))
  return toHex(await crypto.subtle.digest('SHA-256', bytes))
}

http.interceptors.request.use(async (config) => {
  const token = getAccessToken()
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  if (MUTATING_METHODS.includes((config.method ?? 'get').toUpperCase())) {
    const digest = await computeContentDigest(config.data)
    if (digest) {
      config.headers.set('X-Content-SHA256', digest)
    }
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  async (error: unknown) => {
    if (!axios.isAxiosError(error) || error.response?.status !== 401) {
      return Promise.reject(error)
    }

    const config = error.config as RetryableConfig | undefined
    const url = config?.url ?? ''
    if (
      !config ||
      config._retried ||
      url.includes('/v1/auth/login') ||
      url.includes('/v1/auth/refresh')
    ) {
      return Promise.reject(error)
    }

    if (!getRefreshToken()) {
      expireSession()
      return Promise.reject(error)
    }

    config._retried = true
    try {
      const accessToken = await refreshAccessToken()
      config.headers.set('Authorization', `Bearer ${accessToken}`)
      return http(config)
    } catch (refreshError: unknown) {
      expireSession()
      return Promise.reject(refreshError)
    }
  }
)

async function requestRefreshToken(): Promise<string> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    throw new Error('登录状态已失效')
  }
  const body = { refreshToken }
  const digest = await computeContentDigest(body)
  const refreshed = await axios.post<ApiResponseAuthTokenResponse>(
    `${API_BASE_URL}/v1/auth/refresh`,
    body,
    digest ? { headers: { 'X-Content-SHA256': digest } } : undefined
  )
  if (refreshed.data.code !== 0) {
    throw new Error(refreshed.data.message)
  }
  saveTokens(refreshed.data.data.accessToken, refreshed.data.data.refreshToken)
  return refreshed.data.data.accessToken
}

function expireSession(): void {
  clearTokens()
  window.dispatchEvent(new Event('travel-planner:auth-expired'))
}
