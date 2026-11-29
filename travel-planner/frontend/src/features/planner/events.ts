import { API_BASE_URL, authorizedFetch } from '@/api/http'

import type { RunEvent } from './types'

/**
 * SSE 客户端。
 *
 * 为什么不用浏览器自带的 EventSource：它不能带 Authorization 头，也拿不到 HTTP 状态码，
 * 401 时只会不停地重连。这里用 fetch + ReadableStream 自己解析帧，代价是要处理分帧
 * 和重连，换来的是能带 token、能看见 401/404、能自己决定什么时候停。
 */

/** 一帧 SSE：id 用来对齐 seq，data 是原样文本（可能由多行拼成）。 */
export interface SseFrame {
  id?: string
  data: string
}

/**
 * 增量帧解析器。
 *
 * SSE 的规则只有三条容易踩：
 * 1. 一个 frame 的 data 可以是多行，按 \n 拼起来；
 * 2. 空行才是 frame 的结束标志，最后一帧可能没有空行（要 flush）；
 * 3. 冒号开头是注释（我们的 keepalive 就是它），不产生事件。
 */
export function createSseParser(onFrame: (frame: SseFrame) => void) {
  let buffer = ''
  let dataLines: string[] = []
  let id: string | undefined

  function dispatch() {
    if (dataLines.length > 0) {
      onFrame({ id, data: dataLines.join('\n') })
    }
    dataLines = []
    id = undefined
  }

  /** 处理一整行；缓冲里最后一行没有换行时也要走同一条逻辑。 */
  function handleLine(raw: string) {
    // 兼容 CRLF：去掉行尾的 \r，否则 id/data 后面会挂一个不可见字符
    const line = raw.endsWith('\r') ? raw.slice(0, -1) : raw
    if (line === '') {
      dispatch()
    } else if (line.startsWith(':')) {
      // 注释帧（keepalive），只用于保活
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).replace(/^ /, ''))
    } else if (line.startsWith('id:')) {
      id = line.slice(3).trim()
    }
    // event: / retry: 本页面用不上，忽略
  }

  return {
    push(chunk: string) {
      buffer += chunk
      let index = buffer.indexOf('\n')
      while (index >= 0) {
        const raw = buffer.slice(0, index)
        buffer = buffer.slice(index + 1)
        handleLine(raw)
        index = buffer.indexOf('\n')
      }
    },
    flush() {
      // 连接在帧中间断掉时，buffer 里还剩最后一段没有换行，先按行处理再收尾
      if (buffer.length > 0) {
        const raw = buffer
        buffer = ''
        handleLine(raw)
      }
      dispatch()
    }
  }
}

/** 事件流回调。 */
export interface RunEventHandlers {
  onEvent: (event: RunEvent) => void
  onError?: (error: Error) => void
  onClose?: () => void
}

/** 一个可关闭的事件流句柄。 */
export interface RunEventStream {
  close: () => void
}

/** 上游断线后的重连上限；超过就交给页面提示"用状态接口兜底"。 */
const MAX_RETRY = 3

/**
 * 鉴权失败专用错误。
 *
 * <p>401 不是"网络抖了一下"，重连三次还是 401，只会让用户多等三秒半才看到提示；
 * 这类错误必须直接上报，不进重连循环。</p>
 */
class RunEventAuthError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'RunEventAuthError'
  }
}

/** 退避：0.5s / 1s / 2s，别把后端当压力测试机。 */
function backoff(attempt: number): number {
  return 500 * 2 ** (attempt - 1)
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

/**
 * 订阅一次 run 的进度。
 *
 * @param tripId 行程 ID
 * @param runId run ID
 * @param handlers 回调
 * @param lastSeq 已收到的最大 seq，断线重连时用于补播
 */
export function openRunEvents(
  tripId: string,
  runId: string,
  handlers: RunEventHandlers,
  lastSeq = 0
): RunEventStream {
  const controller = new AbortController()
  let closed = false
  let seq = lastSeq
  let retries = 0
  // 收到 run.end 且是终态时置位：正常结束不该再重连
  let ended = false

  async function connectOnce(): Promise<void> {
    // 必须走 authorizedFetch：令牌存在 sessionStorage（tokenStorage.ts），不是 localStorage.token；
    // 而且它会在 401 时用刷新令牌续命，避免长连接拿着过期令牌被直接判"未登录"
    const response = await authorizedFetch(
      `${API_BASE_URL}/v1/trips/${tripId}/runs/${runId}/events?lastSeq=${seq}`,
      {
        headers: { Accept: 'text/event-stream' },
        signal: controller.signal
      }
    )
    if (response.status === 401) {
      throw new RunEventAuthError('未登录或登录已失效，无法订阅进度。')
    }
    if (!response.ok || !response.body) {
      throw new Error(`订阅进度失败：HTTP ${response.status}`)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    const parser = createSseParser((frame) => {
      let event: RunEvent
      try {
        event = JSON.parse(frame.data) as RunEvent
      } catch {
        // 非 JSON 的 data 帧（例如网关塞的错误文本）直接丢弃，别让一帧坏数据打断整个流
        return
      }
      if (typeof event.seq === 'number' && event.seq > seq) {
        seq = event.seq
      }
      // 收到真帧说明上游是活着的，重连预算重新算：
      // 否则一条断过几次的长流会把额度耗光，后面真断线就没得重连了
      retries = 0
      if (event.type === 'run.end') {
        const status = String(event.status ?? '')
        // 追问是"暂停"而不是"结束"，流必须留着：用户补完参数后事件还会继续从这里来
        if (status !== 'clarify' && status !== 'awaiting') {
          ended = true
        }
      }
      handlers.onEvent(event)
    })

    while (!closed) {
      const { value, done } = await reader.read()
      if (done) {
        break
      }
      if (value) {
        parser.push(decoder.decode(value, { stream: true }))
      }
    }
    parser.flush()
  }

  async function run(): Promise<void> {
    while (!closed && !ended) {
      try {
        await connectOnce()
        if (closed) {
          return
        }
        if (ended) {
          handlers.onClose?.()
          return
        }
        // 上游正常关流但没见到 run.end：可能是进程重启，按断线处理
        throw new Error('事件流意外结束')
      } catch (error) {
        if (closed) {
          return
        }
        if (error instanceof DOMException && error.name === 'AbortError') {
          return
        }
        // 令牌无效就到此为止：重连拿到的还是 401，只会让提示晚三秒才出现
        if (error instanceof RunEventAuthError) {
          handlers.onError?.(error)
          return
        }
        retries += 1
        if (retries > MAX_RETRY) {
          handlers.onError?.(error instanceof Error ? error : new Error(String(error)))
          return
        }
        await sleep(backoff(retries))
      }
    }
  }

  void run()

  return {
    close() {
      closed = true
      controller.abort()
    }
  }
}
