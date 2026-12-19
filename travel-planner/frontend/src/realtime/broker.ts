/**
 * STOMP 连接地址。
 *
 * <p>优先读 `VITE_WS_BASE_URL`；没配时走当前页面的同源 `/ws`，由 Vite 开发代理或
 * Nginx 转发到后端，因此后端换端口、反向代理部署都无需重新写死地址。token 放查询参数：
 * 浏览器的 WebSocket 没法带 Authorization 头，后端在握手时从 `?token=` 校验。</p>
 *
 * @param token 访问令牌
 * @returns 形如 `ws://当前主机/ws?token=xxx` 的地址
 */
export function wsBrokerUrl(token: string): string {
  const protocol = window.location.protocol === 'https:' ? 'wss' : 'ws'
  const configured = (import.meta.env as Record<string, string | undefined>).VITE_WS_BASE_URL
  const base =
    configured && configured.trim()
      ? configured.replace(/\/$/, '')
      : `${protocol}://${window.location.host}`
  return `${base}/ws?token=${encodeURIComponent(token)}`
}
