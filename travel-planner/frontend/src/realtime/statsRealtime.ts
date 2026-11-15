import { Client, type IMessage } from '@stomp/stompjs'

/** 大屏实时推送的一帧：后端每 2 秒推一次今天的快照。 */
export interface RealtimeFrame {
  ts: string
  overview: {
    daily: {
      statDate: string
      uv: number
      newUserCnt: number
      conversationCnt: number
      tripCnt: number
      exportCnt: number
      avgGenerateMs: number
      toolSuccessRate: number
      degradedCnt: number
      conversionRate: number
    }
    topCities: { name: string; value: number }[]
  }
  steps: { step: string; count: number; avgMs: number }[]
}

/** 实时主题：与后端 StatsRealtimePublisher.TOPIC 保持一致。 */
export const STATS_REALTIME_TOPIC = '/topic/stats/realtime'

/**
 * 拼出 STOMP 地址。前端在 5173 跑、后端在 8080 跑，所以用当前页面的主机名 + 后端端口。
 */
export function statsBrokerUrl(): string {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  const host = window.location.hostname || '127.0.0.1'
  return `${protocol}://${host}:8080/ws`
}

/** 建立大屏用的 STOMP 连接，断线 3 秒后自动重连；onStatus 用来在界面上显示“实时/离线”。 */
export function createStatsRealtimeClient(
  onFrame: (frame: RealtimeFrame) => void,
  onStatus?: (connected: boolean) => void
): Client {
  const client = new Client({
    brokerURL: statsBrokerUrl(),
    reconnectDelay: 3000,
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
    onWebSocketClose: () => {
      onStatus?.(false)
    }
  })
  return client
}
