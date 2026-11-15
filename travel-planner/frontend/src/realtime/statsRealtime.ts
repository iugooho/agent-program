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
  }
  steps: { step: string; count: number; avgMs: number }[]
}

/** 实时主题：与后端 StatsRealtimePublisher.TOPIC 保持一致。 */
export const STATS_REALTIME_TOPIC = '/topic/stats/realtime'

/**
 * 拼出 STOMP 地址。前端在 5173 跑、后端在 8080 跑，所以用当前页面的主机名 + 后端端口。
 * token 放查询参数：浏览器的 WebSocket 没法带 Authorization 头，后端在握手时校验它。
 */
export function statsBrokerUrl(token: string): string {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  const host = window.location.hostname || '127.0.0.1'
  return `${protocol}://${host}:8080/ws?token=${encodeURIComponent(token)}`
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
      // 后端拒绝订阅（权限不足等）时不要假装还连着
      onStatus?.(false)
    },
    onWebSocketClose: () => {
      onStatus?.(false)
    }
  })
  return client
}
