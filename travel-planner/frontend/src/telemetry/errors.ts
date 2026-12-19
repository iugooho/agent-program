import type { ClientErrorRequest } from '@/api/schema'
import { API_BASE_URL, computeContentDigest } from '@/api/http'
import { getAccessToken } from '@/auth/tokenStorage'

/**
 * 浏览器运行时错误上报。
 *
 * <p>后端只收已登录页面产生的错误（未登录的 401 噪声没有排查价值），因此这里
 * 每次上报前都取一次令牌：令牌失效就静默跳过，不触发刷新、不打断用户操作。
 * 上报本身失败也不重试，避免错误风暴把接口压垮。</p>
 */

/** 同一个错误（签名一致）在该时间窗内只报一次。 */
const DEDUPE_WINDOW_MS = 60_000
/** 一分钟内的上报总量上限，防止死循环错误把后端刷爆。 */
const MAX_PER_MINUTE = 10

/** 后端字段长度上限，超出的直接截断，省得请求被 400 打回。 */
const LIMITS = {
  message: 500,
  source: 1000,
  stack: 4000,
  route: 200
} as const

const DEDUPE_KEY = 'travel-planner:client-error-sent'

let installed = false
let recent: number[] = []

/** 安装全局错误钩子，应用启动时调用一次即可。 */
export function installClientErrorReporter(): void {
  if (installed || typeof window === 'undefined') {
    return
  }
  installed = true

  window.addEventListener('error', (event: ErrorEvent) => {
    // 静态资源加载失败也会冒到 window 上，但它没有 message，交给浏览器自己报即可
    if (!event.message && !event.error) {
      return
    }
    report({
      kind: 'runtime',
      message: event.message || String(event.error),
      source: event.filename,
      stack: event.error instanceof Error ? event.error.stack : '',
      line: event.lineno,
      column: event.colno,
      route: currentRoute(),
      clientTime: new Date().toISOString()
    })
  })

  window.addEventListener('unhandledrejection', (event: PromiseRejectionEvent) => {
    const reason: unknown = event.reason
    report({
      kind: 'unhandledrejection',
      message: reason instanceof Error ? reason.message : String(reason),
      stack: reason instanceof Error ? (reason.stack ?? '') : '',
      route: currentRoute(),
      clientTime: new Date().toISOString()
    })
  })

  window.addEventListener('online', () => {
    recent = []
  })
}

/** 主动上报一条错误，供 Vue 的 errorHandler 之类的入口复用。 */
export async function reportClientError(error: unknown, kind = 'manual'): Promise<void> {
  const payload: ClientErrorRequest = {
    kind,
    message: error instanceof Error ? error.message : String(error),
    stack: error instanceof Error ? (error.stack ?? '') : '',
    route: currentRoute(),
    clientTime: new Date().toISOString()
  }
  await report(payload)
}

async function report(payload: ClientErrorRequest): Promise<void> {
  const body = trim(payload)
  if (!body.message) {
    return
  }
  if (!shouldSend(body)) {
    return
  }
  const token = getAccessToken()
  if (!token) {
    // 未登录不上报：后端只收已登录页面的错误，也避免把登录页的噪声送上去
    return
  }
  try {
    const payloadText = JSON.stringify(body)
    const digest = await computeContentDigest(payloadText)
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`
    }
    if (digest) {
      headers['X-Content-SHA256'] = digest
    }
    await fetch(`${API_BASE_URL}/v1/client-errors`, {
      method: 'POST',
      headers,
      body: payloadText,
      // keepalive 让"用户正要关页面时抛的错"也有机会送出去
      keepalive: true
    })
  } catch {
    // 上报失败就算了，绝不能让错误上报本身变成新的错误源
  }
}

/** 去重 + 限流。同一个错误一分钟内只报一次，整体一分钟不超过 MAX_PER_MINUTE 条。 */
function shouldSend(body: ClientErrorRequest): boolean {
  const now = Date.now()
  recent = recent.filter((at) => now - at < DEDUPE_WINDOW_MS)
  if (recent.length >= MAX_PER_MINUTE) {
    return false
  }
  const signature = [body.kind, body.message, body.source, body.line].join('|')
  try {
    const seen: Record<string, number> = JSON.parse(sessionStorage.getItem(DEDUPE_KEY) ?? '{}')
    const last = seen[signature] ?? 0
    if (now - last < DEDUPE_WINDOW_MS) {
      return false
    }
    seen[signature] = now
    sessionStorage.setItem(DEDUPE_KEY, JSON.stringify(pruneSeen(seen, now)))
  } catch {
    // 无痕模式禁用 storage：退化成只按内存限流
  }
  recent.push(now)
  return true
}

/** 清掉过期的去重记录，避免 sessionStorage 越攒越大。 */
function pruneSeen(seen: Record<string, number>, now: number): Record<string, number> {
  const kept: Record<string, number> = {}
  for (const [signature, at] of Object.entries(seen)) {
    if (now - at < DEDUPE_WINDOW_MS * 10) {
      kept[signature] = at
    }
  }
  return kept
}

function trim(payload: ClientErrorRequest): ClientErrorRequest {
  return {
    kind: cut(payload.kind, 32),
    message: cut(payload.message, LIMITS.message),
    source: cut(payload.source, LIMITS.source),
    stack: cut(payload.stack, LIMITS.stack),
    route: cut(payload.route, LIMITS.route),
    line: payload.line && payload.line > 0 ? payload.line : undefined,
    column: payload.column && payload.column > 0 ? payload.column : undefined,
    clientTime: payload.clientTime
  }
}

function cut(value: string | undefined, limit: number): string {
  const text = value ?? ''
  return text.length > limit ? text.slice(0, limit) : text
}

function currentRoute(): string {
  if (typeof window === 'undefined') {
    return ''
  }
  return `${window.location.pathname}${window.location.search}`
}

/** 仅供测试重置内部状态。 */
export function resetClientErrorReporterForTest(): void {
  installed = false
  recent = []
}
