/**
 * STOMP 连接地址。
 *
 * <p>优先读 `VITE_WS_BASE_URL`（部署时后端不在本机 8080 一定要配），没配就退回
 * 「当前页面主机名 + 8080」。token 放查询参数：浏览器的 WebSocket 没法带
 * Authorization 头，后端在握手时从 `?token=` 校验。</p>
 *
 * @param token 访问令牌
 * @returns 形如 `ws://host:8080/ws?token=xxx` 的地址
 */
export function wsBrokerUrl(token: string): string {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  const configured = (import.meta.env as Record<string, string | undefined>).VITE_WS_BASE_URL
  const base =
    configured && configured.trim()
      ? configured.replace(/\/$/, '')
      : `${protocol}://${window.location.hostname || '127.0.0.1'}:8080`
  return `${base}/ws?token=${encodeURIComponent(token)}`
}