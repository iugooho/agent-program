import axios, { type AxiosResponse } from 'axios'

import { http } from '@/api/http'
import type { BehaviorView, EventView, TagView } from '@/api/schema'

interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
}

interface ApiErrorBody {
  code?: number
  message?: string
}

/** 后台看到的单个用户画像（列表项）。 */
export interface PortraitUserView {
  userId: number
  username: string
  nickname?: string
  avatarUrl?: string
  totalEvents: number
  recent7dEvents: number
  lastEventAt?: string
  tags: TagView[]
}

/** 画像详情。 */
export interface PortraitUserDetailView {
  user: PortraitUserView
  behaviors: BehaviorView[]
  events: EventView[]
  generatedAt?: string
}

/** 分页结果，字段与后端 AdminPageResponse 一致。 */
export interface PortraitUserPage {
  items: PortraitUserView[]
  total: number
  page: number
  size: number
}

/** 后台画像接口错误。 */
export class PortraitAdminError extends Error {
  constructor(
    message: string,
    readonly code?: number,
    readonly status?: number
  ) {
    super(message)
    this.name = 'PortraitAdminError'
  }
}

/**
 * 分页拉取用户画像概览。
 *
 * @param keyword 账号 / 昵称 / 邮箱关键字
 * @param page 页码，从 1 开始
 * @param size 每页条数
 */
export async function fetchPortraitUsers(
  keyword: string,
  page: number,
  size: number
): Promise<PortraitUserPage> {
  return unwrap(
    http.get<ApiEnvelope<PortraitUserPage>>('/v1/admin/portraits', {
      params: { keyword: keyword.trim() || undefined, page, size }
    }),
    '加载用户画像失败'
  )
}

/**
 * 拉取某个用户的完整画像。
 *
 * @param userId 用户主键
 */
export async function fetchPortraitDetail(userId: number): Promise<PortraitUserDetailView> {
  return unwrap(
    http.get<ApiEnvelope<PortraitUserDetailView>>(`/v1/admin/portraits/${userId}`),
    '加载画像详情失败'
  )
}

async function unwrap<T>(
  request: Promise<AxiosResponse<ApiEnvelope<T>>>,
  fallback: string
): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new PortraitAdminError(response.data.message, response.data.code, response.status)
    }
    return response.data.data
  } catch (error: unknown) {
    if (error instanceof PortraitAdminError) {
      throw error
    }
    if (axios.isAxiosError<ApiErrorBody>(error)) {
      throw new PortraitAdminError(
        error.response?.data?.message ?? fallback,
        error.response?.data?.code,
        error.response?.status
      )
    }
    throw error instanceof Error ? error : new PortraitAdminError(fallback)
  }
}
