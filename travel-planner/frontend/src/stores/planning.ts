import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { ChatApiError } from '@/api/chat'
import { startTrip as startTripRequest, streamProgress } from '@/api/planning'
import type { PlanningProgressResponse } from '@/api/schema'

/** 断线重连间隔：需求要求 SSE 断线 3 秒内自动重连。 */
const RECONNECT_DELAY_MS = 3_000
const MAX_RECONNECT = 5

/** 进度流的连接状态。 */
export type PlanningConnection =
  'idle' | 'connecting' | 'live' | 'reconnecting' | 'closed' | 'failed'

function readableError(error: unknown): string {
  if (error instanceof ChatApiError) {
    return error.message
  }
  return error instanceof Error ? error.message : '规划进度加载失败'
}

/**
 * 规划进度状态：一句话发起规划、订阅七段进度、断线自动重连。
 *
 * <p>进度是状态快照而不是增量，所以重连时不需要 Last-Event-ID，
 * 重新订阅后服务端会立刻推当前快照。</p>
 */
export const usePlanningStore = defineStore('planning', () => {
  const tripId = ref<number | null>(null)
  const conversationId = ref<number | null>(null)
  const progress = ref<PlanningProgressResponse | null>(null)
  const connection = ref<PlanningConnection>('idle')
  const attempts = ref(0)
  const error = ref('')

  const stages = computed(() => progress.value?.stages ?? [])
  const percent = computed(() => progress.value?.percent ?? 0)
  const currentStageLabel = computed(() => progress.value?.stageLabel ?? '')
  const finished = computed(
    () => progress.value?.status === 'COMPLETED' || progress.value?.status === 'FAILED'
  )

  let controller: AbortController | null = null
  let reconnectTimer: number | null = null
  let stopped = true

  /** 一句话发起规划，并在拿到 tripId 后立刻订阅进度。 */
  async function start(message: string): Promise<number | null> {
    reset()
    try {
      const created = await startTripRequest(message)
      tripId.value = created.tripId ?? null
      conversationId.value = created.conversationId ?? null
      progress.value = created.progress ?? null
      error.value = ''
      stopped = false
      void connect()
      return conversationId.value
    } catch (reason: unknown) {
      error.value = readableError(reason)
      throw reason
    }
  }

  /** 刷新页面后按会话里的 tripId 恢复订阅。 */
  function resume(id: number, conversation: number | null = null): void {
    if (tripId.value === id && !stopped) {
      return
    }
    stop()
    tripId.value = id
    conversationId.value = conversation
    progress.value = null
    error.value = ''
    attempts.value = 0
    stopped = false
    void connect()
  }

  async function connect(): Promise<void> {
    const id = tripId.value
    if (id === null || stopped) {
      return
    }
    controller?.abort()
    const current = new AbortController()
    controller = current
    connection.value = attempts.value === 0 ? 'connecting' : 'reconnecting'
    let finishedByServer = false
    try {
      await streamProgress(
        id,
        {
          onReady: () => {
            if (!stopped) {
              connection.value = 'live'
            }
          },
          onProgress: (snapshot) => {
            if (stopped) {
              return
            }
            progress.value = snapshot
            connection.value = 'live'
            attempts.value = 0
          },
          onDone: (snapshot) => {
            if (stopped) {
              return
            }
            progress.value = snapshot
            connection.value = 'closed'
            finishedByServer = true
          }
        },
        { signal: current.signal }
      )
      if (!stopped && !finishedByServer) {
        scheduleReconnect()
      }
    } catch (reason: unknown) {
      if (stopped || current.signal.aborted) {
        return
      }
      if (reason instanceof ChatApiError && isTerminal(reason)) {
        error.value = reason.message
        connection.value = 'failed'
        return
      }
      scheduleReconnect()
    }
  }

  function scheduleReconnect(): void {
    if (stopped) {
      return
    }
    if (attempts.value >= MAX_RECONNECT) {
      connection.value = 'failed'
      error.value = '规划进度连接中断，重新进入会话可以恢复'
      return
    }
    attempts.value += 1
    connection.value = 'reconnecting'
    reconnectTimer = window.setTimeout(() => {
      reconnectTimer = null
      void connect()
    }, RECONNECT_DELAY_MS)
  }

  /** 停止接收，服务端生成不受影响。 */
  function stop(): void {
    stopped = true
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    controller?.abort()
    controller = null
  }

  function reset(): void {
    stop()
    tripId.value = null
    conversationId.value = null
    progress.value = null
    connection.value = 'idle'
    attempts.value = 0
    error.value = ''
  }

  function isTerminal(streamError: ChatApiError): boolean {
    return (
      streamError.code === 401 ||
      streamError.code === 403 ||
      streamError.code === 4004 ||
      streamError.status === 404 ||
      streamError.status === 409
    )
  }

  return {
    tripId,
    conversationId,
    progress,
    connection,
    attempts,
    error,
    stages,
    percent,
    currentStageLabel,
    finished,
    start,
    resume,
    stop,
    reset,
    dismissError: () => {
      error.value = ''
    }
  }
})
