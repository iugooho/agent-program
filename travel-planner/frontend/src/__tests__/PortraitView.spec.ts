import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import { fetchProfile } from '@/api/portrait'
import { fetchPortraitDetail, fetchPortraitUsers } from '@/api/portraitAdmin'
import { useAuthStore } from '@/stores/auth'
import { usePortraitStore } from '@/stores/portrait'
import PortraitView from '@/views/PortraitView.vue'
import { clearFavoritesForTest } from '@/utils/favorites'

vi.mock('@/api/portraitAdmin', () => ({
  fetchPortraitUsers: vi.fn(),
  fetchPortraitDetail: vi.fn()
}))

const emptyProfile = {
  userId: 1,
  totalEvents: 0,
  recent7dEvents: 0,
  tags: [],
  behaviors: [],
  lastEventAt: null,
  generatedAt: null
}

vi.mock('@/api/portrait', () => ({
  fetchProfile: vi.fn(async () => emptyProfile),
  fetchRecentEvents: vi.fn(async () => []),
  PortraitApiError: class extends Error {}
}))

vi.mock('@/telemetry/track', () => ({
  trackPageView: vi.fn(),
  trackDwell: vi.fn(),
  flush: vi.fn(),
  track: vi.fn()
}))

const mockedUsers = vi.mocked(fetchPortraitUsers)
const mockedDetail = vi.mocked(fetchPortraitDetail)
const mounted: Array<ReturnType<typeof mount>> = []

function user(overrides: Record<string, unknown> = {}) {
  return {
    userId: 1,
    username: 'demo',
    nickname: '演示用户',
    totalEvents: 20,
    recent7dEvents: 6,
    lastEventAt: new Date().toISOString(),
    tags: [{ name: '外婆家', targetType: 'RESTAURANT', score: 9, percent: 100 }],
    ...overrides
  }
}

function detailOf(target: ReturnType<typeof user>) {
  return {
    user: target,
    behaviors: [{ type: 'CLICK', label: '点击', count: 8 }],
    events: [
      {
        type: 'CLICK',
        label: '点击',
        targetType: 'RESTAURANT',
        targetId: 'r1',
        targetName: '外婆家',
        createTime: new Date().toISOString()
      }
    ],
    generatedAt: new Date().toISOString()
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
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

/** 给当前登录账号塞权限，模拟普通用户或管理员。 */
function signIn(permissions: string[], id = 2) {
  const auth = useAuthStore()
  auth.user = {
    id,
    username: id === 2 ? 'admin' : 'demo',
    nickname: id === 2 ? '本地管理员' : '演示用户',
    email: '',
    phone: '',
    avatarUrl: '',
    bio: '',
    role: '',
    roles: [],
    permissions,
    status: 'ACTIVE',
    createTime: '',
    lastLoginTime: ''
  }
}

describe('PortraitView（用户画像）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    clearFavoritesForTest()
    mockedUsers.mockReset().mockResolvedValue({ items: [user()], total: 1, page: 1, size: 8 })
    mockedDetail.mockReset().mockResolvedValue(detailOf(user()))
    const portrait = usePortraitStore()
    portrait.profile = null as never
    portrait.events = []
  })

  afterEach(() => {
    while (mounted.length) mounted.pop()?.unmount()
    vi.useRealTimers()
  })

  it('管理员进来先拉用户名单，并默认打开第一个人的画像', async () => {
    signIn(['admin.user.read', 'user.profile.read'])
    const wrapper = await mountPage()

    expect(mockedUsers).toHaveBeenCalledWith('', 1, 8)
    expect(mockedDetail).toHaveBeenCalledWith(1)
    expect(wrapper.get('.user-panel').text()).toContain('演示用户')
    expect(wrapper.text()).toContain('用户画像')
    // 右侧展示的是被选中那个人的兴趣，不是自己的
    expect(wrapper.get('.hero-text').text()).toContain('外婆家')
  })

  it('点另一个用户，右侧换成他的画像', async () => {
    signIn(['admin.user.read'])
    mockedUsers.mockResolvedValue({
      items: [user(), user({ userId: 3, username: 'lisi', nickname: '李四', tags: [] })],
      total: 2,
      page: 1,
      size: 8
    })
    mockedDetail.mockImplementation(async (id: number) =>
      id === 3
        ? detailOf(user({ userId: 3, username: 'lisi', nickname: '李四', tags: [] }))
        : detailOf(user())
    )
    const wrapper = await mountPage()

    await wrapper.findAll('.user-list li')[1].trigger('click')
    await flushPromises()

    expect(mockedDetail).toHaveBeenLastCalledWith(3)
    expect(wrapper.get('.subject-name').text()).toContain('李四')
  })

  it('输入关键字后按第 1 页重新检索', async () => {
    signIn(['admin.user.read'])
    const wrapper = await mountPage()

    await wrapper.get('.user-search').setValue('李四')
    await flushPromises()

    expect(mockedUsers).toHaveBeenLastCalledWith('李四', 1, 8)
  })

  it('人数超过一页时可以翻页', async () => {
    signIn(['admin.user.read'])
    mockedUsers.mockResolvedValue({ items: [user()], total: 20, page: 1, size: 8 })
    const wrapper = await mountPage()

    expect(wrapper.get('.user-pager').text()).toContain('1 / 3')
    await wrapper.findAll('.user-pager button')[1].trigger('click')
    await flushPromises()
    expect(mockedUsers).toHaveBeenLastCalledWith('', 2, 8)
  })

  it('没有管理权限时不显示用户名单，只展示自己的画像', async () => {
    signIn(['user.profile.read'], 1)
    vi.mocked(fetchProfile).mockResolvedValue({
      userId: 1,
      totalEvents: 5,
      recent7dEvents: 5,
      tags: [{ name: '西湖', targetType: 'ATTRACTION', score: 3, percent: 100 }],
      behaviors: [{ type: 'CLICK', label: '点击', count: 5 }],
      lastEventAt: new Date().toISOString(),
      generatedAt: new Date().toISOString()
    })

    const wrapper = await mountPage()

    expect(mockedUsers).not.toHaveBeenCalled()
    expect(wrapper.find('.user-panel').exists()).toBe(false)
    expect(wrapper.text()).toContain('没有查看他人画像的权限')
    expect(wrapper.get('.hero-text').text()).toContain('西湖')
  })

  it('管理员页面每 10 秒静默更新名单与当前选中用户的画像', async () => {
    signIn(['admin.user.read', 'user.profile.read'])
    vi.useFakeTimers()
    const wrapper = await mountPage()
    expect(wrapper.get('.auto-refresh-note').text()).toContain('每 10 秒自动更新')

    mockedUsers.mockClear()
    mockedDetail.mockClear()
    const updated = user({
      totalEvents: 23,
      lastEventAt: new Date().toISOString(),
      tags: [{ name: '杭州西湖', targetType: 'ATTRACTION', score: 12, percent: 100 }]
    })
    mockedUsers.mockResolvedValue({ items: [updated], total: 1, page: 1, size: 8 })
    mockedDetail.mockResolvedValue({
      ...detailOf(updated),
      generatedAt: new Date().toISOString()
    })

    await vi.advanceTimersByTimeAsync(10_000)
    await flushPromises()

    expect(mockedUsers).toHaveBeenCalledWith('', 1, 8)
    expect(mockedDetail).toHaveBeenCalledWith(1)
    expect(wrapper.get('.user-panel').text()).toContain('23 次行为')
    expect(wrapper.get('.hero-text').text()).toContain('杭州西湖')
    // 后台更新不切 loading，讲解时按钮不抖成“加载中…”。
    expect(wrapper.get('.refresh').text()).toBe('立即刷新')
  })

  it('普通用户的自画像也会自动更新，静默轮询失败保留上次结果', async () => {
    signIn(['user.profile.read'], 1)
    vi.useFakeTimers()
    vi.mocked(fetchProfile).mockResolvedValue({
      ...emptyProfile,
      totalEvents: 2,
      lastEventAt: new Date().toISOString(),
      generatedAt: new Date().toISOString(),
      tags: [{ name: '成都火锅', targetType: 'KEYWORD', score: 3, percent: 100 }]
    })
    const wrapper = await mountPage()
    expect(wrapper.get('.hero-text').text()).toContain('成都火锅')

    vi.mocked(fetchProfile).mockRejectedValueOnce(new Error('network'))
    await vi.advanceTimersByTimeAsync(10_000)
    await flushPromises()
    expect(wrapper.get('.hero-text').text()).toContain('成都火锅')
    expect(wrapper.find('.alert').exists()).toBe(false)

    vi.mocked(fetchProfile).mockResolvedValue({
      ...emptyProfile,
      totalEvents: 5,
      lastEventAt: new Date().toISOString(),
      generatedAt: new Date().toISOString(),
      tags: [{ name: '杭州西湖', targetType: 'ATTRACTION', score: 9, percent: 100 }]
    })
    await vi.advanceTimersByTimeAsync(10_000)
    await flushPromises()
    expect(wrapper.get('.hero-text').text()).toContain('杭州西湖')
    expect(wrapper.get('.refresh').text()).toBe('立即刷新')
  })

  it('离开页面后停止轮询', async () => {
    signIn(['admin.user.read'])
    vi.useFakeTimers()
    const wrapper = await mountPage()
    mockedUsers.mockClear()
    wrapper.unmount()
    mounted.pop()

    await vi.advanceTimersByTimeAsync(30_000)
    expect(mockedUsers).not.toHaveBeenCalled()
  })
})
