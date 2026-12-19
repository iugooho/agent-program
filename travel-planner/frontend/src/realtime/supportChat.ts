import { Client, ReconnectionTimeMode, type IMessage } from '@stomp/stompjs'

import { getAccessToken } from '@/auth/tokenStorage'
import { wsBrokerUrl } from '@/realtime/broker'
import type { SupportConversationView, SupportMessageView } from '@/api/support'

/** 发送目的地，与后端 SupportMessageEndpoint 的 @MessageMapping 一致。 */
export const SUPPORT_SEND_DESTINATION = '/app/support.send'

/** 首次重连等待；后续每次翻倍，直到 {@link SUPPORT_MAX_RECONNECT_DELAY_MS}。 */
export const SUPPORT_RECONNECT_DELAY_MS = 3000

/** 指数退避的上限，避免长时间断网时无限拉长重试间隔。 */
export const SUPPORT_MAX_RECONNECT_DELAY_MS = 60000

/** 管理员收所有会话的推送。 */
export const SUPPORT_ADMIN_TOPIC = '/topic/support/admin'

/** 普通用户只收自己那条会话。 */
export function supportUserTopic(userId: number): string {
  return `/topic/support/user/${userId}`
}

/**
 * 后端两类主题推的是两种裸对象，没有统一的外层包装：
 * 用户主题推一条 SupportMessageView，管理端主题推一个 SupportConversationView。
 * 这里靠字段形状区分，避免为了好看再包一层协议。
 */
/**
 * 后端推的是裸对象，没有统一外层包装：
 * 用户主题推一条 SupportMessageView、一个 SupportConversationView，或者一条 `{error}` 提示。
 * 这里按字段形状区分，避免为了好看再包一层协议。
 */
type SupportPushFrame =
  (Partial<SupportMessageView> & Partial<SupportConversationView> & { error?: string }) | null

export interface SupportChatHandlers {
  /** 收到一条新消息 */
  onMessage: (message: SupportMessageView) => void
  /** 会话摘要变化（管理员接管 / 结束 / 未读数） */
  onConversation?: (conversation: SupportConversationView) => void
  /** 连接状态，用来在面板上显示“已连接 / 重连中” */
  onStatus?: (connected: boolean) => void
  /** 服务端拒收（权限、会话已关闭、正文超长等） */
  onError?: (message: string) => void
}

export interface SupportChatClientOptions extends SupportChatHandlers {
  /** 普通用户必传：只订阅自己的主题 */
  userId?: number
  /** 管理员传 true：订阅 /topic/support/admin */
  admin?: boolean
}

export interface SupportChatClient {
  /** 发一条消息；返回是否已交给 STOMP（未连接时为 false，调用方应保留草稿） */
  send: (payload: {
    conversationId?: number
    content: string
    contentType?: 'TEXT' | 'STICKER'
    clientMsgId: string
  }) => boolean
  /** 主动断开，页面卸载时调用 */
  disconnect: () => void
  /** 当前是否连上 */
  isConnected: () => boolean
}

/**
 * 建立客服用的 STOMP 连接。
 *
 * <p>复用和大屏同一套 `wsBrokerUrl`：token 放 query，后端握手时校验并往 session 写
 * `wsUserId` / `wsUserRole`，所以订阅与发送都不需要在业务参数里带身份。</p>
 *
 * <p>断线后按指数退避自动重连（3s 起、逐次翻倍、封顶 60s）；重连成功后后端不会补发历史，
 * 调用方需按 `afterId` 拉一次增量。</p>
 *
 * <p>连接用原生 WebSocket，握手被网关/代理以 HTTP 200 之类非 101 响应挡住时浏览器只抛
 * `onWebSocketError`，这里立刻落回离线，界面据此禁用发送。</p>
 */
export function createSupportChatClient(options: SupportChatClientOptions): SupportChatClient {
  const token = getAccessToken()
  if (!token) {
    return {
      send: () => false,
      disconnect: () => undefined,
      isConnected: () => false
    }
  }

  let connected = false

  const client = new Client({
    brokerURL: wsBrokerUrl(token),
    reconnectDelay: SUPPORT_RECONNECT_DELAY_MS,
    reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
    maxReconnectDelay: SUPPORT_MAX_RECONNECT_DELAY_MS,
    beforeConnect: () => {
      const latest = getAccessToken()
      if (latest) {
        client.brokerURL = wsBrokerUrl(latest)
      }
    },
    onConnect: () => {
      connected = true
      options.onStatus?.(true)
      const topic = options.admin
        ? SUPPORT_ADMIN_TOPIC
        : options.userId != null
          ? supportUserTopic(options.userId)
          : null
      if (!topic) {
        return
      }
      client.subscribe(topic, (frame: IMessage) => {
        let payload: SupportPushFrame
        try {
          payload = JSON.parse(frame.body) as SupportPushFrame
        } catch {
          // 单帧坏了不影响后续
          return
        }
        if (!payload) {
          return
        }
        if (typeof payload.error === 'string') {
          options.onError?.(payload.error)
          return
        }
        if (typeof payload.senderRole === 'string' && typeof payload.id === 'number') {
          options.onMessage(payload as SupportMessageView)
          return
        }
        if (typeof payload.status === 'string' && options.onConversation) {
          options.onConversation(payload as SupportConversationView)
        }
      })
    },
    onStompError: (frame) => {
      // 后端把业务异常包成 ERROR 帧，message 头里是给人看的文案
      options.onError?.(frame.headers['message'] || '消息发送失败')
    },
    onWebSocketError: () => {
      // 握手没升级成功（例如代理把 /ws 当成普通请求回了 200）时浏览器只抛 error，
      // 这里立刻落回离线，避免界面还停在“已连接”却发不出消息。
      connected = false
      options.onStatus?.(false)
    },
    onWebSocketClose: () => {
      connected = false
      options.onStatus?.(false)
    }
  })

  client.activate()

  return {
    send: ({ conversationId, content, contentType, clientMsgId }) => {
      if (!client.connected) {
        return false
      }
      client.publish({
        destination: SUPPORT_SEND_DESTINATION,
        body: JSON.stringify({
          conversationId,
          content,
          contentType: contentType ?? 'TEXT',
          clientMsgId
        })
      })
      return true
    },
    disconnect: () => {
      connected = false
      void client.deactivate()
    },
    isConnected: () => connected && client.connected
  }
}
