import axios from 'axios'

import { http } from '@/api/http'
import type { AdminPage } from '@/api/adminConsole'

// 日志管理里登录、错误两类的接口：后端 runtime/api/LogManageController，只读。
// 操作日志（/v1/admin/audit-logs）与运行日志（/v1/admin/runtime-events）各有历史接口，
// 那一层仍走 api/adminConsole.ts，这里只补登录与错误两类。

/** 一条登录/账号安全事件。 */
export interface LoginLog {
  id: number
  userId: number | null
  username: string | null
  /** 事件类型，见 LOGIN_EVENT_LABELS */
  eventType: string
  description: string
  clientIp: string | null
  userAgent: string | null
  createTime: string
}

/** 登录日志查询条件。 */
export interface LoginLogQuery {
  eventType?: string
  keyword?: string
  from?: string
  to?: string
  page?: number
  size?: number
}

/** 一条浏览器错误。 */
export interface ClientErrorLog {
  id: number
  userId: number | null
  username: string | null
  kind: string
  message: string
  source: string | null
  route: string | null
  stack: string | null
  clientTime: string | null
  createTime: string
}

/** 错误日志查询条件。 */
export interface ClientErrorQuery {
  kind?: string
  keyword?: string
  from?: string
  to?: string
  page?: number
  size?: number
}

/** 事件类型 → 展示名，与后端 SecurityEventType 一一对应。 */
export const LOGIN_EVENT_LABELS: Record<string, string> = {
  LOGIN: '登录成功',
  LOGIN_FAILED: '登录失败',
  CAPTCHA_FAILED: '人机验证失败',
  LOGOUT: '主动退出',
  SESSION_REVOKED: '撤销会话',
  SECURITY_PROFILE_UPDATED: '安全资料变更',
  ACCOUNT_DELETED: '账号注销'
}

/** 单张日志表的计数：总量、今日增量、今日异常量。 */
export interface TableStat {
  total: number
  today: number
  todayIssues: number
}

/** 趋势里的一天。 */
export interface TrendPoint {
  /** yyyy-MM-dd */
  day: string
  audit: number
  login: number
  runtime: number
  error: number
}

/** 一个判定为可疑的登录来源 IP。 */
export interface SuspiciousIp {
  clientIp: string
  failureCount: number
  firstTime: string
  lastTime: string
  /** 被尝试过的账号，逗号分隔，可能为空 */
  accounts: string | null
}

/** 日志概览。 */
export interface LogOverview {
  audit: TableStat
  login: TableStat
  runtime: TableStat
  error: TableStat
  trend: TrendPoint[]
  suspiciousIps: SuspiciousIp[]
}

/** 拉日志概览（四类总量、近七天趋势、可疑 IP）。 */
export async function fetchLogOverview(): Promise<LogOverview> {
  return requestData<LogOverview>('/v1/admin/log-overview', '日志概览加载失败')
}

/** 拉可疑登录来源，hours 为回看小时数、threshold 为失败次数阈值。 */
export async function fetchSuspiciousLogins(
  hours = 1,
  threshold = 3
): Promise<SuspiciousIp[]> {
  return requestData<SuspiciousIp[]>(
    '/v1/admin/suspicious-logins',
    '可疑登录来源加载失败',
    { hours, threshold }
  )
}

/** 日志管理接口失败。 */
export class LogManageError extends Error {
  constructor(
    readonly status: number,
    message: string
  ) {
    super(message)
    this.name = 'LogManageError'
  }
}

/** 分页查询登录日志。 */
export async function fetchLoginLogs(query: LoginLogQuery = {}): Promise<AdminPage<LoginLog>> {
  return requestPage<LoginLog>('/v1/admin/login-logs', cleanParams(query), '登录日志加载失败')
}

/** 分页查询前端错误日志。 */
export async function fetchClientErrors(
  query: ClientErrorQuery = {}
): Promise<AdminPage<ClientErrorLog>> {
  return requestPage<ClientErrorLog>(
    '/v1/admin/client-errors',
    cleanParams(query),
    '错误日志加载失败'
  )
}

/** 去掉空字符串与 undefined，避免把空筛选发给后端。 */
function cleanParams(params: object): Record<string, unknown> {
  const result: Record<string, unknown> = {}
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      result[key] = value
    }
  })
  return result
}

async function requestPage<T>(
  url: string,
  params: Record<string, unknown>,
  fallback: string
): Promise<AdminPage<T>> {
  return requestData<AdminPage<T>>(url, fallback, params)
}

async function requestData<T>(
  url: string,
  fallback: string,
  params: Record<string, unknown> = {}
): Promise<T> {
  try {
    const response = await http.get<{ code: number; message?: string; data?: T }>(url, { params })
    if (response.data.code !== 0) {
      throw new LogManageError(response.status, response.data.message ?? fallback)
    }
    if (!response.data.data) {
      throw new LogManageError(response.status, fallback)
    }
    return response.data.data
  } catch (error: unknown) {
    if (axios.isAxiosError<{ message?: string }>(error)) {
      throw new LogManageError(
        error.response?.status ?? 0,
        error.response?.data?.message ?? fallback
      )
    }
    throw error instanceof Error ? error : new LogManageError(0, fallback)
  }
}
