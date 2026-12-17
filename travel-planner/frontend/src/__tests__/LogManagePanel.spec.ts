import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import { fetchRuntimeAlerts, fetchRuntimeEvents, fetchRuntimeGroups } from '@/api/adminConsole'
import {
  fetchClientErrors,
  fetchLogOverview,
  fetchLoginLogs,
  fetchSuspiciousLogins
} from '@/api/logManage'
import LogManagePanel from '@/features/admin/LogManagePanel.vue'

vi.mock('@/api/logManage', () => ({
  LOGIN_EVENT_LABELS: {
    LOGIN: '登录成功',
    LOGIN_FAILED: '登录失败',
    SECURITY_PROFILE_UPDATED: '安全资料变更'
  },
  fetchLoginLogs: vi.fn(),
  fetchClientErrors: vi.fn(),
  fetchLogOverview: vi.fn(),
  fetchSuspiciousLogins: vi.fn()
}))

vi.mock('@/api/adminConsole', () => ({
  fetchAdminAuditLogs: vi.fn(),
  fetchAdminAuditOverview: vi.fn(),
  fetchRuntimeAlerts: vi.fn(),
  fetchRuntimeEvents: vi.fn(),
  fetchRuntimeGroups: vi.fn(),
  fetchRuntimeRecentRuns: vi.fn(),
  fetchRuntimeTimeline: vi.fn()
}))

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { render: () => null } },
    { path: '/admin/agent-trace', component: { render: () => null } }
  ]
})

const mockedLoginLogs = vi.mocked(fetchLoginLogs)
const mockedClientErrors = vi.mocked(fetchClientErrors)
const mockedRuntimeEvents = vi.mocked(fetchRuntimeEvents)
const mockedOverview = vi.mocked(fetchLogOverview)
const mockedSuspicious = vi.mocked(fetchSuspiciousLogins)

const LOGIN_ROW = {
  id: 11,
  userId: 7,
  username: 'demo',
  eventType: 'LOGIN_FAILED',
  description: '密码错误',
  clientIp: '10.0.0.8',
  userAgent: 'Mozilla/5.0',
  createTime: '2026-12-16T09:12:03'
}

const ERROR_ROW = {
  id: 21,
  userId: 7,
  username: 'demo',
  kind: 'error',
  message: 'TypeError: Cannot read properties of undefined',
  source: 'http://localhost:5174/assets/index.js',
  route: '/planner',
  stack: 'at PlannerView.vue:88',
  clientTime: '2026-12-16 09:13',
  createTime: '2026-12-16T09:13:10'
}

async function mountPanel(props: Record<string, unknown> = {}) {
  const wrapper = mount(LogManagePanel, { props, global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

describe('LogManagePanel', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockedLoginLogs.mockResolvedValue({ items: [LOGIN_ROW], total: 1, page: 1, size: 20 })
    mockedClientErrors.mockResolvedValue({ items: [ERROR_ROW], total: 1, page: 1, size: 20 })
    mockedRuntimeEvents.mockResolvedValue({ items: [], total: 0, page: 1, size: 20 })
    vi.mocked(fetchRuntimeAlerts).mockResolvedValue([])
    vi.mocked(fetchRuntimeGroups).mockResolvedValue([])
    mockedOverview.mockResolvedValue({
      audit: { total: 12, today: 3, todayIssues: 1 },
      login: { total: 30, today: 4, todayIssues: 2 },
      runtime: { total: 88, today: 9, todayIssues: 0 },
      error: { total: 2, today: 0, todayIssues: 0 },
      trend: [
        { day: '2026-12-15', audit: 1, login: 2, runtime: 3, error: 0 },
        { day: '2026-12-16', audit: 4, login: 5, runtime: 6, error: 2 }
      ],
      suspiciousIps: [
        {
          clientIp: '10.0.0.8',
          failureCount: 4,
          firstTime: '2026-12-16T09:10:00',
          lastTime: '2026-12-16T09:20:00',
          accounts: 'demo'
        }
      ]
    })
    mockedSuspicious.mockResolvedValue([
      {
        clientIp: '10.0.0.8',
        failureCount: 4,
        firstTime: '2026-12-16T09:10:00',
        lastTime: '2026-12-16T09:20:00',
        accounts: 'demo'
      }
    ])
  })

  it('六个子页都在，默认落在概览且只拉概览', async () => {
    const wrapper = await mountPanel()

    expect(wrapper.findAll('.sub').map((item) => item.text())).toEqual([
      '概览统计',
      '操作日志',
      '登录日志',
      '运行日志',
      '错误日志',
      '安全审计'
    ])
    expect(mockedOverview).toHaveBeenCalledTimes(1)
    expect(mockedLoginLogs).not.toHaveBeenCalled()
    expect(mockedRuntimeEvents).not.toHaveBeenCalled()
    expect(mockedSuspicious).not.toHaveBeenCalled()
  })

  it('概览渲染四张卡片与可疑 IP，卡片能跳子页', async () => {
    const wrapper = await mountPanel()

    expect(wrapper.findAll('.card').map((item) => item.text())).toHaveLength(4)
    expect(wrapper.text()).toContain('88')
    expect(wrapper.text()).toContain('10.0.0.8')

    await wrapper.findAll('.card')[0].trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.sub--on').map((item) => item.text())).toEqual(['操作日志'])
  })

  it('安全审计按 IP 列出失败次数，点行展开明细', async () => {
    const wrapper = await mountPanel({ initialSub: 'audit' })

    expect(mockedSuspicious).toHaveBeenCalledWith(1, 3)
    expect(wrapper.text()).toContain('4')
    expect(wrapper.text()).toContain('demo')

    await wrapper.find('.row').trigger('click')
    await flushPromises()

    expect(mockedLoginLogs).toHaveBeenCalledWith(
      expect.objectContaining({ keyword: '10.0.0.8' })
    )
    expect(wrapper.text()).toContain('密码错误')
  })

  it('登录日志把事件码翻成中文并标出失败颜色', async () => {
    const wrapper = await mountPanel({ initialSub: 'login' })

    expect(wrapper.text()).toContain('登录失败')
    expect(wrapper.text()).toContain('密码错误')
    expect(wrapper.text()).toContain('10.0.0.8')
    expect(wrapper.find('.event--bad').exists()).toBe(true)
  })

  it('错误日志点行展开堆栈，并能跳到运行日志', async () => {
    const wrapper = await mountPanel({ initialSub: 'error' })

    expect(wrapper.text()).toContain('TypeError')
    expect(wrapper.find('.detail pre').exists()).toBe(false)

    await wrapper.find('.row').trigger('click')
    expect(wrapper.find('.detail pre').text()).toContain('PlannerView.vue:88')

    const jump = wrapper.findAll('button').find((item) => item.text().includes('看运行失败事件'))
    await jump?.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.sub--on').map((item) => item.text())).toEqual(['运行日志'])
    expect(mockedRuntimeEvents).toHaveBeenCalledTimes(1)
  })

  it('深链接 tab=runtime 落到运行日志子页并带上筛选', async () => {
    const wrapper = await mountPanel({
      initialSub: 'runtime',
      initialRuntime: { status: 'failed' }
    })

    expect(wrapper.findAll('.sub--on').map((item) => item.text())).toEqual(['运行日志'])
    expect(mockedRuntimeEvents).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'failed' })
    )
  })
})
