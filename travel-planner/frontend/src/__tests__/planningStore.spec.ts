import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { startTrip, streamProgress } from '@/api/planning'
import type { PlanningProgressResponse } from '@/api/schema'
import { usePlanningStore } from '@/stores/planning'

vi.mock('@/api/planning', () => ({
  startTrip: vi.fn(),
  streamProgress: vi.fn()
}))

const progress: PlanningProgressResponse = {
  tripId: 7,
  stage: 'REQUEST_PARSING',
  stageLabel: '解析需求',
  status: 'RUNNING',
  statusLabel: '进行中',
  percent: 7,
  message: '等待智能体解析需求（模块 C）',
  stages: [
    { stage: 'REQUEST_PARSING', stageLabel: '解析需求', status: 'RUNNING', statusLabel: '进行中' },
    { stage: 'TRANSPORT', stageLabel: '查交通', status: 'WAITING', statusLabel: '等待中' }
  ],
  updatedAt: '2026-11-29T10:00:00'
}

describe('planning store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    vi.useRealTimers()
  })

  it('发起规划后写入 tripId 与首帧进度，并订阅进度流', async () => {
    vi.mocked(startTrip).mockResolvedValue({
      tripId: 7,
      conversationId: 11,
      title: '云南 5 天',
      progress
    })
    vi.mocked(streamProgress).mockImplementation(() => new Promise<void>(() => undefined))

    const store = usePlanningStore()
    const conversationId = await store.start('去云南 5 天')
    await flushPromises()

    expect(conversationId).toBe(11)
    expect(store.tripId).toBe(7)
    expect(store.percent).toBe(7)
    expect(store.currentStageLabel).toBe('解析需求')
    expect(streamProgress).toHaveBeenCalledWith(
      7,
      expect.any(Object),
      expect.objectContaining({ signal: expect.any(AbortSignal) })
    )
    store.reset()
  })

  it('收到 progress 事件后更新当前阶段与百分比', async () => {
    vi.mocked(startTrip).mockResolvedValue({
      tripId: 7,
      conversationId: 11,
      title: '云南 5 天',
      progress
    })
    vi.mocked(streamProgress).mockImplementation(async (_tripId, handlers) => {
      handlers.onReady?.(7)
      handlers.onProgress({
        ...progress,
        stage: 'TRANSPORT',
        stageLabel: '查交通',
        status: 'WAITING',
        statusLabel: '等待中',
        percent: 14
      })
      throw new Error('stream closed')
    })

    const store = usePlanningStore()
    await store.start('去云南 5 天')
    await flushPromises()

    expect(store.progress?.stage).toBe('TRANSPORT')
    expect(store.percent).toBe(14)
    expect(store.stages).toHaveLength(2)
    store.reset()
  })

  it('连接中断后 3 秒自动重连', async () => {
    vi.useFakeTimers()
    vi.mocked(startTrip).mockResolvedValue({
      tripId: 7,
      conversationId: 11,
      title: '云南 5 天',
      progress
    })
    vi.mocked(streamProgress).mockRejectedValue(new Error('network'))

    const store = usePlanningStore()
    await store.start('去云南 5 天')
    await flushPromises()

    expect(store.connection).toBe('reconnecting')
    expect(vi.mocked(streamProgress)).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(3_000)

    expect(vi.mocked(streamProgress)).toHaveBeenCalledTimes(2)
    store.reset()
    vi.useRealTimers()
  })
})
