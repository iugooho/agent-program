import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import {
  fetchAdminReviews,
  fetchAdminUsers,
  fetchScheduledJobs,
  runScheduledJob,
  updateUserStatus
} from '@/api/adminConsole'
import AdminConsoleView from '@/views/AdminConsoleView.vue'

vi.mock('@/api/adminConsole', () => ({
  fetchAdminUsers: vi.fn(),
  updateUserStatus: vi.fn(),
  fetchAdminReviews: vi.fn(),
  submitAdminReview: vi.fn(),
  decideAdminReview: vi.fn(),
  fetchAdminAuditLogs: vi.fn(),
  fetchRuntimeAlerts: vi.fn(),
  fetchRuntimeEvents: vi.fn(),
  fetchRuntimeGroups: vi.fn(),
  fetchRuntimeRecentRuns: vi.fn(),
  fetchRuntimeTimeline: vi.fn(),
  fetchScheduledJobs: vi.fn(),
  runScheduledJob: vi.fn()
}))

// 控制台里的运行日志面板与大屏下钻都依赖 router，挂载时给一个最小内存路由。
const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { render: () => null } },
    { path: '/admin/console', component: { render: () => null } },
    { path: '/admin/agent-trace', component: { render: () => null } }
  ]
})

const mockedFetchAdminUsers = vi.mocked(fetchAdminUsers)
const mockedUpdateUserStatus = vi.mocked(updateUserStatus)
const mockedFetchAdminReviews = vi.mocked(fetchAdminReviews)
const mockedFetchScheduledJobs = vi.mocked(fetchScheduledJobs)
const mockedRunScheduledJob = vi.mocked(runScheduledJob)

const USER = {
  id: 7,
  username: 'demo',
  nickname: '演示账号',
  email: 'demo@example.com',
  role: 'USER',
  status: 'ACTIVE',
  createTime: '2026-11-01T10:00:00',
  lastLoginTime: '2026-12-01T08:30:00'
}

function mountConsole() {
  return mount(AdminConsoleView, { global: { plugins: [createPinia(), router] } })
}

describe('AdminConsoleView', () => {
  beforeEach(() => {
    mockedFetchAdminUsers.mockReset()
    mockedUpdateUserStatus.mockReset()
    mockedFetchAdminReviews.mockReset()
    mockedFetchScheduledJobs.mockReset()
    mockedRunScheduledJob.mockReset()
    mockedFetchAdminUsers.mockResolvedValue({ items: [USER], total: 1, page: 1, size: 20 })
  })

  it('默认打开用户管理，渲染账号与分页信息', async () => {
    const wrapper = mountConsole()
    await flushPromises()

    expect(wrapper.text()).toContain('企业后台管理台')
    expect(wrapper.text()).toContain('demo')
    expect(wrapper.text()).toContain('demo@example.com')
    expect(wrapper.text()).toContain('共 1 个账号')
    expect(mockedFetchAdminUsers).toHaveBeenCalledTimes(1)
  })

  it('点禁用会调用状态接口并就地更新徽标', async () => {
    mockedUpdateUserStatus.mockResolvedValue({ ...USER, status: 'DISABLED' })

    const wrapper = mountConsole()
    await flushPromises()

    await wrapper.find('.link').trigger('click')
    await flushPromises()

    expect(mockedUpdateUserStatus).toHaveBeenCalledWith(7, 'DISABLED')
    expect(wrapper.text()).toContain('已禁用')
    expect(wrapper.text()).toContain('demo 已禁用')
  })

  it('切到审核中心才去拉审核记录', async () => {
    mockedFetchAdminReviews.mockResolvedValue({
      items: [
        {
          id: 3,
          targetType: 'ITINERARY',
          targetId: '1024',
          title: '成都三日游方案',
          summary: '含都江堰与熊猫基地',
          status: 'PENDING',
          submitterId: 7,
          submitterName: 'demo',
          reviewerId: null,
          reviewerName: '',
          reviewComment: '',
          submitTime: '2026-12-01T09:00:00',
          reviewTime: null
        }
      ],
      total: 1,
      page: 1,
      size: 10
    })

    const wrapper = mountConsole()
    await flushPromises()
    expect(mockedFetchAdminReviews).not.toHaveBeenCalled()

    const reviewTab = wrapper.findAll('.tab').find((item) => item.text() === '审核中心')
    await reviewTab?.trigger('click')
    await flushPromises()

    expect(mockedFetchAdminReviews).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('成都三日游方案')
    expect(wrapper.text()).toContain('待审核')
  })

  it('定时任务面板可以手动执行一次并展示耗时', async () => {
    mockedFetchScheduledJobs.mockResolvedValue([
      {
        key: 'StatsRealtimePublisher.pushSnapshot',
        target:
          'com.travelagent.travelplanner.stats.infrastructure.realtime.StatsRealtimePublisher.pushSnapshot',
        trigger: '每 2 秒',
        lastStatus: 'SUCCESS',
        lastFireTime: '2026-12-01T09:10:00',
        lastError: '',
        nextFireTime: '2026-12-01T09:10:02'
      }
    ])
    mockedRunScheduledJob.mockResolvedValue({
      key: 'StatsRealtimePublisher.pushSnapshot',
      success: true,
      tookMillis: 18,
      message: '已执行一次，耗时 18 ms'
    })

    const wrapper = mountConsole()
    await flushPromises()

    const jobsTab = wrapper.findAll('.tab').find((item) => item.text() === '定时任务')
    await jobsTab?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('StatsRealtimePublisher.pushSnapshot')
    expect(wrapper.text()).toContain('成功')

    await wrapper.find('.job-run').trigger('click')
    await flushPromises()

    expect(mockedRunScheduledJob).toHaveBeenCalledWith('StatsRealtimePublisher.pushSnapshot')
    expect(wrapper.text()).toContain('耗时 18 ms')
  })
})
