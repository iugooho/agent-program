import axios from 'axios'

import { http } from '@/api/http'

// 后台管理台的接口在 docs/openapi.json 里已经有完整定义，但 schema.ts 由 gen:api 生成，
// 为了不引入无关的大块 diff，这里沿用 stats.ts 的写法手写类型，字段与契约保持一致。

/** 后台分页结果。 */
export interface AdminPage<T> {
  items: T[]
  total: number
  page: number
  size: number
}

/** 后台用户列表项。 */
export interface AdminUser {
  id: number
  username: string
  nickname: string
  email: string
  role: string
  status: string
  createTime: string
  lastLoginTime: string | null
}

/** 审核记录项。 */
export interface AdminReview {
  id: number
  targetType: string
  targetId: string
  title: string
  summary: string
  status: string
  submitterId: number | null
  submitterName: string
  reviewerId: number | null
  reviewerName: string
  reviewComment: string
  submitTime: string
  reviewTime: string | null
}

/** 后台操作日志项。 */
export interface AdminAuditLog {
  id: number
  actorId: number | null
  actorName: string
  actorRole: string
  action: string
  targetType: string
  targetId: string
  detail: string
  httpMethod: string
  path: string
  statusCode: number | null
  clientIp: string
  createTime: string
}

/** 定时任务运行状态。 */
export interface ScheduledJob {
  key: string
  target: string
  trigger: string
  lastStatus: string
  lastFireTime: string | null
  lastError: string
  nextFireTime: string | null
}

/** 手动执行定时任务的结果。 */
export interface ManualRunResult {
  key: string
  success: boolean
  tookMillis: number
  message: string
}

/** 行程列表项（列表不带报文，只带字符数）。 */
export interface AdminTrip {
  id: number
  ownerId: number
  ownerName: string
  mode: string
  payloadSize: number
  createTime: string
  updateTime: string
}

/** 行程详情，带原始请求与行程报文。 */
export interface AdminTripDetail extends AdminTrip {
  departmentId: number | null
  requestPayload: string
  itineraryPayload: string
}

/** 行程列表查询条件。 */
export interface AdminTripQuery {
  keyword?: string
  mode?: string
  page?: number
  size?: number
}

/** 分页查询全站行程。 */
export async function fetchAdminTrips(query: AdminTripQuery = {}): Promise<AdminPage<AdminTrip>> {
  return requestPage<AdminTrip>('/v1/admin/trips', cleanParams(query), '行程列表加载失败')
}

/** 读取单个行程的完整报文。 */
export async function fetchAdminTripDetail(tripId: number): Promise<AdminTripDetail> {
  return requestData<AdminTripDetail>(http.get(`/v1/admin/trips/${tripId}`), '行程详情加载失败')
}

/** 用户列表查询条件。 */
export interface AdminUserQuery {
  keyword?: string
  status?: string
  page?: number
  size?: number
}

/** 审核列表查询条件。 */
export interface AdminReviewQuery {
  status?: string
  targetType?: string
  page?: number
  size?: number
}

/** 审计中心概览统计。 */
export interface AdminAuditOverview {
  total: number
  successCount: number
  clientErrorCount: number
  serverErrorCount: number
  distinctActors: number
}

/** 操作日志查询条件。 */
export interface AdminAuditQuery {
  actor?: string
  action?: string
  path?: string
  targetType?: string
  statusCode?: number
  from?: string
  to?: string
  page?: number
  size?: number
}

/** 新建审核记录的入参。 */
export interface ReviewSubmitPayload {
  targetType: string
  targetId: string
  title: string
  summary: string
}

/** 后台管理台接口失败。 */
export class AdminConsoleError extends Error {
  constructor(
    readonly status: number,
    message: string
  ) {
    super(message)
    this.name = 'AdminConsoleError'
  }
}

/** 分页查询用户。 */
export async function fetchAdminUsers(query: AdminUserQuery = {}): Promise<AdminPage<AdminUser>> {
  return requestPage<AdminUser>('/v1/admin/users', cleanParams(query), '用户列表加载失败')
}

/** 启用或禁用账号。 */
export async function updateUserStatus(
  userId: number,
  status: 'ACTIVE' | 'DISABLED'
): Promise<AdminUser> {
  return requestData<AdminUser>(
    http.put(`/v1/admin/users/${userId}/status`, { status }),
    '账号状态更新失败'
  )
}

/** 分页查询审核记录。 */
export async function fetchAdminReviews(
  query: AdminReviewQuery = {}
): Promise<AdminPage<AdminReview>> {
  return requestPage<AdminReview>('/v1/admin/reviews', cleanParams(query), '审核记录加载失败')
}

/** 新建一条审核记录。 */
export async function submitAdminReview(payload: ReviewSubmitPayload): Promise<AdminReview> {
  return requestData<AdminReview>(http.post('/v1/admin/reviews', payload), '提交审核失败')
}

/** 通过或驳回审核，只允许处理 PENDING 状态的记录。 */
export async function decideAdminReview(
  reviewId: number,
  decision: 'APPROVED' | 'REJECTED',
  comment = ''
): Promise<AdminReview> {
  return requestData<AdminReview>(
    http.post(`/v1/admin/reviews/${reviewId}/decision`, { decision, comment }),
    '审核处理失败'
  )
}

/** 分页查询后台操作日志。 */
export async function fetchAdminAuditLogs(
  query: AdminAuditQuery = {}
): Promise<AdminPage<AdminAuditLog>> {
  return requestPage<AdminAuditLog>('/v1/admin/audit-logs', cleanParams(query), '操作日志加载失败')
}

/** 查询审计概览统计。 */
export async function fetchAdminAuditOverview(
  query: AdminAuditQuery = {}
): Promise<AdminAuditOverview> {
  return requestData<AdminAuditOverview>(
    http.get('/v1/admin/audit-logs/overview', { params: cleanParams(query) }),
    '审计概览加载失败'
  )
}

/** 按当前筛选条件导出审计日志 CSV，返回下载地址。 */
export function auditLogExportUrl(query: AdminAuditQuery = {}): string {
  const params = new URLSearchParams()
  Object.entries(cleanParams(query)).forEach(([key, value]) => {
    params.set(key, String(value))
  })
  const suffix = params.toString()
  return `/v1/admin/audit-logs/export${suffix ? `?${suffix}` : ''}`
}

/** 统一运行事件（runtime_events）：Python Agent/工具与 Java 工具调用都在这一张表。 */
export interface RuntimeEvent {
  id: number
  eventId: string | null
  eventSource: string
  eventType: string
  status: string
  runId: string | null
  tripId: string | null
  userId: number | null
  traceId: number | null
  toolCallId: number | null
  requestId: string | null
  agentName: string | null
  toolName: string | null
  round: number | null
  seq: number | null
  attempt: number | null
  reasonCode: string | null
  reasonText: string | null
  errorCode: string | null
  sourceName: string | null
  fallbackAction: string | null
  city: string | null
  adcode: string | null
  durationMs: number | null
  detail: string | null
  createTime: string
}

/** 最近运行汇总（按 runId 聚合）。 */
export interface RuntimeRunSummary {
  runId: string
  tripId: string | null
  userId: number | null
  startTime: string | null
  lastTime: string | null
  eventCount: number
  degradedCount: number
  failedCount: number
}

/** 运行事件分组统计行。 */
export interface RuntimeGroupRow {
  groupKey: string | null
  totalCount: number
  degradedCount: number
  failedCount: number
  avgDurationMs: number | null
}

/** 短时间重复异常形成的运行告警。 */
export interface RuntimeAlert {
  toolName: string | null
  reasonCode: string | null
  abnormalCount: number
  degradedCount: number
  failedCount: number
  lastTime: string
}

/** 运行日志查询条件，所有字段可空。 */
export interface RuntimeEventQuery {
  from?: string
  to?: string
  userId?: number
  tripId?: string
  runId?: string
  agentName?: string
  toolName?: string
  status?: string
  eventType?: string
  eventSource?: string
  reasonCode?: string
  degraded?: boolean
  keyword?: string
  page?: number
  size?: number
}

/** 分页查询统一运行事件。 */
export async function fetchRuntimeEvents(
  query: RuntimeEventQuery = {}
): Promise<AdminPage<RuntimeEvent>> {
  return requestPage<RuntimeEvent>(
    '/v1/admin/runtime-events',
    cleanParams(query),
    '运行日志加载失败'
  )
}

/** 最近运行列表，供调试台与日志面板选择 runId。 */
export async function fetchRuntimeRecentRuns(
  limit = 20,
  keyword = ''
): Promise<RuntimeRunSummary[]> {
  return requestData<RuntimeRunSummary[]>(
    http.get('/v1/admin/runtime-events/recent-runs', {
      params: cleanParams({ limit, keyword })
    }),
    '最近运行加载失败'
  )
}

/** 按工具/原因/Agent/来源/状态分组统计。 */
export async function fetchRuntimeGroups(
  query: RuntimeEventQuery & { groupBy: string }
): Promise<RuntimeGroupRow[]> {
  return requestData<RuntimeGroupRow[]>(
    http.get('/v1/admin/runtime-events/groups', { params: cleanParams(query) }),
    '分组统计加载失败'
  )
}

/** 查询短时间窗口内重复降级、失败或超时的工具告警。 */
export async function fetchRuntimeAlerts(
  windowMinutes = 15,
  threshold = 3
): Promise<RuntimeAlert[]> {
  return requestData<RuntimeAlert[]>(
    http.get('/v1/admin/runtime-events/alerts', {
      params: cleanParams({ windowMinutes, threshold })
    }),
    '运行告警加载失败'
  )
}

/** 同一 run 的完整事件时间线。 */
export async function fetchRuntimeTimeline(runId: string): Promise<RuntimeEvent[]> {
  return requestData<RuntimeEvent[]>(
    http.get(`/v1/admin/runtime-events/runs/${encodeURIComponent(runId)}/timeline`),
    '运行时间线加载失败'
  )
}

/** 单条运行事件详情。 */
export async function fetchRuntimeEventDetail(id: number): Promise<RuntimeEvent> {
  return requestData<RuntimeEvent>(
    http.get(`/v1/admin/runtime-events/${id}`),
    '运行事件详情加载失败'
  )
}

/** 读取容器里注册的全部定时任务。 */
export async function fetchScheduledJobs(): Promise<ScheduledJob[]> {
  return requestData<ScheduledJob[]>(http.get('/v1/admin/scheduled-jobs'), '定时任务加载失败')
}

/** 立即执行一次某个定时任务。 */
export async function runScheduledJob(key: string): Promise<ManualRunResult> {
  return requestData<ManualRunResult>(
    http.post(`/v1/admin/scheduled-jobs/${encodeURIComponent(key)}/run`),
    '任务触发失败'
  )
}

/** 去掉空字符串与 undefined，避免把空筛选条件发给后端。 */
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
  try {
    const response = await http.get<{ code: number; message?: string; data?: AdminPage<T> }>(url, {
      params
    })
    if (response.data.code !== 0) {
      throw new AdminConsoleError(response.status, response.data.message ?? fallback)
    }
    if (!response.data.data) {
      throw new AdminConsoleError(response.status, fallback)
    }
    return response.data.data
  } catch (error: unknown) {
    throw readableError(error, fallback)
  }
}

async function requestData<T>(
  request: Promise<{ status: number; data: { code: number; message?: string; data?: T } }>,
  fallback: string
): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new AdminConsoleError(response.status, response.data.message ?? fallback)
    }
    if (!response.data.data) {
      throw new AdminConsoleError(response.status, fallback)
    }
    return response.data.data
  } catch (error: unknown) {
    throw readableError(error, fallback)
  }
}

function readableError(error: unknown, fallback: string): Error {
  if (axios.isAxiosError<{ message?: string }>(error)) {
    return new AdminConsoleError(
      error.response?.status ?? 0,
      error.response?.data?.message ?? fallback
    )
  }
  return error instanceof Error ? error : new Error(fallback)
}
