import { Client, type IMessage } from '@stomp/stompjs'

import { getAccessToken } from '@/auth/tokenStorage'

/** 大屏实时推送的一帧：后端每 2 秒推一次今天的快照。 */
export interface RealtimeFrame {
  ts: string
  overview: {
    statDate: string
    uv: number
    newUserCnt: number
    conversationCnt: number
    tripCnt: number
    exportCnt: number
    conversionRate: number
    avgGenerateMs: number
    toolSuccessRate: number
    degradedCnt: number
    topCities: { name: string; value: number }[]
    /** 当前在线人数：最近 5 分钟发过请求的用户数 */
    onlineUsers: number
  }
  steps: { step: string; count: number; avgMs: number }[]
}

/** 实时主题：与后端 StatsRealtimePublisher.TOPIC 保持一致。 */
export const STATS_REALTIME_TOPIC = '/topic/stats/realtime'

/**
 * 拼出 STOMP 地址。优先读 VITE_WS_BASE_URL（部署时后端不在本机 8080 一定要配），
 * 没配就退回「当前页面主机名 + 8080」。
 * token 放查询参数：浏览器的 WebSocket 没法带 Authorization 头，后端在握手时校验它。
 */
export function statsBrokerUrl(token: string): string {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  const configured = (import.meta.env as Record<string, string | undefined>).VITE_WS_BASE_URL
  const base =
    configured && configured.trim()
      ? configured.replace(/\/$/, '')
      : `${protocol}://${window.location.hostname || '127.0.0.1'}:8080`
  return `${base}/ws?token=${encodeURIComponent(token)}`
}

/**
 * 建立大屏用的 STOMP 连接，断线 3 秒后自动重连；onStatus 用来在界面上显示「实时/离线」。
 * 没登录（拿不到 token）时返回 null，页面就只走 REST 轮询。
 *
 * <p>重连前会重新读一次 token：token 过期后用户重新登录，下一次重连就能拿到新的；
 * 订阅被后端拒绝（例如不是管理员）时按离线处理，页面自动退回轮询。</p>
 */
export function createStatsRealtimeClient(
  onFrame: (frame: RealtimeFrame) => void,
  onStatus?: (connected: boolean) => void
): Client | null {
  const token = getAccessToken()
  if (!token) {
    return null
  }
  const client = new Client({
    brokerURL: statsBrokerUrl(token),
    reconnectDelay: 3000,
    beforeConnect: () => {
      const latest = getAccessToken()
      if (latest) {
        client.brokerURL = statsBrokerUrl(latest)
      }
    },
    onConnect: () => {
      onStatus?.(true)
      client.subscribe(STATS_REALTIME_TOPIC, (message: IMessage) => {
        try {
          onFrame(JSON.parse(message.body) as RealtimeFrame)
        } catch {
          // 单帧解析失败不影响后续推送
        }
      })
    },
    onStompError: () => {
      // 后端拒绝订阅（权限不足等）时不要假装还连着，也别继续每 3 秒重连一次刷日志
      onStatus?.(false)
      void client.deactivate()
    },
    onWebSocketClose: () => {
      onStatus?.(false)
    }
  })
  return client
}
