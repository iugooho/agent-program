import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import {
  fetchAdminAuditLogs,
  fetchAdminAuditOverview,
  fetchAdminReviews,
  fetchAdminUsers,
  fetchScheduledJobs,
  runScheduledJob,
  updateUserStatus
} from '@/api/adminConsole'
import {
  fetchClientErrors,
  fetchLogOverview,
  fetchLoginLogs,
  fetchSuspiciousLogins
} from '@/api/logManage'
import { useAuthStore } from '@/stores/auth'
import AdminConsoleView from '@/views/AdminConsoleView.vue'

vi.mock('@/api/adminConsole', () => ({
  fetchAdminUsers: vi.fn(),
  updateUserStatus: vi.fn(),
  fetchAdminReviews: vi.fn(),
  submitAdminReview: vi.fn(),
  decideAdminReview: vi.fn(),
  fetchAdminAuditLogs: vi.fn(),
  fetchAdminAuditOverview: vi.fn(),
  fetchRuntimeAlerts: vi.fn(),
  fetchRuntimeEvents: vi.fn(),
  fetchRuntimeGroups: vi.fn(),
  fetchRuntimeRecentRuns: vi.fn(),
  fetchRuntimeTimeline: vi.fn(),
  fetchScheduledJobs: vi.fn(),
  runScheduledJob: vi.fn()
}))

vi.mock('@/api/logManage', () => ({
  LOGIN_EVENT_LABELS: { LOGIN: '登录成功', LOGIN_FAILED: '登录失败' },
  fetchLoginLogs: vi.fn(),
  fetchClientErrors: vi.fn(),
  fetchLogOverview: vi.fn(),
  fetchSuspiciousLogins: vi.fn()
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
const mockedFetchAdminAuditLogs = vi.mocked(fetchAdminAuditLogs)
const mockedFetchAdminAuditOverview = vi.mocked(fetchAdminAuditOverview)
const mockedFetchLoginLogs = vi.mocked(fetchLoginLogs)
const mockedFetchClientErrors = vi.mocked(fetchClientErrors)
const mockedFetchLogOverview = vi.mocked(fetchLogOverview)
const mockedFetchSuspiciousLogins = vi.mocked(fetchSuspiciousLogins)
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
  const pinia = createPinia()
  // 日志管理受 runtime.log.read 控制，这里给一个带该权限的管理员，否则 Tab 会被过滤掉。
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.user = {
    id: 1,
    username: 'admin',
    nickname: '管理员',
    email: 'admin@example.com',
    roles: ['SUPER_ADMIN'],
    permissions: ['admin.console.access', 'runtime.log.read', 'admin.audit.read'],
    avatar: null
  } as unknown as typeof auth.user
  return mount(AdminConsoleView, { global: { plugins: [pinia, router] } })
}

describe('AdminConsoleView', () => {
  beforeEach(() => {
    mockedFetchAdminUsers.mockReset()
    mockedUpdateUserStatus.mockReset()
    mockedFetchAdminReviews.mockReset()
    mockedFetchAdminAuditLogs.mockReset()
    mockedFetchAdminAuditOverview.mockReset()
    mockedFetchLoginLogs.mockReset()
    mockedFetchClientErrors.mockReset()
    mockedFetchScheduledJobs.mockReset()
    mockedRunScheduledJob.mockReset()
    mockedFetchAdminUsers.mockResolvedValue({ items: [USER], total: 1, page: 1, size: 20 })
    mockedFetchAdminAuditLogs.mockResolvedValue({ items: [], total: 0, page: 1, size: 20 })
    mockedFetchAdminAuditOverview.mockResolvedValue({
      total: 0,
      successCount: 0,
      clientErrorCount: 0,
      serverErrorCount: 0,
      distinctActors: 0
    })
    mockedFetchLoginLogs.mockResolvedValue({ items: [], total: 0, page: 1, size: 20 })
    mockedFetchClientErrors.mockResolvedValue({ items: [], total: 0, page: 1, size: 20 })
    mockedFetchSuspiciousLogins.mockReset()
    mockedFetchSuspiciousLogins.mockResolvedValue([])
    mockedFetchLogOverview.mockReset()
    mockedFetchLogOverview.mockResolvedValue({
      audit: { total: 12, today: 3, todayIssues: 1 },
      login: { total: 30, today: 4, todayIssues: 0 },
      runtime: { total: 88, today: 9, todayIssues: 2 },
      error: { total: 2, today: 0, todayIssues: 0 },
      trend: [
        { day: '2026-12-10', audit: 1, login: 2, runtime: 3, error: 0 },
        { day: '2026-12-11', audit: 2, login: 3, runtime: 4, error: 1 }
      ],
      suspiciousIps: []
    })
  })

  it('日志管理把六类日志收在一个入口，默认落在概览统计', async () => {
    const wrapper = mountConsole()
    await flushPromises()

    expect(wrapper.findAll('.tab').map((item) => item.text())).toEqual([
      '用户管理',
      '审核中心',
      '行程浏览',
      '日志管理',
      '定时任务'
    ])

    const logTab = wrapper.findAll('.tab').find((item) => item.text() === '日志管理')
    await logTab?.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.sub').map((item) => item.text())).toEqual([
      '概览统计',
      '操作日志',
      '登录日志',
      '运行日志',
      '错误日志',
      '安全审计'
    ])
    expect(mockedFetchLogOverview).toHaveBeenCalledTimes(1)
    expect(mockedFetchAdminAuditLogs).not.toHaveBeenCalled()
  })

  it('日志管理里切到登录日志才去拉安全事件', async () => {
    const wrapper = mountConsole()
    await flushPromises()

    await wrapper
      .findAll('.tab')
      .find((item) => item.text() === '日志管理')
      ?.trigger('click')
    await flushPromises()

    const loginSub = wrapper.findAll('.sub').find((item) => item.text() === '登录日志')
    await loginSub?.trigger('click')
    await flushPromises()

    expect(mockedFetchLoginLogs).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('没有登录事件')
  })

  it('概览卡片可跳到对应子页', async () => {
    const wrapper = mountConsole()
    await flushPromises()
    await wrapper
      .findAll('.tab')
      .find((item) => item.text() === '日志管理')
      ?.trigger('click')
    await flushPromises()

    const cards = wrapper.findAll('.card')
    expect(cards.length).toBe(4)
    await cards[1].trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.sub--on').map((item) => item.text())).toEqual(['登录日志'])
    expect(mockedFetchLoginLogs).toHaveBeenCalledTimes(1)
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
