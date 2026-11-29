import axios from 'axios'

import { http } from '@/api/http'
import type {
  ApiResponseExportFileResponse,
  ApiResponseExportSubmitResponse,
  ApiResponseExportTaskResponse,
  ApiResponseItineraryDetailResponse,
  ApiResponseItineraryPageResponse,
  ApiResponseListItineraryVersionResponse,
  ApiResponseShareResponse,
  ApiResponseVoid,
  ExportFileResponse,
  ExportSubmitResponse,
  ExportTaskResponse,
  ItineraryDetailResponse,
  ItineraryPageResponse,
  ItineraryPatchRequest,
  ItineraryVersionResponse,
  OptimizeRequest,
  ShareResponse
} from '@/api/schema'

/** 导出类型与后端 ExportFileType 对齐。 */
export type ExportType = 'word' | 'pdf' | 'image' | 'longtext'

/** 行程列表查询条件，游标分页。 */
export interface ItineraryQuery {
  keyword?: string
  cursor?: number
  size?: number
}

/** 查询当前用户数据范围内的行程，按 id 倒序游标分页。 */
export async function fetchItineraries(query: ItineraryQuery = {}): Promise<ItineraryPageResponse> {
  try {
    const response = await http.get<ApiResponseItineraryPageResponse>('/v1/itineraries', {
      params: {
        keyword: query.keyword || undefined,
        cursor: query.cursor || undefined,
        size: query.size || undefined
      }
    })
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '行程列表加载失败')
  }
}

/** 查询单个行程的按天排期、预算与告警。 */
/** 把已有规划采纳为行程，用于把对话页的规划结果接入行程管理。 */
export async function adoptItinerary(planId: number): Promise<ItineraryDetailResponse> {
  try {
    const response = await http.post<ApiResponseItineraryDetailResponse>(
      `/v1/itineraries/adopt/${planId}`,
      null
    )
    return response.data.data
  } catch (reason: unknown) {
    throw itineraryError(reason, '采纳规划失败')
  }
}

export async function fetchItinerary(itineraryId: number): Promise<ItineraryDetailResponse> {
  try {
    const response = await http.get<ApiResponseItineraryDetailResponse>(
      `/v1/itineraries/${itineraryId}`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '行程详情加载失败')
  }
}

/** 删除行程，后端级联清理分日与明细。 */
export async function deleteItinerary(itineraryId: number): Promise<void> {
  try {
    const response = await http.delete<ApiResponseVoid>(`/v1/itineraries/${itineraryId}`)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
  } catch (error: unknown) {
    throw itineraryError(error, '行程删除失败')
  }
}

/** 提交手动编辑，版本号必须与当前版本一致，否则后端返回 409。 */
export async function patchItinerary(
  itineraryId: number,
  payload: ItineraryPatchRequest
): Promise<ItineraryDetailResponse> {
  try {
    const response = await http.patch<ApiResponseItineraryDetailResponse>(
      `/v1/itineraries/${itineraryId}/itinerary`,
      payload
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '行程编辑失败')
  }
}

/** 触发增量重算，只重排受影响的日期。 */
export async function optimizeItinerary(
  itineraryId: number,
  payload: OptimizeRequest
): Promise<ItineraryDetailResponse> {
  try {
    const response = await http.post<ApiResponseItineraryDetailResponse>(
      `/v1/itineraries/${itineraryId}/optimize`,
      payload
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '行程重算失败')
  }
}

/** 查询历史版本列表，供版本对比与回看。 */
export async function fetchItineraryVersions(
  itineraryId: number
): Promise<ItineraryVersionResponse[]> {
  try {
    const response = await http.get<ApiResponseListItineraryVersionResponse>(
      `/v1/itineraries/${itineraryId}/versions`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '版本列表加载失败')
  }
}

/** 提交导出任务，返回任务标识供轮询进度。 */
export async function requestExport(
  itineraryId: number,
  type: ExportType
): Promise<ExportSubmitResponse> {
  try {
    const response = await http.post<ApiResponseExportSubmitResponse>(
      `/v1/itineraries/${itineraryId}/export/${type}`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '导出任务提交失败')
  }
}

/** 查询导出任务进度与结果文件。 */
export async function fetchExportTask(taskId: string): Promise<ExportTaskResponse> {
  try {
    const response = await http.get<ApiResponseExportTaskResponse>(`/v1/export-tasks/${taskId}`)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '导出进度查询失败')
  }
}

/** 查询导出文件元信息与临时下载地址。 */
export async function fetchExportFile(fileId: number): Promise<ExportFileResponse> {
  try {
    const response = await http.get<ApiResponseExportFileResponse>(`/v1/export-files/${fileId}`)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '导出文件信息加载失败')
  }
}

/** 生成或复用行程分享令牌。 */
export async function shareItinerary(itineraryId: number): Promise<ShareResponse> {
  try {
    const response = await http.post<ApiResponseShareResponse>(
      `/v1/itineraries/${itineraryId}/share`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '分享链接生成失败')
  }
}

/** 按分享令牌读取只读行程。 */
export async function fetchSharedItinerary(token: string): Promise<ItineraryDetailResponse> {
  try {
    const response = await http.get<ApiResponseItineraryDetailResponse>(`/v1/share/${token}`)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw itineraryError(error, '分享行程加载失败')
  }
}

/** 把导出下载地址补成带网关前缀的绝对路径。 */
export function downloadUrlOf(downloadUrl?: string | null): string | undefined {
  if (!downloadUrl) {
    return undefined
  }
  return `${http.defaults.baseURL ?? ''}${downloadUrl}`
}

function itineraryError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new Error(error.response?.data?.message ?? fallback)
  }
  return error instanceof Error ? error : new Error(fallback)
}
