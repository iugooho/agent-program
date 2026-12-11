import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { RunEventHandlers } from '../events'

// 组件只通过这两个模块接触外部：接口与事件流。测试里全部替掉，
// 就能直接"手工喂事件"来验证对话状态机，不用起后端。
vi.mock('../api', () => ({
  generateTrip: vi.fn(),
  resumeRun: vi.fn(),
  cancelRun: vi.fn(),
  fetchItinerary: vi.fn(),
  fetchPlanningSessions: vi.fn(),
  fetchPlanningHistory: vi.fn(),
  fetchRunKnowledge: vi.fn(),
  reworkItinerary: vi.fn(),
  describeError: vi.fn((error: unknown) => String(error))
}))

vi.mock('../events', () => ({
  openRunEvents: vi.fn()
}))

const routeState = vi.hoisted(() => ({
  query: {} as Record<string, unknown>
}))
const routerReplaceMock = vi.fn()

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: routeState.query }),
  useRouter: () => ({ replace: routerReplaceMock })
}))

import {
  fetchItinerary,
  fetchPlanningHistory,
  fetchPlanningSessions,
  fetchRunKnowledge,
  generateTrip,
  resumeRun
} from '../api'
import { openRunEvents } from '../events'
import PlannerView from '../views/PlannerView.vue'

const accepted = { runId: 'run-1', tripId: 'trip-1', status: 'running' }
const QUERY = '从成都去西安玩4天，两个人，预算5000'

function handlersOfFirstSubscribe(): RunEventHandlers {
  const calls = vi.mocked(openRunEvents).mock.calls
  return calls[calls.length - 1][2]
}

async function sendMessage(wrapper: ReturnType<typeof mount>, text = QUERY) {
  vi.mocked(generateTrip).mockResolvedValue(accepted as never)
  vi.mocked(openRunEvents).mockReturnValue({ close: vi.fn() })

  await wrapper.get('#planner-input').setValue(text)
  await wrapper.get('button.send').trigger('click')
  await flushPromises()
}

describe('PlannerView（对话框）', () => {
  beforeEach(() => {
    routeState.query = {}
    routerReplaceMock.mockReset()
    vi.mocked(generateTrip).mockReset()
    vi.mocked(resumeRun).mockReset()
    vi.mocked(fetchItinerary).mockReset()
    vi.mocked(fetchPlanningSessions).mockReset().mockResolvedValue([])
    vi.mocked(fetchPlanningHistory).mockReset()
    vi.mocked(fetchRunKnowledge).mockReset()
    vi.mocked(openRunEvents).mockReset()
  })

  it('首次进入给一条欢迎消息，并展示示例', () => {
    const wrapper = mount(PlannerView)

    expect(wrapper.text()).toContain('我是小风')
    expect(wrapper.text()).toContain('从成都去西安玩4天')
    expect(wrapper.findAll('.msg')).toHaveLength(1)
  })

  it('发送后把用户消息上屏，调用生成接口并订阅事件流', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    const text = wrapper.text()
    expect(text).toContain(QUERY)
    expect(text).not.toContain('收到，我先理解一下你的意思。')
    expect(generateTrip).toHaveBeenCalledTimes(1)

    const [tripId, query] = vi.mocked(generateTrip).mock.calls[0]
    expect(tripId).toMatch(/^trip-\d{8}-/)
    expect(query).toBe(QUERY)
    expect(openRunEvents).toHaveBeenCalledWith(
      tripId,
      'run-1',
      expect.objectContaining({ onEvent: expect.any(Function) }),
      0
    )
    expect(wrapper.find('[data-testid="progress"]').exists()).toBe(true)
  })

  it('从景点「想去」进入时，在新会话自动发送对应地点', async () => {
    routeState.query = { prompt: '我想去千岛湖', autoSend: '1' }
    vi.mocked(generateTrip).mockResolvedValue(accepted as never)
    vi.mocked(openRunEvents).mockReturnValue({ close: vi.fn() })

    const wrapper = mount(PlannerView)
    await flushPromises()

    expect(wrapper.text()).toContain('我想去千岛湖')
    expect(generateTrip).toHaveBeenCalledTimes(1)
    expect(vi.mocked(generateTrip).mock.calls[0][1]).toBe('我想去千岛湖')
    expect(routerReplaceMock).toHaveBeenCalledWith({ query: {} })
  })

  it('从我的行程进入时按 tripId 和 threadId 恢复历史成稿', async () => {
    routeState.query = { tripId: 'trip-1', threadId: 'thread-1' }
    vi.mocked(fetchPlanningSessions).mockResolvedValue([
      {
        conversationId: 1,
        threadId: 'thread-1',
        tripId: 'trip-1',
        title: '成都 4 日游',
        latestRunId: 'run-1',
        messageCount: 2,
        lastMessagePreview: '去成都',
        lastMessageTime: '2026-12-10T10:00:00'
      } as never
    ])
    vi.mocked(fetchPlanningHistory).mockResolvedValue({
      conversationId: 1,
      tripId: 'trip-1',
      latestRunId: 'run-1',
      messages: []
    })
    vi.mocked(fetchRunKnowledge).mockResolvedValue({
      calls: 0,
      available: false,
      hits: []
    })
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      itinerary: { title: '成都 4 日轻松游', days: [] },
      error: ''
    })

    const wrapper = mount(PlannerView)
    await flushPromises()

    expect(fetchPlanningHistory).toHaveBeenCalledWith('trip-1')
    expect(wrapper.text()).toContain('成都 4 日轻松游')
  })

  it('step.start + agent.result 在进度气泡里生成耗时条目', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    const handlers = handlersOfFirstSubscribe()
    handlers.onEvent({
      run_id: 'run-1',
      type: 'step.start',
      seq: 1,
      ts: 1,
      agent: 'attraction',
      round: 2
    })
    handlers.onEvent({
      run_id: 'run-1',
      type: 'agent.result',
      seq: 2,
      ts: 2,
      agent: 'attraction',
      round: 2,
      ms: 120,
      digest: 'e1a3d4bd7566ce42',
      degraded: true
    })
    await wrapper.vm.$nextTick()

    const progress = wrapper.get('[data-testid="progress"]').text()
    expect(progress).toContain('景点 Agent')
    expect(progress).toContain('120 ms')
    expect(progress).toContain('降级完成')
    // digest 是哈希，不该出现在界面上
    expect(progress).not.toContain('e1a3d4bd7566ce42')
  })

  it('clarify 事件在对话里追问，答完回灌并接着跑', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    vi.mocked(resumeRun).mockResolvedValue(accepted as never)

    const handlers = handlersOfFirstSubscribe()
    handlers.onEvent({
      run_id: 'run-1',
      type: 'clarify',
      seq: 3,
      ts: 3,
      round: 1,
      questions: [{ field: 'days', question: '计划玩几天？' }]
    })
    handlers.onEvent({ run_id: 'run-1', type: 'run.end', status: 'clarify', seq: 4, ts: 4 })
    await wrapper.vm.$nextTick()

    expect(wrapper.text()).toContain('还差 1 项信息')
    expect(wrapper.text()).toContain('计划玩几天？')
    // 追问期间输入框锁住，避免用户在聊天框里答了却没进状态
    expect(wrapper.get('#planner-input').attributes('disabled')).toBeDefined()

    await wrapper.get('#answer-days').setValue('4')
    await wrapper.get('[data-testid="clarify-submit"]').trigger('click')
    await flushPromises()

    expect(resumeRun).toHaveBeenCalledWith(expect.any(String), 'run-1', [
      { field: 'days', value: '4' }
    ])
    expect(wrapper.text()).toContain('补充：计划玩几天？→ 4')
    expect(wrapper.text()).toContain('我按你补充的信息继续跑')
  })

  it('提交后再收到同一张追问表的回放，不再摆一遍', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    vi.mocked(resumeRun).mockResolvedValue(accepted as never)

    const handlers = handlersOfFirstSubscribe()
    const board = [
      { field: 'days', question: '玩几天？' },
      { field: 'people', question: '几个人一起去？' }
    ]
    handlers.onEvent({
      run_id: 'run-1',
      type: 'clarify',
      seq: 3,
      ts: 3,
      round: 1,
      questions: board
    })
    handlers.onEvent({ run_id: 'run-1', type: 'run.end', status: 'clarify', seq: 4, ts: 4 })
    await wrapper.vm.$nextTick()

    await wrapper.get('#answer-days').setValue('3')
    await wrapper.get('#answer-people').setValue('2')
    await wrapper.get('[data-testid="clarify-submit"]').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('[data-testid="clarify"]')).toHaveLength(0)

    // 续跑后前端重订阅，服务端从 seq=0 回放，同一张表会再来一次
    handlers.onEvent({
      run_id: 'run-1',
      type: 'clarify',
      seq: 5,
      ts: 5,
      round: 1,
      questions: board
    })
    await wrapper.vm.$nextTick()

    expect(wrapper.findAll('[data-testid="clarify"]')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('还差 2 项信息')
  })

  it('run.end 为 completed 时拉成稿，行程卡出现在对话里', async () => {
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      error: '',
      itinerary: {
        title: '西安 4 日',
        days_count: 1,
        people: 2,
        estimated_total: 4200,
        budget: 5000,
        budget_breakdown: { 住宿: 1600, 门票: 600 },
        days: [
          {
            day: 1,
            label: 'D1',
            cost: 800,
            segments: [
              {
                type: 'attraction',
                name: '兵马俑',
                start: '09:00',
                cost: 120,
                note: '建议提前买票'
              }
            ]
          }
        ],
        tips: ['带好身份证']
      } as never
    })

    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    const handlers = handlersOfFirstSubscribe()
    handlers.onEvent({ run_id: 'run-1', type: 'run.end', status: 'completed', seq: 9, ts: 9 })
    await flushPromises()

    expect(fetchItinerary).toHaveBeenCalledTimes(1)
    const card = wrapper.get('[data-testid="itinerary"]').text()
    expect(card).toContain('西安 4 日')
    expect(card).toContain('兵马俑')
    expect(card).toContain('带好身份证')
    expect(card).toContain('费用拆分')
    // label 是 "D1" 时不应出现 "D1 D1"
    expect(card).not.toContain('D1 D1')
  })

  it('成稿里的去程交通与数据说明如实展示', async () => {
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      error: '',
      itinerary: {
        title: '成都 → 西安 3 天行程',
        days_count: 1,
        people: 1,
        estimated_total: 1157,
        budget: 2500,
        budget_breakdown: { 交通: 570 },
        days: [
          {
            day: 1,
            label: '抵达与市区',
            cost: 155,
            segments: [{ type: 'attraction', name: '西安钟楼', start: '09:00', cost: 0, note: '' }]
          }
        ],
        tips: [],
        data_notes: ['高铁：车次、时刻与二等座票价来自 12306 车次数据，余票请以 12306 为准'],
        transport_options: [
          {
            mode: '高铁',
            no: 'D1998',
            from_station: '成都东',
            to_station: '西安北',
            depart: '06:09',
            arrive: '09:31',
            duration_h: 3.37,
            price: 285,
            seat: '二等座',
            source: 'train'
          },
          {
            mode: '飞机',
            no: 'MF4649',
            from_station: '天府',
            to_station: '咸阳',
            depart: '07:55',
            arrive: '09:30',
            duration_h: 1.58,
            price: 330,
            seat: '经济舱',
            source: 'flight'
          }
        ]
      } as never
    })

    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    handlersOfFirstSubscribe().onEvent({
      run_id: 'run-1',
      type: 'run.end',
      status: 'completed',
      seq: 9,
      ts: 9
    })
    await flushPromises()

    const card = wrapper.get('[data-testid="itinerary"]').text()
    expect(card).toContain('去程交通')
    expect(card).toContain('D1998')
    expect(card).toContain('成都东')
    expect(card).toContain('西安北')
    expect(card).toContain('¥285')
    expect(card).toContain('MF4649')
    expect(card).toContain('经济舱')
    expect(card).toContain('数据说明')
    expect(card).toContain('12306')
  })

  it('闲聊时 answer 事件直接回复，收尾后不显示进度卡、也不拉成稿', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper, '你好')

    const handlers = handlersOfFirstSubscribe()
    handlers.onEvent({
      run_id: 'run-1',
      type: 'answer',
      seq: 2,
      ts: 2,
      agent: 'qa',
      answer: '你好，我是小风，旅行规划平台的小助手。',
      text: '你好，我是小风，旅行规划平台的小助手。'
    })
    handlers.onEvent({ run_id: 'run-1', type: 'run.end', status: 'answered', seq: 3, ts: 3 })
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('你好，我是小风，旅行规划平台的小助手。')
    expect(text).toContain('已完成')
    expect(wrapper.find('[data-testid="progress"]').exists()).toBe(false)
    expect(fetchItinerary).not.toHaveBeenCalled()
    // 同一句话只出现一次，run.end 不再补一遍
    expect(text.split('你好，我是小风，旅行规划平台的小助手。')).toHaveLength(2)
  })

  it('error 事件以错误气泡的形式回复', async () => {
    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)

    const handlers = handlersOfFirstSubscribe()
    handlers.onEvent({
      run_id: 'run-1',
      type: 'run.end',
      status: 'failed',
      error: '终校验未通过：行程为空',
      seq: 5,
      ts: 5
    })
    await wrapper.vm.$nextTick()

    expect(wrapper.text()).toContain('生成失败')
    expect(wrapper.text()).toContain('终校验未通过：行程为空')
  })

  it('多城连线按段展示交通，去程/返程两块不再重复出现', async () => {
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      error: '',
      itinerary: {
        title: '成都 → 重庆 → 贵阳 4 天行程',
        days_count: 4,
        people: 2,
        estimated_total: 3466,
        budget_breakdown: { 交通: 1076 },
        route_cities: ['重庆', '贵阳'],
        days: [
          { day: 1, city: '重庆', label: '重庆 · 抵达', cost: 244, segments: [] },
          { day: 2, city: '重庆', label: '重庆 · 人文', cost: 300, segments: [] },
          { day: 3, city: '贵阳', label: '贵阳 · 自然', cost: 240, segments: [] },
          { day: 4, city: '贵阳', label: '贵阳 · 收尾', cost: 100, segments: [] }
        ],
        transport_options: [],
        return_options: [],
        legs: [
          {
            from: '成都',
            to: '重庆',
            role: 'outbound',
            date: '2026-12-05',
            options: [{ mode: '高铁' }],
            picked: {
              mode: '高铁',
              no: 'D967',
              depart: '08:52',
              arrive: '10:22',
              price: 121,
              seat: '二等座'
            }
          },
          {
            from: '重庆',
            to: '贵阳',
            role: 'between',
            date: '2026-12-07',
            options: [],
            picked: {
              mode: '高铁',
              no: 'G1755',
              depart: '08:59',
              arrive: '11:34',
              price: 138,
              seat: '二等座'
            }
          },
          {
            from: '贵阳',
            to: '成都',
            role: 'return',
            date: '2026-12-08',
            options: [],
            picked: {}
          }
        ]
      } as never
    })

    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)
    handlersOfFirstSubscribe().onEvent({
      run_id: 'run-1',
      type: 'run.end',
      status: 'completed',
      seq: 9,
      ts: 9
    })
    await flushPromises()

    const card = wrapper.get('[data-testid="itinerary"]').text()
    expect(card).toContain('城际与往返交通')
    expect(card).toContain('重庆 2 天 → 贵阳 2 天')
    expect(card).toContain('G1755')
    expect(card).toContain('重庆 → 贵阳')
    // 中间那段没查到班次时要如实说，不能显示成空白
    expect(card).toContain('未查到班次')
    // 多城时不再重复渲染旧的去程/返程块
    expect(card).not.toContain('去程交通')
  })

  it('住宿块按“已选 + 理由”展示候选', async () => {
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      error: '',
      itinerary: {
        title: '成都 → 西安 2 天行程',
        days_count: 1,
        people: 2,
        estimated_total: 2400,
        budget: 5000,
        days: [{ day: 1, label: '抵达', cost: 160, segments: [] }],
        selected_hotel: '泊客艺术酒店',
        hotel_note: '住宿选的是泊客艺术酒店，1 间 1 晚；房价为示例价，空房以酒店预订页为准。',
        hotel_options: [
          {
            name: '泊客艺术酒店',
            price: 350,
            rating: 4.6,
            highlights: ['离西安钟楼 0.8 公里，走过去也行', '¥350/晚，在住宿预算 ¥875 以内']
          },
          { name: '大林宾馆', price: 280, rating: 4.1, highlights: ['¥280/晚（示例价）'] }
        ]
      } as never
    })

    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)
    handlersOfFirstSubscribe().onEvent({
      run_id: 'run-1',
      type: 'run.end',
      status: 'completed',
      seq: 9,
      ts: 9
    })
    await flushPromises()

    const block = wrapper.get('.hotel-block').text()
    expect(block).toContain('已选')
    expect(block).toContain('泊客艺术酒店')
    expect(block).toContain('离西安钟楼 0.8 公里')
    expect(block).toContain('大林宾馆')
    expect(block).toContain('示例价')
  })

  it('点“编辑行程”进入编辑态，删一项后保存会调用重排接口', async () => {
    vi.mocked(fetchItinerary).mockResolvedValue({
      status: 'completed',
      error: '',
      itinerary: {
        title: '成都 → 西安 2 天行程',
        days_count: 1,
        people: 1,
        estimated_total: 1200,
        days: [
          {
            day: 1,
            label: '抵达',
            cost: 160,
            segments: [
              { type: 'attraction', name: '西安钟楼', duration_min: 120, cost: 60, start: '14:00' },
              { type: 'food', name: '回民街', duration_min: 60, cost: 100, start: '18:00' }
            ]
          }
        ]
      } as never
    })
    const { reworkItinerary } = await import('../api')
    vi.mocked(reworkItinerary).mockResolvedValue({
      title: '成都 → 西安 2 天行程（改后）',
      days_count: 1,
      estimated_total: 800,
      days: [
        {
          day: 1,
          label: '抵达',
          cost: 60,
          segments: [{ type: 'attraction', name: '西安钟楼', cost: 60 }]
        }
      ]
    } as never)

    const wrapper = mount(PlannerView)
    await sendMessage(wrapper)
    handlersOfFirstSubscribe().onEvent({
      run_id: 'run-1',
      type: 'run.end',
      status: 'completed',
      seq: 9,
      ts: 9
    })
    await flushPromises()

    const editButton = wrapper.findAll('button').find((node) => node.text() === '编辑行程')
    expect(editButton).toBeTruthy()
    await editButton!.trigger('click')

    expect(wrapper.find('.edit-days').exists()).toBe(true)
    expect(wrapper.findAll('.edit-del')).toHaveLength(2)

    await wrapper.findAll('.edit-del')[1].trigger('click')
    expect(wrapper.findAll('.edit-del')).toHaveLength(1)

    const save = wrapper.findAll('button').find((node) => node.text() === '保存并重排')
    await save!.trigger('click')
    await flushPromises()

    expect(reworkItinerary).toHaveBeenCalledTimes(1)
    const [, , days] = vi.mocked(reworkItinerary).mock.calls[0]
    expect(days[0].items).toHaveLength(1)
    expect(days[0].items[0].name).toBe('西安钟楼')
    expect(wrapper.get('[data-testid="itinerary"]').text()).toContain('改后')
  })
})
