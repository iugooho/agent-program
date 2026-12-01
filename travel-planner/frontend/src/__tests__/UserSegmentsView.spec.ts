import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { fetchUserSegments } from '@/api/stats'
import UserSegmentsView from '@/views/UserSegmentsView.vue'

vi.mock('@/api/stats', () => ({
  fetchUserSegments: vi.fn()
}))

const mockedFetchUserSegments = vi.mocked(fetchUserSegments)

const SAMPLE = {
  totalUsers: 10,
  windowDays: 90,
  segments: [
    {
      segment: 'HEAVY_ACTIVE',
      label: '高频活跃',
      userCount: 2,
      eventCount: 80,
      avgEventCount: 40,
      share: 20
    },
    {
      segment: 'ACTIVE',
      label: '活跃',
      userCount: 3,
      eventCount: 30,
      avgEventCount: 10,
      share: 30
    },
    { segment: 'SILENT', label: '沉默', userCount: 4, eventCount: 8, avgEventCount: 2, share: 40 },
    { segment: 'CHURNED', label: '流失', userCount: 1, eventCount: 1, avgEventCount: 1, share: 10 }
  ]
}

describe('UserSegmentsView', () => {
  beforeEach(() => {
    mockedFetchUserSegments.mockReset()
  })

  it('渲染四个分组的人数、占比与人均事件量', async () => {
    mockedFetchUserSegments.mockResolvedValue(SAMPLE)

    const wrapper = mount(UserSegmentsView)
    await flushPromises()

    expect(wrapper.text()).toContain('用户画像分组')
    expect(wrapper.text()).toContain('10')
    expect(wrapper.text()).toContain('高频活跃')
    expect(wrapper.text()).toContain('20.0%')
    expect(wrapper.text()).toContain('2 人')
    expect(wrapper.text()).toContain('人均 40.0 次事件')
    expect(wrapper.findAll('.segment')).toHaveLength(4)
  })

  it('没有埋点时给出空态提示，而不是四个 0', async () => {
    mockedFetchUserSegments.mockResolvedValue({
      totalUsers: 0,
      windowDays: 90,
      segments: []
    })

    const wrapper = mount(UserSegmentsView)
    await flushPromises()

    expect(wrapper.text()).toContain('窗口内还没有任何用户埋点')
    expect(wrapper.findAll('.segment')).toHaveLength(0)
  })

  it('接口失败时展示错误信息', async () => {
    mockedFetchUserSegments.mockRejectedValue(new Error('无访问权限'))

    const wrapper = mount(UserSegmentsView)
    await flushPromises()

    expect(wrapper.text()).toContain('加载失败')
    expect(wrapper.text()).toContain('无访问权限')
  })
})
