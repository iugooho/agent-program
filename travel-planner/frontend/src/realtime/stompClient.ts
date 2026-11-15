import { Client, type IMessage, type StompSubscription } from '@stomp/stompjs'

/**
 * 行程主题用的 STOMP 客户端：断线自动重连，间隔 5 秒。
 *
 * <p>浏览器的 WebSocket 带不了 Authorization 头，后端握手只认 `/ws?token=`，
 * 所以这里把 token 拼进地址，不要用 connectHeaders（那样会被握手拦截器拒成 401）。</p>
 */
export function createRealtimeClient(brokerURL: string, token: string): Client {
  const separator = brokerURL.includes('?') ? '&' : '?'
  return new Client({
    brokerURL: `${brokerURL}${separator}token=${encodeURIComponent(token)}`,
    reconnectDelay: 5000
  })
}

/** 订阅行程消息主题，返回订阅句柄（调用 unsubscribe 可取消）。 */
export function subscribeTrip(
  client: Client,
  tripId: string,
  onMessage: (message: IMessage) => void
): StompSubscription {
  return client.subscribe(`/topic/trips/${tripId}`, onMessage)
}
