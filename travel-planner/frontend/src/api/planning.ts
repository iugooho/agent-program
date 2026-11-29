import axios from 'axios'

import { ChatApiError } from '@/api/chat'
import { API_BASE_URL, authorizedFetch, http } from '@/api/http'
import type {
  ChatExchangeResponse,
  PlanningProgressResponse,
  TripCreatedResponse
} from '@/api/schema'
import { parseSseStream } from '@/realtime/sse'

interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
}

interface ApiErrorBody {
  code?: number
  message?: string
}

/** 一句话发起规划，返回 tripId、会话与第一帧进度。 */
export async function startTrip(message: string): Promise<TripCreatedResponse> {
  return unwrap(
    http.post<ApiEnvelope<TripCreatedResponse>>('/v1/trips', { message }),
    '发起规划失败'
  )
}

/** 在规划会话里继续对话，后端会落库并触发助手回复。 */
export async function sendTripMessage(
  tripId: number,
  content: string
): Promise<ChatExchangeResponse> {
  return unwrap(
    http.post<ApiEnvelope<ChatExchangeResponse>>(`/v1/trips/${tripId}/messages`, { content }),
    '发送消息失败'
  )
}

/** 规划进度流的事件回调。 */
export interface PlanningStreamHandlers {
  onReady?: (tripId: number) => void
  onProgress: (progress: PlanningProgressResponse) => void
  onDone: (progress: PlanningProgressResponse) => void
}

/** 订阅参数。 */
export interface PlanningStreamOptions {
  signal?: AbortSignal
}

/**
 * 订阅七段规划进度。
 *
 * <p>EventSource 不能带 Authorization，所以同样用 fetch + ReadableStream；
 * 进度是状态快照，断线后重新调用本方法即可拿到当前进度，不需要 Last-Event-ID。</p>
 */
export async function streamProgress(
  tripId: number,
  handlers: PlanningStreamHandlers,
  options: PlanningStreamOptions = {}
): Promise<void> {
  const url = `${API_BASE_URL}/v1/trips/${encodeURIComponent(String(tripId))}/stream`
  const response = await authorizedFetch(url, {
    headers: { Accept: 'text/event-stream' },
    signal: options.signal,
    cache: 'no-store'
  })
  if (!response.ok || !response.body) {
    throw await readErrorResponse(response, '订阅规划进度失败')
  }

  for await (const event of parseSseStream(response.body)) {
    if (event.event === 'ready') {
      handlers.onReady?.(parsePayload<{ tripId: number }>(event.data).tripId)
      continue
    }
    if (event.event === 'progress') {
      handlers.onProgress(parsePayload<PlanningProgressResponse>(event.data))
      continue
    }
    if (event.event === 'done') {
      handlers.onDone(parsePayload<PlanningProgressResponse>(event.data))
      return
    }
    if (event.event === 'error') {
      const payload = parsePayload<{ code: number; message: string }>(event.data)
      throw new ChatApiError(payload.message, payload.code, response.status)
    }
  }

  throw new ChatApiError('规划进度连接已断开', undefined, 0)
}

async function unwrap<T>(
  request: Promise<{ data: ApiEnvelope<T>; status: number }>,
  fallback: string
): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new ChatApiError(response.data.message, response.data.code, response.status)
    }
    return response.data.data
  } catch (error: unknown) {
    if (error instanceof ChatApiError) {
      throw error
    }
    if (axios.isAxiosError<ApiErrorBody>(error)) {
      throw new ChatApiError(
        error.response?.data?.message ?? fallback,
        error.response?.data?.code,
        error.response?.status
      )
    }
    throw error instanceof Error ? error : new ChatApiError(fallback)
  }
}

function parsePayload<T>(data: string): T {
  try {
    return JSON.parse(data) as T
  } catch {
    throw new ChatApiError('服务端返回了无法解析的进度数据')
  }
}

async function readErrorResponse(response: Response, fallback: string): Promise<ChatApiError> {
  let message = `${fallback}（HTTP ${response.status}）`
  let code: number | undefined
  try {
    const body = (await response.json()) as ApiErrorBody
    if (body.message) {
      message = body.message
    }
    code = body.code
  } catch {
    // 非 JSON 错误响应，保留 HTTP 状态即可。
  }
  return new ChatApiError(message, code, response.status)
}
