import axios from 'axios'

import { http } from '@/api/http'
import type {
  ApiResponseCorrectionResult,
  ApiResponseListCityFacet,
  ApiResponseListSuggestion,
  ApiResponseSearchResult,
  ApiResponseSearchStatus,
  CityFacet,
  CorrectionResult,
  SearchResult,
  SearchStatus,
  Suggestion
} from '@/api/schema'

export type { CityFacet }

/** 检索请求体，与后端 SearchRequest 对应。 */
export interface SearchPayload {
  keyword?: string
  city?: string
  tags?: string[]
  minPrice?: number
  maxPrice?: number
  page?: number
  size?: number
  /**
   * 检索模式：`keyword`（默认，字面匹配）或 `semantic`（向量 kNN，理解意图）。
   *
   * <p>语义模式能处理「爬山」「适合带小孩」这类景区名里不存在的说法，
   * 但结果不如关键词精确，因此只在用户主动切换时启用。</p>
   */
  mode?: SearchMode
}

export type SearchMode = 'keyword' | 'semantic'

/**
 * 查询检索通道是否可用。
 *
 * <p>5A 景区库不可达时后端会兜底返回 available=false，接口本身仍返回 200。</p>
 */
export async function fetchSearchStatus(): Promise<SearchStatus> {
  try {
    const response = await http.get<ApiResponseSearchStatus>('/v1/search/status')
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw searchRequestError(error, '检索服务状态查询失败')
  }
}

/**
 * 检索联想。支持中文前缀、全拼前缀与拼音首字母。
 *
 * @param q 用户已输入片段
 * @param limit 返回条数，后端上限 20
 */
export async function fetchSuggestions(q: string, limit = 8): Promise<Suggestion[]> {
  if (!q.trim()) {
    return []
  }
  try {
    const response = await http.get<ApiResponseListSuggestion>('/v1/search/suggest', {
      params: { q, limit }
    })
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data ?? []
  } catch (error: unknown) {
    throw searchRequestError(error, '联想查询失败')
  }
}

/**
 * 景点检索。
 *
 * @param payload 关键词 / 城市 / 标签 / 价区间 / 分页
 */
export async function searchAttractions(payload: SearchPayload): Promise<SearchResult> {
  try {
    const response = await http.post<ApiResponseSearchResult>('/v1/search/attractions', payload)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw searchRequestError(error, '景点检索失败')
  }
}

/**
 * 错别字纠错。
 *
 * @param term 待检查的词
 * @returns corrected=true 时 suggestion 为建议词
 */
export async function correctTerm(term: string): Promise<CorrectionResult> {
  try {
    const response = await http.get<ApiResponseCorrectionResult>('/v1/search/correct', {
      params: { term }
    })
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw searchRequestError(error, '纠错查询失败')
  }
}

/**
 * 城市候选列表，供搜索页城市下拉使用。
 *
 * <p>顺序由后端决定（景区数量降序），前端直接按序渲染。</p>
 *
 * @param limit 最多返回城市数量
 */
export async function fetchCities(limit = 60): Promise<CityFacet[]> {
  try {
    const response = await http.get<ApiResponseListCityFacet>('/v1/search/cities', {
      params: { limit }
    })
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data ?? []
  } catch (error: unknown) {
    throw searchRequestError(error, '城市列表查询失败')
  }
}

function searchRequestError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new Error(error.response?.data?.message ?? fallback)
  }
  return error instanceof Error ? error : new Error(fallback)
}
