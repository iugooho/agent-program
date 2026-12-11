import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { PlanningSession } from '@/features/planner/api'

const fetchPlanningSessionsMock = vi.fn()
const fetchItineraryMock = vi.fn()
const pushMock = vi.fn()

vi.mock('@/features/planner/api', () => ({
  fetchPlanningSessions: (...args: unknown[]) => fetchPlanningSessionsMock(...args),
  fetchItinerary: (...args: unknown[]) => fetchItineraryMock(...args)
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))

import MyTripsView from '@/views/MyTripsView.vue'

function session(overrides: Partial<PlanningSession> = {}): PlanningSession {
  return {
    conversationId: 1,
    threadId: 'thread-1',
    tripId: 'trip-1',
    title: '成都 4 日轻松游',
    latestRunId: 'run-1',
    messageCount: 6,
    lastMessagePreview: '想看熊猫和美食',
    lastMessageTime: '2026-12-10T10:00:00',
    ...overrides
  }
}

describe('MyTripsView', () => {
  beforeEach(() => {
    fetchPlanningSessionsMock.mockReset()
    fetchItineraryMock.mockReset()
    pushMock.mockReset()
    fetchItineraryMock.mockImplementation((tripId: string) =>
      Promise.resolve({
        status: 'completed',
        itinerary: {
          title: `${tripId} 的完整行程`,
          destination: '成都',
          days: []
        },
        error: ''
      })
    )
  })

  it('左侧选择行程后在右侧直接展示成稿，不跳转规划页', async () => {
    fetchPlanningSessionsMock.mockResolvedValue([
      session(),
      session({
        threadId: 'thread-2',
        tripId: 'trip-2',
        title: '西安美食之旅',
        lastMessagePreview: '想吃肉夹馍'
      }),
      session({
        threadId: 'thread-3',
        tripId: 'trip-3',
        title: '只聊了天气的会话',
        latestRunId: null
      })
    ])

    const wrapper = mount(MyTripsView)
    await flushPromises()

    expect(wrapper.findAll('.trip-item')).toHaveLength(2)
    expect(wrapper.text()).toContain('成都 4 日轻松游')
    expect(wrapper.text()).toContain('trip-1 的完整行程')
    expect(pushMock).not.toHaveBeenCalled()

    await wrapper.findAll('.trip-item')[1].trigger('click')
    await flushPromises()

    expect(fetchItineraryMock).toHaveBeenLastCalledWith('trip-2', 'run-1')
    expect(wrapper.text()).toContain('trip-2 的完整行程')
    expect(pushMock).not.toHaveBeenCalled()
  })

  it('按标题和需求摘要过滤左侧行程', async () => {
    fetchPlanningSessionsMock.mockResolvedValue([
      session(),
      session({
        threadId: 'thread-4',
        tripId: 'trip-4',
        title: '西安美食之旅',
        lastMessagePreview: '想吃肉夹馍'
      })
    ])

    const wrapper = mount(MyTripsView)
    await flushPromises()

    await wrapper.get('input').setValue('西安')
    expect(wrapper.findAll('.trip-item')).toHaveLength(1)
    expect(wrapper.text()).toContain('西安美食之旅')

    await wrapper.get('input').setValue('不存在的目的地')
    expect(wrapper.find('.list-empty').exists()).toBe(true)
  })

  it('没有生成记录时展示空状态和新建入口', async () => {
    fetchPlanningSessionsMock.mockResolvedValue([])

    const wrapper = mount(MyTripsView)
    await flushPromises()

    expect(wrapper.text()).toContain('还没有生成的行程')
    await wrapper.get('.initial-state .primary').trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'planner' })
  })
})
