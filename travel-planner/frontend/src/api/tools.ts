import axios from 'axios'

import { http } from '@/api/http'
import type {
  ApiResponsePageResponseToolCallItemResponse,
  ApiResponseToolCallEvidenceResponse,
  ApiResponseTripSourceResponse,
  PageResponseToolCallItemResponse,
  ToolCallEvidenceResponse,
  TripSourceResponse
} from '@/api/schema'

/**
 * 查询某个旅行计划引用的实时数据来源。
 *
 * <p>后端已按登录用户校验行程归属，越权会返回"不存在"。</p>
 *
 * @param tripId 旅行计划主键
 * @returns 证据列表
 */
export async function fetchTripSources(tripId: number): Promise<TripSourceResponse> {
  try {
    const response = await http.get<ApiResponseTripSourceResponse>(`/v1/trips/${tripId}/sources`)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw toolRequestError(error, '行程数据来源加载失败')
  }
}

/**
 * 分页查询当前用户的工具调用记录。
 *
 * @param page 页码，从 1 开始
 * @param size 每页条数
 * @returns 分页结果
 */
export async function fetchToolCalls(
  page = 1,
  size = 20
): Promise<PageResponseToolCallItemResponse> {
  try {
    const response = await http.get<ApiResponsePageResponseToolCallItemResponse>(
      '/v1/tools/calls',
      {
        params: { page, size }
      }
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw toolRequestError(error, '工具调用记录加载失败')
  }
}

/**
 * 查询单次工具调用写入的证据。
 *
 * @param toolCallId 工具调用主键
 * @returns 证据列表
 */
export async function fetchCallEvidence(toolCallId: number): Promise<ToolCallEvidenceResponse> {
  try {
    const response = await http.get<ApiResponseToolCallEvidenceResponse>(
      `/v1/tools/calls/${toolCallId}/evidence`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw toolRequestError(error, '调用证据加载失败')
  }
}

function toolRequestError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new Error(error.response?.data?.message ?? fallback)
  }
  return error instanceof Error ? error : new Error(fallback)
}
