import axios from 'axios'

import { http } from '@/api/http'
import type {
  AgentItineraryResponse,
  AgentRunAcceptedResponse,
  AgentRunStatusResponse,
  Answer
} from '@/api/schema'

import type { Itinerary } from './types'

/**
 * 行程生成的接口封装。
 *
 * 后端统一返回 { code, message, data }，业务失败也会是 2xx 吗？不是——GlobalExceptionHandler
 * 会把业务码写进 HTTP 状态（4xx/5xx），所以 axios 会 reject，错误信息要从响应体里取 code。
 */

/** 22xx / 10xx 业务码到中文的映射，和 docs/error-codes.md 保持一致。 */
const ERROR_MESSAGES: Record<number, string> = {
  1000: '参数不合法，请检查输入内容。',
  1001: '配置内容不能为空。',
  1002: '资源不存在，run 可能已被清理。',
  2200: '模型服务暂时不可用，请稍后重试。',
  2201: '模型输出不合法，已被校验拦截，请调整需求后重试。',
  2202: '外部数据源全部降级，暂时拿不到景点/交通等信息。',
  2203: '生成超时，建议缩小范围或减少天数后重试。',
  2204: '追问轮次已用尽，仍缺少关键信息。',
  2205: '该行程正在生成中，请等当前任务结束。',
  2206: '智能体服务不可达，请确认 agent-service 已启动。'
}

/** 把任意异常翻译成一句能直接展示的话，页面不再自己猜。 */
export function describeError(error: unknown): string {
  if (axios.isAxiosError(error)) {
    const body = error.response?.data as { code?: number; message?: string } | undefined
    if (body?.code !== undefined && ERROR_MESSAGES[body.code]) {
      return ERROR_MESSAGES[body.code]
    }
    if (error.response?.status === 401) {
      return '未登录或登录已失效，请先登录。'
    }
    if (body?.message) {
      return body.message
    }
    if (error.code === 'ECONNABORTED') {
      return '请求超时，请重试。'
    }
    if (!error.response) {
      return '连不上后端（8080），请确认服务已启动、且 /api 代理可达。'
    }
  }
  return error instanceof Error ? error.message : '未知错误'
}

/** 触发生成，返回 runId。tripId 由页面生成，后端拿它做"同一行程只允许一个 run"。 */
export async function generateTrip(
  tripId: string,
  query: string,
  conversationId?: string
): Promise<AgentRunAcceptedResponse> {
  const response = await http.post<{ data: AgentRunAcceptedResponse }>(
    `/v1/trips/${tripId}/generate`,
    { query, conversationId }
  )
  return response.data.data
}

/** 补参续跑：把追问面板里填的字段回灌。 */
export async function resumeRun(
  tripId: string,
  runId: string,
  answers: Answer[]
): Promise<AgentRunAcceptedResponse> {
  const response = await http.post<{ data: AgentRunAcceptedResponse }>(
    `/v1/trips/${tripId}/runs/${runId}/resume`,
    { answers }
  )
  return response.data.data
}

/** 取消一个 run。 */
export async function cancelRun(tripId: string, runId: string): Promise<AgentRunAcceptedResponse> {
  const response = await http.post<{ data: AgentRunAcceptedResponse }>(
    `/v1/trips/${tripId}/runs/${runId}/cancel`
  )
  return response.data.data
}

/** 状态兜底：SSE 断线且重连失败时轮询。 */
export async function fetchRunStatus(
  tripId: string,
  runId: string
): Promise<AgentRunStatusResponse> {
  const response = await http.get<{ data: AgentRunStatusResponse }>(
    `/v1/trips/${tripId}/runs/${runId}`
  )
  return response.data.data
}

/** 取成稿。itinerary 可能为 null（还在跑或已失败），由页面按 status 决定展示什么。 */ export async function fetchItinerary(
  tripId: string,
  runId: string
): Promise<{ status: string; itinerary: Itinerary | null; error: string }> {
  const response = await http.get<{ data: AgentItineraryResponse }>(
    `/v1/trips/${tripId}/runs/${runId}/itinerary`
  )
  const data = response.data.data
  return {
    status: data.status ?? '',
    itinerary: (data.itinerary as Itinerary | null) ?? null,
    error: data.error ?? ''
  }
}

/** 手动改稿后重排：增删景点、调序、换酒店都走这里，时间与费用由 agent 重算。 */
export async function reworkItinerary(
  tripIdValue: string,
  runIdValue: string,
  days: EditDay[],
  hotel?: { name: string; price: number } | null
): Promise<Itinerary | null> {
  const response = await http.put<{ data: AgentItineraryResponse }>(
    `/v1/trips/${tripIdValue}/runs/${runIdValue}/itinerary`,
    { days, hotel: hotel ?? null }
  )
  return (response.data.data.itinerary as Itinerary | null) ?? null
}

/** 提交给 agent 重排的一天：条目只带"是什么、待多久、在哪、多少钱"。 */ export interface EditItem {
  name: string
  kind: string
  cost: number
  duration_min: number
  lat: number
  lng: number
  address: string
  open_time: string
  note?: string
  ticket_low?: number
  ticket_high?: number
  ticket_basis?: string
}

/** 一天改完之后的形状，date/theme 原样带回去，别让重排把日期弄丢。 */
export interface EditDay {
  day?: number
  date?: string
  theme?: string
  items: EditItem[]
}

/** 规划会话在左侧列表里的一条。 */
export interface PlanningSession {
  conversationId: number
  threadId: string
  tripId: string
  title: string
  latestRunId: string | null
  messageCount: number
  lastMessagePreview: string
  lastMessageTime: string | null
}

/** 会话里的一条历史消息。 */
export interface PlanningHistoryMessage {
  id: number
  role: string
  content: string
  status: string
  createTime: string
}

/** 会话历史：打开旧对话时恢复整屏所需的最小集合。 */
export interface PlanningHistory {
  conversationId: number
  tripId: string
  latestRunId: string | null
  messages: PlanningHistoryMessage[]
}

/** 拉规划会话列表（最近活跃在前）。 */
export async function fetchPlanningSessions(page = 1, size = 30): Promise<PlanningSession[]> {
  const response = await http.get<{ data: PlanningSession[] }>('/v1/trips/planning-sessions', {
    params: { page, size }
  })
  return response.data.data ?? []
}

/** 按行程取会话历史；没有会话时 conversationId 为 0、messages 为空。 */
export async function fetchPlanningHistory(tripId: string): Promise<PlanningHistory> {
  const response = await http.get<{ data: PlanningHistory }>(`/v1/trips/${tripId}/history`)
  return response.data.data
}

/** 删除一个规划会话。 */
export async function deletePlanningHistory(tripId: string): Promise<void> {
  await http.delete(`/v1/trips/${tripId}/history`)
}

/** 这次 run 命中的知识库节点：重开历史会话时右栏靠它恢复。 */
export interface RunKnowledgeHit {
  key: string
  name: string
  type: string
  city: string
  summary: string
  via: string
  /** 节点坐标，老 run 可能没有 */
  lat?: number | null
  lng?: number | null
}

export interface RunKnowledge {
  calls: number
  available: boolean | null
  hits: RunKnowledgeHit[]
}

/**
 * 按 runId 取知识库命中。
 *
 * 命中原本只活在事件流里，run 结束或服务重启就没了；重开旧会话时右栏靠这一份恢复，
 * 拿不到（老 run 没存）就当没有，不报错。
 */
export async function fetchRunKnowledge(tripId: string, runId: string): Promise<RunKnowledge> {
  const response = await http.get<{
    data: { calls?: number; available?: boolean | null; hits?: RunKnowledgeHit[] }
  }>(`/v1/trips/${tripId}/runs/${runId}/knowledge`)
  const data = response.data.data ?? {}
  return {
    calls: data.calls ?? 0,
    available: data.available ?? null,
    hits: (data.hits ?? []).map((hit) => ({ ...hit, via: hit.via || '节点检索' }))
  }
}

/** 高德 POI 详情：点图上的圆点时补实景图、评分、营业时间、电话。 */
export interface PoiDetail {
  poiId: string
  name?: string
  type?: string
  address?: string
  tel?: string
  rating?: string
  cost?: string
  openTime?: string
  photos: string[]
}

export async function fetchPoiDetail(poiId: string): Promise<PoiDetail> {
  const response = await http.get<{ data?: PoiDetail } & PoiDetail>('/v1/map/poi', {
    params: { poiId }
  })
  const data = response.data.data ?? response.data
  return { ...data, photos: data.photos ?? [] }
}
