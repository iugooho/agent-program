import { Client } from '@stomp/stompjs'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import {
  createSupportChatClient,
  SUPPORT_MAX_RECONNECT_DELAY_MS,
  SUPPORT_RECONNECT_DELAY_MS
} from '@/realtime/supportChat'

/**
 * 假的 WebSocket：模拟「代理把 /ws 当普通 HTTP 请求，返回 200 而不是 101」。
 *
 * <p>浏览器此时既不会 `open`，也拿不到任何业务帧，只会依次抛 `error` 与 `close`，
 * 所以这里就按这个顺序发事件。</p>
 */
class Http200WebSocket {
  static instances: Http200WebSocket[] = []
  static openedAt: number[] = []
  readonly url: string
  readyState = 0
  binaryType = 'blob'
  readonly sent: string[] = []
  onopen: ((evt: Event) => void) | null = null
  onmessage: ((evt: MessageEvent) => void) | null = null
  onerror: ((evt: Event) => void) | null = null
  onclose: ((evt: Event) => void) | null = null

  constructor(url: string) {
    this.url = url
    Http200WebSocket.instances.push(this)
    Http200WebSocket.openedAt.push(Date.now())
    // 握手失败是异步事件，不能在建构造里同步触发；放微任务，不占假定时器
    queueMicrotask(() => {
      this.readyState = 3
      this.onerror?.(new Event('error'))
      this.onclose?.(new Event('close'))
    })
  }

  send(): void {
    this.sent.push('frame')
  }

  close(): void {
    this.readyState = 3
  }
}

beforeEach(() => {
  vi.useFakeTimers()
  sessionStorage.setItem('travel-planner.access-token', 'token-123')
  Http200WebSocket.instances = []
  Http200WebSocket.openedAt = []
  vi.stubGlobal('WebSocket', Http200WebSocket)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  sessionStorage.clear()
})

describe('客服实时连接', () => {
  it('握手被 HTTP 200 挡住时不触发 onConnect，界面保持离线且发不出消息', async () => {
    const onMessage = vi.fn()
    const onStatus = vi.fn()
    const subscribeSpy = vi.spyOn(Client.prototype, 'subscribe')

    const client = createSupportChatClient({ userId: 7, onMessage, onStatus })
    await vi.advanceTimersByTimeAsync(0)

    // 连的是原生 /ws，不是 SockJS
    expect(Http200WebSocket.instances).toHaveLength(1)
    expect(Http200WebSocket.instances[0].url).toContain('/ws?token=token-123')
    // onConnect 里的订阅从未跑到
    expect(subscribeSpy).not.toHaveBeenCalled()
    // 没有任何 STOMP 帧发出去
    expect(Http200WebSocket.instances[0].sent).toHaveLength(0)
    // 状态回调只给了离线
    expect(onStatus).toHaveBeenCalledWith(false)
    expect(onStatus).not.toHaveBeenCalledWith(true)
    // 界面读到的状态是离线，发送被拒
    expect(client.isConnected()).toBe(false)
    expect(client.send({ conversationId: 1, content: '你好', clientMsgId: 'm-1' })).toBe(false)
    expect(onMessage).not.toHaveBeenCalled()

    client.disconnect()
    subscribeSpy.mockRestore()
  })

  it('断线后按指数退避重连：3s 起逐次翻倍，封顶 60s', async () => {
    const client = createSupportChatClient({ userId: 7, onMessage: () => {} })
    // activate() 会先 await beforeConnect，所以第一次建连接在微任务里
    await vi.advanceTimersByTimeAsync(0)

    expect(Http200WebSocket.instances).toHaveLength(1)

    // 间隔未到不重试
    await vi.advanceTimersByTimeAsync(SUPPORT_RECONNECT_DELAY_MS - 1)
    expect(Http200WebSocket.instances).toHaveLength(1)

    // 一路重试到间隔封顶并多试两次，总时长 213s 足够
    await vi.advanceTimersByTimeAsync(250000)

    const gaps = Http200WebSocket.openedAt
      .slice(1)
      .map((at, index) => at - Http200WebSocket.openedAt[index])
    expect(gaps.slice(0, 6)).toEqual([3000, 6000, 12000, 24000, 48000, 60000])
    expect(gaps.every((gap) => gap <= SUPPORT_MAX_RECONNECT_DELAY_MS)).toBe(true)
    expect(gaps[gaps.length - 1]).toBe(SUPPORT_MAX_RECONNECT_DELAY_MS)

    client.disconnect()
  })
})
