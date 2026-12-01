import { afterEach, describe, expect, it, vi } from 'vitest'

import { createSseParser, openRunEvents } from '../events'
import type { RunEvent } from '../types'

describe('createSseParser', () => {
  it('按空行分帧，注释与 keepalive 不产生事件', () => {
    const frames: string[] = []
    const parser = createSseParser((frame) => frames.push(frame.data))

    parser.push(': keepalive\n\n')
    parser.push('data: {"seq":1}\n\n')
    parser.push('id: 2\ndata: {"seq":2}\n\n')
    parser.flush()

    expect(frames).toEqual(['{"seq":1}', '{"seq":2}'])
  })

  it('多行 data 用换行拼成一帧', () => {
    const frames: { id?: string; data: string }[] = []
    const parser = createSseParser((frame) => frames.push(frame))

    parser.push('id: 7\ndata: {"a": 1,\ndata: "b": 2}\n\n')

    expect(frames).toEqual([{ id: '7', data: '{"a": 1,\n"b": 2}' }])
  })

  it('最后一帧没有结尾空行时 flush 也能拿到', () => {
    const frames: string[] = []
    const parser = createSseParser((frame) => frames.push(frame.data))

    parser.push('data: {"seq":3}')
    parser.flush()

    expect(frames).toEqual(['{"seq":3}'])
  })

  it('CRLF 不会在 data 尾部留下 \\r', () => {
    const frames: string[] = []
    const parser = createSseParser((frame) => frames.push(frame.data))

    parser.push('data: {"seq":4}\r\n\r\n')

    expect(frames).toEqual(['{"seq":4}'])
  })
})

/** 造一个只吐固定分片的 Response，避免依赖真实网络。 */
function fakeResponse(chunks: string[]): Response {
  const encoder = new TextEncoder()
  let index = 0
  return {
    ok: true,
    status: 200,
    body: {
      getReader: () => ({
        read: async () =>
          index < chunks.length
            ? { value: encoder.encode(chunks[index++]), done: false }
            : { value: undefined, done: true }
      })
    }
  } as unknown as Response
}

describe('openRunEvents', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('把帧交给 onEvent，收到 run.end 后回调 onClose', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        fakeResponse([
          ': keepalive\n\n',
          'id: 1\ndata: {"run_id":"r-1","type":"run.start","seq":1,"ts":1}\n\n',
          'id: 2\ndata: {"run_id":"r-1","type":"run.end","status":"completed","seq":2,"ts":2}\n\n'
        ])
      )
    )

    const events: RunEvent[] = []
    const closed = new Promise<void>((resolve) => {
      openRunEvents('trip-1', 'r-1', {
        onEvent: (event) => events.push(event),
        onClose: () => resolve()
      })
    })

    await closed

    expect(events.map((event) => event.type)).toEqual(['run.start', 'run.end'])
    expect(vi.mocked(fetch).mock.calls[0][0]).toContain(
      '/api/v1/trips/trip-1/runs/r-1/events?lastSeq=0'
    )
  })

  it('订阅进度时带上 sessionStorage 里的访问令牌（回归：曾误读 localStorage.token 导致 401）', async () => {
    sessionStorage.setItem('travel-planner.access-token', 'tok-123')
    const fetchMock = vi.fn(async (_input: RequestInfo | URL, _init?: RequestInit) =>
      fakeResponse([
        'id: 1\ndata: {"run_id":"r-3","type":"run.start","seq":1,"ts":1}\n\n',
        'id: 2\ndata: {"run_id":"r-3","type":"run.end","status":"completed","seq":2,"ts":2}\n\n'
      ])
    )
    vi.stubGlobal('fetch', fetchMock)

    const closed = new Promise<void>((resolve) => {
      openRunEvents('trip-1', 'r-3', { onEvent: () => undefined, onClose: () => resolve() })
    })
    await closed

    const headers = fetchMock.mock.calls[0][1]?.headers as Headers
    expect(headers.get('Authorization')).toBe('Bearer tok-123')
    sessionStorage.clear()
  })

  it('401 不重连，直接报鉴权失败', async () => {
    const fetchMock = vi.fn(
      async () => ({ ok: false, status: 401, body: null }) as unknown as Response
    )
    vi.stubGlobal('fetch', fetchMock)

    const onError = vi.fn()
    openRunEvents('trip-1', 'r-4', { onEvent: () => undefined, onError })

    await new Promise((resolve) => setTimeout(resolve, 50))

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0].message).toContain('无法订阅进度')
  })

  it('close 之后不再重连', async () => {
    const fetchMock = vi.fn(async () => fakeResponse([]))
    vi.stubGlobal('fetch', fetchMock)

    const onError = vi.fn()
    const stream = openRunEvents('trip-1', 'r-2', { onEvent: () => undefined, onError })
    stream.close()

    // 让 run() 的 catch 分支跑完
    await new Promise((resolve) => setTimeout(resolve, 20))

    expect(onError).not.toHaveBeenCalled()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })
})
