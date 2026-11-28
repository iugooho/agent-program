import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'

import { fetchTripPlans, planTrip } from '@/api/trips'
import { fetchTripSources } from '@/api/tools'
import TripPlannerView from '@/views/TripPlannerView.vue'

vi.mock('@/api/trips', () => ({
  planTrip: vi.fn(),
  fetchTripPlans: vi.fn(),
  fetchTripPlan: vi.fn(),
  deleteTripPlan: vi.fn()
}))

vi.mock('@/api/tools', () => ({
  fetchTripSources: vi.fn(),
  fetchToolCalls: vi.fn(),
  fetchCallEvidence: vi.fn()
}))

const mockedPlanTrip = vi.mocked(planTrip)
const mockedFetchTripPlans = vi.mocked(fetchTripPlans)
const mockedFetchTripSources = vi.mocked(fetchTripSources)

describe('TripPlannerView', () => {
  it('提交需求后展示结构化行程', async () => {
    mockedFetchTripPlans.mockResolvedValue([])
    mockedFetchTripSources.mockResolvedValue({
      tripId: 12,
      total: 1,
      items: [
        {
          id: 5,
          refType: 'travel_plan',
          refId: 12,
          sourceName: '高德地图',
          queryTime: '2026-10-27T08:00:00Z',
          degraded: false,
          disclaimer: '价格以实际预订页面为准'
        }
      ]
    })
    mockedPlanTrip.mockResolvedValue({
      mode: 'deepseek+java',
      savedPlanId: 12,
      request: {
        departureCity: '北京',
        destinations: ['杭州'],
        startDate: '2026-11-03',
        days: 1,
        travelers: 2,
        budget: 8000,
        travelStyles: ['休闲'],
        transportPreference: '高铁',
        foodPreferences: [],
        forbiddenItems: ['购物'],
        accommodationPreferences: ['交通便利']
      },
      itinerary: {
        title: '杭州 1 日旅行计划',
        totalBudget: 1320,
        budgetSummary: {
          attractions: 160,
          food: 360,
          accommodationAndTransport: 800,
          total: 1320
        },
        days: [
          {
            dayNumber: 1,
            date: '2026-11-03',
            city: '杭州',
            notes: ['晴'],
            items: [
              {
                title: '西湖',
                type: '风景名胜',
                startTime: '09:00:00',
                endTime: '11:30:00',
                location: '杭州市西湖区',
                estimatedCost: 80,
                notes: '预留交通时间'
              }
            ]
          }
        ],
        warnings: ['价格以实时查询为准'],
        evidences: [
          { source: '高德地图', description: '杭州景点 POI', fetchedAt: '2026-10-27T08:00:00Z' }
        ]
      }
    })

    const wrapper = mount(TripPlannerView)
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(mockedPlanTrip).toHaveBeenCalledWith(expect.stringContaining('杭州'))
    expect(mockedFetchTripSources).toHaveBeenCalledWith(12)
    expect(wrapper.text()).toContain('杭州 1 日旅行计划')
    expect(wrapper.text()).toContain('西湖')
    expect(wrapper.text()).toContain('deepseek+java')
    expect(wrapper.text()).toContain('已保存为计划 #12')
    expect(wrapper.text()).toContain('高德地图')
    expect(wrapper.text()).toContain('价格以实际预订页面为准')
  })

  it('来源接口失败时给出提示但不影响行程展示', async () => {
    mockedFetchTripPlans.mockResolvedValue([])
    mockedFetchTripSources.mockRejectedValue(new Error('行程数据来源加载失败'))
    mockedPlanTrip.mockResolvedValue({
      mode: 'rule-based',
      savedPlanId: 13,
      request: {
        departureCity: '北京',
        destinations: ['杭州'],
        startDate: '2026-11-03',
        days: 1,
        travelers: 2,
        budget: 8000,
        travelStyles: [],
        transportPreference: '高铁',
        foodPreferences: [],
        forbiddenItems: [],
        accommodationPreferences: []
      },
      itinerary: {
        title: '杭州 1 日旅行计划',
        totalBudget: 0,
        budgetSummary: {
          attractions: 0,
          food: 0,
          accommodationAndTransport: 0,
          total: 0
        },
        days: [],
        warnings: [],
        evidences: []
      }
    })

    const wrapper = mount(TripPlannerView)
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('杭州 1 日旅行计划')
    expect(wrapper.text()).toContain('行程数据来源加载失败')
  })
})
