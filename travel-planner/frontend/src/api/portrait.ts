import axios, { type AxiosResponse } from 'axios'

import { http } from '@/api/http'
import type { EventIngestResponse, EventView, ProfileResponse } from '@/api/schema'

interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
}

interface ApiErrorBody {
  code?: number
  message?: string
}

/** 一条待上报的行为事件。 */
export interface TrackedEvent {
  /** VIEW / CLICK / LIKE / FAVORITE / SHARE / DWELL */
  type: string
  /** ATTRACTION / HOTEL / ITINERARY / PAGE */
  targetType: string
  targetId: string
  targetName?: string
  dwellMs?: number
  clientTime?: string
}

/** 画像接口错误，保留 code 便于页面区分 401 / 429。 */
export class PortraitApiError extends Error {
  constructor(
    message: string,
    readonly code?: number,
    readonly status?: number
  ) {
    super(message)
    this.name = 'PortraitApiError'
  }
}

/** 批量上报行为事件。 */
export async function submitEvents(events: TrackedEvent[]): Promise<EventIngestResponse> {
  return unwrap(
    http.post<ApiEnvelope<EventIngestResponse>>('/v1/events', { events }),
    '埋点上报失败'
  )
}

/** 查询当前用户画像。 */
export async function fetchProfile(): Promise<ProfileResponse> {
  return unwrap(http.get<ApiEnvelope<ProfileResponse>>('/v1/users/me/profile'), '加载画像失败')
}

/** 查询最近行为事件。 */
export async function fetchRecentEvents(limit = 20): Promise<EventView[]> {
  return unwrap(
    http.get<ApiEnvelope<EventView[]>>('/v1/users/me/events', { params: { limit } }),
    '加载行为记录失败'
  )
}

async function unwrap<T>(
  request: Promise<AxiosResponse<ApiEnvelope<T>>>,
  fallback: string
): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new PortraitApiError(response.data.message, response.data.code, response.status)
    }
    return response.data.data
  } catch (error: unknown) {
    if (error instanceof PortraitApiError) {
      throw error
    }
    if (axios.isAxiosError<ApiErrorBody>(error)) {
      throw new PortraitApiError(
        error.response?.data?.message ?? fallback,
        error.response?.data?.code,
        error.response?.status
      )
    }
    throw error instanceof Error ? error : new PortraitApiError(fallback)
  }
}
