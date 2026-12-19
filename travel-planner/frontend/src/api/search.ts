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
  /**
   * 实体类别：`attraction` 景点 / `restaurant` 餐厅 / `hotel` 酒店。
   * 不传表示三类混排（搜索结果里可能会出现「西湖」相关的民宿）。
   */
  category?: EntityCategory
  /** 深分页游标：上一页返回的 nextCursor，带上后按 search_after 往后翻 */
  cursor?: string
}

export type SearchMode = 'keyword' | 'semantic'

/** 三类实体。搜索页用同一套接口，靠它区分 Tab。 */
export type EntityCategory = 'attraction' | 'restaurant' | 'hotel'

/** 类别分面：各类在库里的条目数。 */
export type CategoryFacets = Partial<Record<EntityCategory, number>>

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
 * 三类实体检索 / 浏览（景点、餐厅、酒店）。
 *
 * <p>与 {@link searchAttractions} 走同一条后端链路，多一个 `category`：
 * 传了就只看那一类；`keyword` 为空时是「浏览」，后端按热度降序返回。</p>
 *
 * @param payload 关键词 / 类别 / 城市 / 标签 / 价区间 / 分页
 */
export async function searchPoi(payload: SearchPayload): Promise<SearchResult> {
  try {
    const response = await http.post<ApiResponseSearchResult>('/v1/search/poi', payload)
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw searchRequestError(error, '检索失败')
  }
}

/**
 * 类别分面：三类实体各有多少条，供 Tab 上显示数量。
 *
 * @param city 可选城市过滤
 */
export async function fetchCategoryFacets(city?: string): Promise<CategoryFacets> {
  try {
    const response = await http.get<{ code: number; message: string; data: CategoryFacets }>(
      '/v1/search/facets',
      { params: city ? { city } : undefined }
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data ?? {}
  } catch {
    // 分面只是锦上添花的数字，失败不该阻塞搜索，静默返回空
    return {}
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

/** 单条 POI 的详情，与后端 PoiDetail 对应。 */
export interface PoiDetail {
  id: number
  name: string
  category?: EntityCategory | null
  city?: string
  district?: string
  province?: string
  address?: string
  summary?: string
  detail?: string
  rating?: number | null
  price?: number | null
  priceUnit?: string
  tags?: string[]
  /** 缩略图地址；缺省时前端回退到渐变封面 */
  imageUrl?: string | null
  latitude?: number | null
  longitude?: number | null
  sourceName?: string
}

/**
 * 取单条 POI 详情。
 *
 * <p>列表接口只返回标题、城市、摘要这几个轻字段；用户点开卡片时才取完整介绍，
 * 避免每次搜索都把长文本搬一遍。</p>
 *
 * @param id 文档主键
 */
export async function fetchPoiDetail(id: number): Promise<PoiDetail> {
  try {
    const response = await http.get<{ code: number; message: string; data: PoiDetail }>(
      `/v1/search/poi/${id}`
    )
    if (response.data.code !== 0) {
      throw new Error(response.data.message)
    }
    return response.data.data
  } catch (error: unknown) {
    throw searchRequestError(error, '详情加载失败')
  }
}

function searchRequestError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new Error(error.response?.data?.message ?? fallback)
  }
  return error instanceof Error ? error : new Error(fallback)
}
