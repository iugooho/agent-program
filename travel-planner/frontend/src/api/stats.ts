import axios from 'axios'

import { http } from '@/api/http'
import type {
  Aggregate,
  ApiResponseAggregate,
  ApiResponseListRankItem,
  ApiResponseListStepPerf,
  ApiResponseOverview,
  ApiResponseTrend,
  Overview,
  RankItem,
  StepPerf,
  Trend,
  TrendPoint
} from '@/api/schema'

// 契约里的字段都是可选的（springdoc 没标 required），但后端实际一定会返回，
// 这里用 Required 收紧一次，页面里就不用每个字段都写 ?? 兜底。
export type StatsOverview = Required<Omit<Overview, 'topCities'>> & { topCities: RankItem[] }
export type StatsRankItem = Required<RankItem>
export type StatsTrendPoint = Required<TrendPoint>
export type StatsStepPerf = Required<StepPerf>
export type StatsTrend = Required<Omit<Trend, 'points'>> & { points: StatsTrendPoint[] }
export type StatsAggregate = Required<Aggregate>

/** 统计接口失败。 */
export class StatsApiError extends Error {
  constructor(
    readonly status: number,
    message: string
  ) {
    super(message)
    this.name = 'StatsApiError'
  }
}

/** 读取大屏总览。 */
export async function fetchStatsOverview(): Promise<StatsOverview> {
  try {
    const response = await http.get<ApiResponseOverview>('/v1/admin/stats/overview')
    if (response.data.code !== 0) {
      throw new StatsApiError(response.status, response.data.message ?? '大屏总览加载失败')
    }
    return requireData<StatsOverview>(response.data.data, response.status, '大屏总览加载失败')
  } catch (error: unknown) {
    throw readableError(error, '大屏总览加载失败')
  }
}

/** 读取近 N 天趋势。 */
export async function fetchStatsTrend(days = 7): Promise<StatsTrend> {
  try {
    const response = await http.get<ApiResponseTrend>('/v1/admin/stats/trend', {
      params: { days }
    })
    if (response.data.code !== 0) {
      throw new StatsApiError(response.status, response.data.message ?? '趋势数据加载失败')
    }
    return requireData<StatsTrend>(response.data.data, response.status, '趋势数据加载失败')
  } catch (error: unknown) {
    throw readableError(error, '趋势数据加载失败')
  }
}

/** 读取榜单，dim 取 CITY 或 EXPORT_TYPE。 */
export async function fetchStatsTop(dim = 'CITY', limit = 10): Promise<StatsRankItem[]> {
  try {
    const response = await http.get<ApiResponseListRankItem>('/v1/admin/stats/top', {
      params: { dim, limit }
    })
    if (response.data.code !== 0) {
      throw new StatsApiError(response.status, response.data.message ?? '榜单加载失败')
    }
    return requireData<StatsRankItem[]>(response.data.data, response.status, '榜单加载失败')
  } catch (error: unknown) {
    throw readableError(error, '榜单加载失败')
  }
}

/** 读取智能体环节耗时。 */
export async function fetchAgentPerf(limit = 10): Promise<StatsStepPerf[]> {
  try {
    const response = await http.get<ApiResponseListStepPerf>('/v1/admin/stats/agent-perf', {
      params: { limit }
    })
    if (response.data.code !== 0) {
      throw new StatsApiError(response.status, response.data.message ?? '环节耗时加载失败')
    }
    return requireData<StatsStepPerf[]>(response.data.data, response.status, '环节耗时加载失败')
  } catch (error: unknown) {
    throw readableError(error, '环节耗时加载失败')
  }
}

/** 手动触发某天的聚合，答辩前补数用。 */
export async function triggerStatsAggregate(date?: string): Promise<StatsAggregate> {
  const params: { date?: string } = date ? { date } : {}
  try {
    const response = await http.post<ApiResponseAggregate>('/v1/admin/stats/aggregate', null, {
      params
    })
    if (response.data.code !== 0) {
      throw new StatsApiError(response.status, response.data.message ?? '统计聚合失败')
    }
    return requireData<StatsAggregate>(response.data.data, response.status, '统计聚合失败')
  } catch (error: unknown) {
    throw readableError(error, '统计聚合失败')
  }
}

function requireData<TOut>(data: unknown, status: number, fallback: string): TOut {
  if (!data) {
    throw new StatsApiError(status, fallback)
  }
  return data as TOut
}

function readableError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new StatsApiError(error.response?.status ?? 0, error.response?.data?.message ?? fallback)
  }
  return error instanceof Error ? error : new Error(fallback)
}
