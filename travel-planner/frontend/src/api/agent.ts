import axios from 'axios'

import { http } from '@/api/http'
import type { AgentReplayView, AgentTraceView } from '@/api/schema'

/** 后端统一响应信封。 */
interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
}

interface ApiErrorBody {
  code?: number
  message?: string
}

/** 按行程查智能体轨迹（该行程历次 run 的全部 Agent 记录）。 */
export async function fetchTripTraces(tripId: string): Promise<AgentTraceView[]> {
  return unwrap(
    http.get<ApiEnvelope<AgentTraceView[]>>(`/v1/agent/trips/${encodeURIComponent(tripId)}/traces`),
    '查询轨迹失败'
  )
}

/** 按 runId 查一次运行的全部轨迹（调试台直接粘贴 runId 或从运行日志跳入）。 */
export async function fetchRunTraces(runId: string): Promise<AgentTraceView[]> {
  return unwrap(
    http.get<ApiEnvelope<AgentTraceView[]>>(`/v1/agent/runs/${encodeURIComponent(runId)}/traces`),
    '按 runId 查询轨迹失败'
  )
}

/** 回放一条轨迹：该条记录本身 + 它所在 run 的完整时间线。 */
export async function fetchTraceReplay(traceId: number): Promise<AgentReplayView> {
  return unwrap(
    http.get<ApiEnvelope<AgentReplayView>>(`/v1/agent/replay/${traceId}`),
    '回放轨迹失败'
  )
}

/**
 * 拆信封：code 非 0 当业务错误抛出，HTTP 错误取后端 message。
 *
 * @param request axios 请求
 * @param fallback 兜底文案
 */
async function unwrap<T>(request: Promise<{ data: ApiEnvelope<T> }>, fallback: string): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    if (axios.isAxiosError<ApiErrorBody>(error)) {
      throw new Error(error.response?.data?.message ?? fallback)
    }
    throw error instanceof Error ? error : new Error(fallback)
  }
}
