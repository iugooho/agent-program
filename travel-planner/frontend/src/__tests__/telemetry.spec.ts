import { beforeEach, describe, expect, it, vi } from 'vitest'

import { submitEvents } from '@/api/portrait'
import { flush, resetTelemetryForTest, track, trackClick, trackDwell } from '@/telemetry/track'

vi.mock('@/api/portrait', () => ({
  submitEvents: vi.fn()
}))

const target = { targetType: 'ATTRACTION', targetId: '1024', targetName: '西湖' }

describe('telemetry', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(submitEvents).mockResolvedValue({ accepted: 1, receivedAt: '2026-11-29T10:00:00' })
    resetTelemetryForTest()
    vi.useRealTimers()
  })

  it('事件先进队列，flush 时合并成一次请求', async () => {
    trackClick(target)
    trackClick(target)

    expect(submitEvents).not.toHaveBeenCalled()

    await flush()

    expect(submitEvents).toHaveBeenCalledTimes(1)
    const batch = vi.mocked(submitEvents).mock.calls[0][0]
    expect(batch).toHaveLength(2)
    expect(batch[0]).toMatchObject({ type: 'CLICK', targetId: '1024', targetName: '西湖' })
  })

  it('达到 10 条自动上报', async () => {
    for (let index = 0; index < 10; index += 1) {
      trackClick(target)
    }
    await flush()

    expect(submitEvents).toHaveBeenCalledTimes(1)
    expect(vi.mocked(submitEvents).mock.calls[0][0]).toHaveLength(10)
  })

  it('空闲 5 秒后自动上报', async () => {
    vi.useFakeTimers()
    trackClick(target)

    await vi.advanceTimersByTimeAsync(5_000)

    expect(submitEvents).toHaveBeenCalledTimes(1)
    vi.useRealTimers()
  })

  it('停留事件携带毫秒数，上报失败静默丢弃', async () => {
    vi.mocked(submitEvents).mockRejectedValueOnce(new Error('network'))
    trackDwell(target, 60_000)
    await flush()

    trackClick(target)
    await flush()

    expect(submitEvents).toHaveBeenCalledTimes(2)
    expect(vi.mocked(submitEvents).mock.calls[0][0][0]).toMatchObject({
      type: 'DWELL',
      dwellMs: 60_000
    })
  })

  it('未知类型也按原样进入队列', async () => {
    track({ type: 'VIEW', targetType: 'PAGE', targetId: 'portrait', targetName: '我的画像' })
    await flush()

    expect(vi.mocked(submitEvents).mock.calls[0][0][0]).toMatchObject({
      type: 'VIEW',
      targetType: 'PAGE'
    })
  })
})
