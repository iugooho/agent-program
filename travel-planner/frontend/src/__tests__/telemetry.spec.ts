import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { submitEvents } from '@/api/portrait'
import { clearTokens, saveTokens } from '@/auth/tokenStorage'
import { isPageTrackable, pageTargetOf } from '@/telemetry/pages'
import {
  flush,
  resetTelemetryForTest,
  track,
  trackClick,
  trackDwell,
  trackFavorite,
  trackSearch,
  trackShare
} from '@/telemetry/track'
import { attractionTargetOf, planPointTargetOf, trackPlanSubmitted } from '@/telemetry/userEvents'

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
    saveTokens('test-access-token', 'test-refresh-token')
  })

  afterEach(() => {
    clearTokens()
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

  it('游客行为不进入队列，也不会粘到之后登录的账号名下', async () => {
    clearTokens()
    trackClick(target)
    await flush()

    expect(submitEvents).not.toHaveBeenCalled()
  })

  it('新地图、规划、检索、收藏与分享均映射到后端支持的维度', async () => {
    const westLake = { id: 'west-lake', name: '杭州西湖' }
    trackClick(attractionTargetOf(westLake))
    trackDwell(attractionTargetOf(westLake), 60_000)
    trackFavorite(attractionTargetOf(westLake))
    trackShare(attractionTargetOf(westLake))
    trackSearch('  成都 火锅  ')
    trackPlanSubmitted('trip-20261219-abcd', '成都出发去九寨沟五天，预算8000')
    trackClick(planPointTargetOf({ kind: '餐饮', name: '午餐：柳巷面', poiId: 'B001' })!)
    await flush()

    const batch = vi.mocked(submitEvents).mock.calls[0][0]
    expect(batch).toHaveLength(7)
    expect(batch[0]).toMatchObject({
      type: 'CLICK',
      targetType: 'ATTRACTION',
      targetId: 'explorer:west-lake',
      targetName: '杭州西湖'
    })
    expect(batch[1]).toMatchObject({
      type: 'DWELL',
      targetType: 'ATTRACTION',
      targetId: 'explorer:west-lake'
    })
    expect(batch[2]).toMatchObject({ type: 'FAVORITE', targetId: 'explorer:west-lake' })
    expect(batch[3]).toMatchObject({ type: 'SHARE', targetId: 'explorer:west-lake' })
    expect(batch[4]).toMatchObject({
      type: 'SEARCH',
      targetType: 'KEYWORD',
      targetId: '成都 火锅',
      targetName: '成都 火锅'
    })
    expect(batch[5]).toMatchObject({
      type: 'CLICK',
      targetType: 'ITINERARY',
      targetId: 'trip-20261219-abcd'
    })
    expect(batch[5].targetName).toContain('九寨沟')
    expect(batch[6]).toMatchObject({
      type: 'CLICK',
      targetType: 'RESTAURANT',
      targetId: 'itinerary:B001',
      targetName: '柳巷面'
    })
  })

  it('页面标识只用稳定的路由名，登录页和 403 不计入兴趣', () => {
    expect(pageTargetOf('home')).toEqual({
      targetType: 'PAGE',
      targetId: 'home',
      targetName: '首页'
    })
    expect(pageTargetOf('admin-console').targetName).toBe('企业后台')
    expect(isPageTrackable('home')).toBe(true)
    expect(isPageTrackable('planner')).toBe(true)
    expect(isPageTrackable('login')).toBe(false)
    expect(isPageTrackable('forbidden')).toBe(false)
    expect(isPageTrackable(undefined)).toBe(false)
  })
})
