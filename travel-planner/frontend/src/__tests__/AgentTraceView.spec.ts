import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import { fetchRunTraces, fetchTraceReplay, fetchTripTraces } from '@/api/agent'
import AgentTraceView from '@/views/AgentTraceView.vue'

vi.mock('@/api/agent', () => ({
  fetchTripTraces: vi.fn(),
  fetchRunTraces: vi.fn(),
  fetchTraceReplay: vi.fn()
}))

// 最近运行列表走运行日志接口；测试里没有 runtime.log.read 权限，组件不会真正调用。
vi.mock('@/api/adminConsole', () => ({
  fetchRuntimeRecentRuns: vi.fn()
}))

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { render: () => null } },
    { path: '/admin/agent-trace', component: { render: () => null } }
  ]
})

const mockedTripTraces = vi.mocked(fetchTripTraces)
const mockedRunTraces = vi.mocked(fetchRunTraces)
const mockedReplay = vi.mocked(fetchTraceReplay)

const AGENT_ROW = {
  id: 1,
  tripId: 'trip-1',
  runId: 'run-1',
  kind: 'agent',
  agentName: 'planner',
  round: 1,
  status: 'ok',
  durationMs: 900,
  outputDigest: 'aaaa1111bbbb2222',
  outputText: '{"draft":true}',
  errorMsg: '',
  createTime: '2026-12-01T10:00:00'
}

const TOOL_ROW = {
  id: 2,
  tripId: 'trip-1',
  runId: 'run-1',
  kind: 'tool',
  agentName: 'get_city_weather',
  round: 1,
  status: 'degraded',
  durationMs: 120,
  outputDigest: 'cccc3333dddd4444',
  outputText: '{"city":"成都"} → {"degraded":true}',
  errorMsg: '高德超时，已回退估算',
  createTime: '2026-12-01T10:00:01'
}

/**
 * 输入行程 ID 并点查询，等请求落地。
 */
async function searchTrip() {
  const wrapper = mount(AgentTraceView, {
    global: { plugins: [createPinia(), router] }
  })
  await wrapper.find('input').setValue('trip-1')
  await wrapper.find('form').trigger('submit')
  await flushPromises()
  return wrapper
}

describe('AgentTraceView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockedTripTraces.mockResolvedValue([AGENT_ROW, TOOL_ROW])
    mockedRunTraces.mockResolvedValue([AGENT_ROW, TOOL_ROW])
  })

  it('节点与工具在时间线上分开标注', async () => {
    const wrapper = await searchTrip()

    expect(mockedTripTraces).toHaveBeenCalledWith('trip-1')
    const cards = wrapper.findAll('.trace-card')
    expect(cards).toHaveLength(2)
    expect(cards[0].find('.kind').text()).toBe('AGENT')
    expect(cards[0].text()).toContain('planner')
    expect(cards[1].find('.kind').text()).toBe('TOOL')
    expect(cards[1].text()).toContain('get_city_weather')
    expect(cards[1].text()).toContain('高德超时')
  })

  it('统计条单独给出工具调用次数与耗时', async () => {
    const wrapper = await searchTrip()

    const summary = wrapper.find('.summary').text()
    expect(summary).toContain('2 条轨迹')
    expect(summary).toContain('工具调用 1 次（120 ms）')
    expect(summary).toContain('异常 1 条')
  })

  it('回放工具轨迹时把入参和结果一起展示', async () => {
    mockedReplay.mockResolvedValue({
      trace: TOOL_ROW,
      timeline: [AGENT_ROW, TOOL_ROW],
      tripId: 'trip-1',
      runId: 'run-1'
    })

    const wrapper = await searchTrip()
    await wrapper.findAll('.trace-card')[1].trigger('click')
    await flushPromises()

    expect(mockedReplay).toHaveBeenCalledWith(2)
    expect(wrapper.find('.replay-head').text()).toContain('TOOL')
    expect(wrapper.find('.replay').text()).toContain('入参 → 结果')
    expect(wrapper.find('.output').text()).toContain('{"city":"成都"}')
  })
})
