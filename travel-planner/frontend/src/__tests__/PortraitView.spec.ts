import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import { fetchProfile, fetchRecentEvents } from '@/api/portrait'
import PortraitView from '@/views/PortraitView.vue'
import { clearFavoritesForTest, toggleFavorite } from '@/utils/favorites'

vi.mock('@/api/portrait', () => ({
  fetchProfile: vi.fn(),
  fetchRecentEvents: vi.fn(),
  PortraitApiError: class extends Error {}
}))

vi.mock('@/telemetry/track', () => ({
  trackPageView: vi.fn(),
  trackDwell: vi.fn(),
  flush: vi.fn(),
  track: vi.fn()
}))

const mockedFetchProfile = vi.mocked(fetchProfile)
const mockedFetchRecentEvents = vi.mocked(fetchRecentEvents)

/** 一天前的时间戳，用来构造「昨天」分组。 */
function daysAgo(days: number, hour = 10): string {
  const date = new Date()
  date.setDate(date.getDate() - days)
  date.setHours(hour, 0, 0, 0)
  return date.toISOString()
}

function profile(overrides: Record<string, unknown> = {}) {
  return {
    userId: 1,
    totalEvents: 42,
    recent7dEvents: 12,
    lastEventAt: daysAgo(0, 9),
    generatedAt: daysAgo(0, 9),
    tags: [
      { name: '西湖', targetType: 'ATTRACTION', score: 12.5, percent: 100 },
      { name: '马路边边麻辣烫', targetType: 'RESTAURANT', score: 8, percent: 64 }
    ],
    behaviors: [
      { type: 'CLICK', label: '点击', count: 9 },
      { type: 'FAVORITE', label: '收藏', count: 2 }
    ],
    ...overrides
  }
}

async function mountPage() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/portrait', name: 'portrait', component: PortraitView },
      { path: '/search', name: 'search', component: { template: '<div />' } }
    ]
  })
  await router.push('/portrait')
  await router.isReady()
  const wrapper = mount(PortraitView, { global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

describe('PortraitView', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    clearFavoritesForTest()
    mockedFetchProfile.mockReset().mockResolvedValue(profile())
    mockedFetchRecentEvents.mockReset().mockResolvedValue([])
  })

  it('摘要用一句话给出结论，而不是只堆数字', async () => {
    const wrapper = await mountPage()
    const hero = wrapper.get('.hero-text').text()
    expect(hero).toContain('西湖')
    expect(hero).toContain('景点')
    expect(hero).toContain('马路边边麻辣烫')
    expect(wrapper.get('.hero-stats').text()).toContain('42')
  })

  it('偏好构成按对象类型汇总，图例带占比', async () => {
    const wrapper = await mountPage()
    const legend = wrapper.findAll('.legend li').map((li) => li.text())
    // 12.5 : 8 → 61% : 39%
    expect(legend[0]).toContain('景点')
    expect(legend[0]).toContain('61%')
    expect(legend[1]).toContain('餐厅')
    expect(legend[1]).toContain('39%')
    expect(wrapper.findAll('.stack-seg')).toHaveLength(2)
  })

  it('兴趣排行把类别渲染成彩色 chip，第一名带高亮序号', async () => {
    const wrapper = await mountPage()
    const chips = wrapper.findAll('.chip').map((c) => c.text())
    expect(chips).toEqual(['景点', '餐厅'])
    expect(wrapper.get('.rank').classes()).toContain('top')
    // 第一条的横条是满宽，第二条按分值比例缩短
    expect(wrapper.findAll('.tag-fill')[0].attributes('style')).toContain('100%')
  })

  it('没有行为时给出空状态与引导，不渲染空的图表', async () => {
    mockedFetchProfile.mockResolvedValue(
      profile({ tags: [], behaviors: [], totalEvents: 0, recent7dEvents: 0, lastEventAt: null })
    )
    const wrapper = await mountPage()

    expect(wrapper.get('.hero-text').text()).toContain('还没有足够的行为')
    expect(wrapper.find('.stack').exists()).toBe(false)
    expect(wrapper.text()).toContain('还没有足够的行为数据')
  })

  it('最近行为按天分组，今天与昨天分开', async () => {
    mockedFetchRecentEvents.mockResolvedValue([
      { type: 'CLICK', label: '点击', targetType: 'RESTAURANT', targetId: 'r1', targetName: '火锅店', createTime: daysAgo(0, 11) },
      { type: 'FAVORITE', label: '收藏', targetType: 'ATTRACTION', targetId: 'a1', targetName: '西湖', createTime: daysAgo(0, 9) },
      { type: 'SEARCH', label: '搜索', targetType: 'KEYWORD', targetId: '川菜', targetName: '川菜', createTime: daysAgo(1, 15) }
    ])
    const wrapper = await mountPage()

    const labels = wrapper.findAll('.day-label').map((n) => n.text())
    expect(labels).toEqual(['今天', '昨天'])
    expect(wrapper.findAll('.event-list li')).toHaveLength(3)
    // 关键词类行为展示检索词本身
    expect(wrapper.text()).toContain('川菜')
  })

  it('收藏夹与检索页共享同一份数据，空时给出引导', async () => {
    const empty = await mountPage()
    expect(empty.text()).toContain('还没有收藏')

    toggleFavorite({ id: 7, title: '外婆家', category: 'restaurant', city: '杭州' })
    const filled = await mountPage()
    expect(filled.get('.fav-title').text()).toBe('外婆家')
    expect(filled.get('.fav-meta').text()).toContain('餐厅')
  })
})