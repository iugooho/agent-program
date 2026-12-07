/**
 * 智能体侧的运行事件与成稿结构。
 *
 * 事件的字段名直接用 Python 的 snake_case，不做驼峰转换：
 * 这两份结构由 agent_core 定义，中间只经过 Java 原样转发，
 * 前端再改名就变成三套叫法，对日志时必然对不上。
 */

/** 事件类型，与 agent_core/events.py 的 EVENT_TYPES 一一对应。 */
export type RunEventType =
  | 'run.start'
  | 'agent.plan'
  | 'agent.dispatch'
  | 'agent.result'
  | 'step.start'
  | 'step.end'
  | 'tool.call'
  | 'tool.result'
  | 'clarify'
  | 'itinerary'
  | 'answer'
  | 'error'
  | 'run.end'
  | 'heartbeat'

/** 事件信封：信封字段固定，载荷随类型变化，所以用宽松索引签名。 */
export interface RunEvent {
  run_id: string
  type: RunEventType | string
  seq: number
  ts: number
  [key: string]: unknown
}

/** 追问问题：field 是状态里的字段名，question 是可直接展示的中文问句。 */
export interface ClarifyQuestion {
  field: string
  question: string
  /** 输入框占位示例，例如"例如 2" */
  hint?: string
  /** true 表示有默认值，留空按默认继续 */
  optional?: boolean
}

/** 时间线上的一条：一个 agent 的一轮执行。 */
export interface TimelineStep {
  key: string
  agent: string
  title: string
  round: number
  state: 'running' | 'done' | 'failed'
  ms?: number
  detail?: string
}

/** 行程里的一天。 */
export interface ItineraryDay {
  day?: number
  /** 这一天的日期，重排时原样带回 */
  date?: string
  label?: string
  /** 这天在哪个城市：多城连线时一天只属于一座城 */
  city?: string
  segments?: ItinerarySegment[]
  distance_km?: number
  cost?: number
  weather?: Record<string, unknown>
}

/** 一天里的一个安排：交通 / 景点 / 餐饮 / 住宿 / 待办。 */
export interface ItinerarySegment {
  type?: string
  type_label?: string
  name?: string
  start?: string
  /** 与 start 成对的结束时刻；自由活动这类没有固定时长时为空 */
  end?: string
  /** 上午 / 下午 / 晚上 */
  slot?: string
  duration_min?: number
  cost?: number
  note?: string
  address?: string
  open_time?: string
  /** 从上一个点到这里怎么走，来自真实路径查询 */
  transfer?: {
    mode?: string
    distance_m?: number
    duration_min?: number
    lines?: string[]
    road?: string
    source?: string
  } | null
  /** 坐标：手动改稿后要原样提交回去重排，没有它算不出点间通行 */
  lat?: number
  lng?: number
  /** 门票估算区间，手动新增的景点也按类型补一个 */
  ticket_low?: number
  ticket_high?: number
  ticket_basis?: string
  poi_id?: string
  /** 高德返回的电话，详情卡片直接展示 */
  tel?: string
}

/** 住宿候选：换酒店从这几家里挑，不需要重新取数。 */
export interface HotelOption {
  name: string
  /** 多城连线时标出这家在哪个城市 */
  city?: string
  area?: string
  price?: number
  rating?: number
  tags?: string[]
  /** 到主景区的直线距离，推荐理由里会写出来 */
  distance_km?: number
  /** 排序依据的可读版：离景区多远、在不在住宿预算内、命中了哪个偏好 */
  highlights?: string[]
  /** sample 表示示例价，不是实时报价 */
  price_source?: string
  /** 空房数据源拿不到，固定 unknown */
  vacancy?: string
}

/** 成稿结构，由 agent_core/adapter.py 从多智能体草稿映射而来。 */
export interface Itinerary {
  title?: string
  destination?: string
  days_count?: number
  people?: number
  budget?: number
  estimated_total?: number
  currency?: string
  days?: ItineraryDay[]
  budget_breakdown?: Record<string, number>
  narrative?: string
  tips?: string[]
  issues?: unknown[]
  degraded_agents?: string[]
  origin_note?: string
  data_notes?: string[]
  packing?: string[]
  booking_checklist?: string[]
  emergency?: Record<string, unknown>
  transport_options?: TransportOption[]
  return_options?: TransportOption[]
  /** 整条链的交通段：出发地→城1→…→城N→出发地，多城时按段展示 */
  legs?: TransportLeg[]
  /** 按顺序的城市列表，用来画"成都 → 重庆 → 贵阳" */
  route_cities?: string[]
  /** 住宿候选与当前选择，编辑面板换酒店用 */
  hotel_options?: HotelOption[]
  selected_hotel?: string
  /** 住宿口径：几间几晚、房价是否示例、空房要不要自己确认 */
  hotel_note?: string
  sources?: Array<Record<string, unknown>>
}

/** 去程/返程班次，两个列表结构一致。 */ export interface TransportOption {
  mode?: string
  no: string
  from_station: string
  to_station: string
  depart: string
  arrive: string
  duration_h: number
  price: number
  seat: string
  source: string
}

/** 一段交通：从哪到哪、哪天走、首选班次与全部候选。 */
export interface TransportLeg {
  from: string
  to: string
  /** outbound 去程 / between 城际 / return 返程 */
  role?: string
  date?: string
  options?: Array<Record<string, unknown>>
  /** 按出发时段挑出的首选班次；没查到班次时是空对象 */
  picked?: Partial<TransportOption>
}

/** 页面阶段。clarify 是"图停住了、等用户补参"，与 failed 必须分开展示。 */
export type PlannerPhase = 'idle' | 'running' | 'clarify' | 'completed' | 'failed' | 'cancelled'

/** agent 名称到中文标题的映射，时间线与日志共用。 */
export const AGENT_TITLES: Record<string, string> = {
  supervisor: '主管 Agent',
  // v2 引擎（agent_core）的节点名，与旧节点并存，切回去也不用改前端
  intake: '需求解析',
  planner: '行程编排',
  critic: '质检复核',
  finalize: '锦囊出稿',
  requirement: '需求解析',
  attraction: '景点 Agent',
  transport: '交通 Agent',
  hotel: '住宿 Agent',
  food: '餐饮 Agent',
  weather: '天气 Agent',
  join: '汇总',
  route: '排期',
  risk: '风险复核',
  writer: '成稿',
  validate: '终校验',
  clarify: '缺参追问',
  clarify_ask: '缺参追问',
  clarify_wait: '等待补充',
  research: '并行取数',
  qa: '问答',
  adjust: '局部调整',
  abort: '中止',
  runner: '运行器'
}

/** 取中文标题，未知 agent 直接回原名，别显示成 undefined。 */
export function agentTitle(agent: string): string {
  return AGENT_TITLES[agent] ?? agent
}
