/**
 * 本文件由 scripts/gen-api-types.mjs 从 docs/openapi.json 自动生成，请勿手动修改。
 * 重新生成：npm run gen:api
 */
export interface AdminAccessResponse {
  username: string
  role: string
  accessGranted: boolean
  message: string
}

export interface AdminAuditLogResponse {
  id: number
  actorId: number
  actorName: string
  actorRole: string
  action: string
  targetType: string
  targetId: string
  detail: string
  httpMethod: string
  path: string
  statusCode: number
  clientIp: string
  createTime: string
}

export interface AdminAuditOverviewResponse {
  total: number
  successCount: number
  clientErrorCount: number
  serverErrorCount: number
  distinctActors: number
}

export interface AdminPageResponseAdminAuditLogResponse {
  items: AdminAuditLogResponse[]
  total: number
  page: number
  size: number
}

export interface AdminPageResponseAdminReviewResponse {
  items: AdminReviewResponse[]
  total: number
  page: number
  size: number
}

export interface AdminPageResponseAdminUserResponse {
  items: AdminUserResponse[]
  total: number
  page: number
  size: number
}

export interface AdminReviewResponse {
  id: number
  targetType: string
  targetId: string
  title: string
  summary: string
  status: string
  submitterId: number
  submitterName: string
  reviewerId: number
  reviewerName: string
  reviewComment: string
  submitTime: string
  reviewTime: string
}

export interface AdminUserResponse {
  id: number
  username: string
  nickname: string
  email: string
  role: string
  status: string
  createTime: string
  lastLoginTime: string
}

export interface Aggregate {
  statDate?: string
  tripCnt?: number
  conversationCnt?: number
}

export interface ApiResponseAdminAccessResponse {
  code: number
  message: string
  data: AdminAccessResponse
}

export interface ApiResponseAdminAuditLogResponse {
  code: number
  message: string
  data: AdminAuditLogResponse
}

export interface ApiResponseAdminAuditOverviewResponse {
  code: number
  message: string
  data: AdminAuditOverviewResponse
}

export interface ApiResponseAdminPageResponseAdminAuditLogResponse {
  code: number
  message: string
  data: AdminPageResponseAdminAuditLogResponse
}

export interface ApiResponseAdminPageResponseAdminReviewResponse {
  code: number
  message: string
  data: AdminPageResponseAdminReviewResponse
}

export interface ApiResponseAdminPageResponseAdminUserResponse {
  code: number
  message: string
  data: AdminPageResponseAdminUserResponse
}

export interface ApiResponseAdminReviewResponse {
  code: number
  message: string
  data: AdminReviewResponse
}

export interface ApiResponseAdminUserResponse {
  code: number
  message: string
  data: AdminUserResponse
}

export interface ApiResponseAggregate {
  code: number
  message: string
  data: Aggregate
}

export interface ApiResponseAuthTokenResponse {
  code: number
  message: string
  data: AuthTokenResponse
}

export interface ApiResponseCaptchaChallengeResponse {
  code: number
  message: string
  data: CaptchaChallengeResponse
}

export interface ApiResponseEmailCodeResponse {
  code: number
  message: string
  data: EmailCodeResponse
}

export interface ApiResponseHealthResponse {
  code: number
  message: string
  data: HealthResponse
}

export interface ApiResponseListRankItem {
  code: number
  message: string
  data: RankItem[]
}

export interface ApiResponseListScheduledJobResponse {
  code: number
  message: string
  data: ScheduledJobResponse[]
}

export interface ApiResponseListStepPerf {
  code: number
  message: string
  data: StepPerf[]
}

export interface ApiResponseManualRunResponse {
  code: number
  message: string
  data: ManualRunResponse
}

export interface ApiResponseOverview {
  code: number
  message: string
  data: Overview
}

export interface ApiResponseRbacOverviewResponse {
  code: number
  message: string
  data: RbacOverviewResponse
}

export interface ApiResponseSegmentOverview {
  code: number
  message: string
  data: SegmentOverview
}

export interface ApiResponseString {
  code: number
  message: string
  data: string
}

export interface ApiResponseTrend {
  code: number
  message: string
  data: Trend
}

export interface ApiResponseTripPlanResponse {
  code: number
  message: string
  data: TripPlanResponse
}

export interface ApiResponseUserPreferencesResponse {
  code: number
  message: string
  data: UserPreferencesResponse
}

export interface ApiResponseUserResponse {
  code: number
  message: string
  data: UserResponse
}

export interface ApiResponseVoid {
  code: number
  message: string
  data: unknown
}

export interface AuthTokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
}

export interface BudgetSummaryResponse {
  attractions: number
  food: number
  accommodationAndTransport: number
  total: number
}

export interface CaptchaChallengeRequest {
  purpose: string
}

export interface CaptchaChallengeResponse {
  challengeId: string
  imageDataUrl: string
  expiresIn: number
}

export interface DayPlanResponse {
  dayNumber: number
  date: string
  city: string
  items: ItineraryItemResponse[]
  notes: string[]
}

export interface EmailCodeRequest {
  email: string
  purpose: string
  captchaChallengeId?: string
  captchaAnswer?: string
}

export interface EmailCodeResponse {
  expiresIn: number
  retryAfterSeconds: number
}

export interface EvidenceResponse {
  source: string
  description: string
  fetchedAt: string
}

export interface HealthResponse {
  service: string
  status: string
  time: string
}

export interface ItineraryItemResponse {
  title: string
  type: string
  startTime: string
  endTime: string
  location: string
  estimatedCost: number
  notes: string
}

export interface ItineraryResponse {
  title: string
  totalBudget: number
  budgetSummary: BudgetSummaryResponse
  days: DayPlanResponse[]
  warnings: string[]
  evidences: EvidenceResponse[]
}

export interface LoginRequest {
  loginType: string
  username?: string
  password?: string
  email?: string
  emailCode?: string
  captchaChallengeId?: string
  captchaAnswer?: string
}

export interface ManualRunResponse {
  key?: string
  success?: boolean
  tookMillis?: number
  message?: string
}

export interface Overview {
  statDate?: string
  uv?: number
  newUserCnt?: number
  conversationCnt?: number
  tripCnt?: number
  exportCnt?: number
  conversionRate?: number
  avgGenerateMs?: number
  toolSuccessRate?: number
  degradedCnt?: number
  topCities?: RankItem[]
}

export interface ProfileUpdateRequest {
  nickname?: string
  phone?: string
  newUsername?: string
  newPassword?: string
  newEmail?: string
  verificationCode?: string
  newEmailCode?: string
}

export interface RankItem {
  name?: string
  value?: number
}

export interface RbacOverviewResponse {
  roles: RbacRoleResponse[]
  permissionGroups: RbacPermissionGroupResponse[]
  users: RbacUserResponse[]
}

export interface RbacPermissionGroupResponse {
  module: string
  permissions: RbacPermissionResponse[]
}

export interface RbacPermissionResponse {
  id: number
  code: string
  name: string
  description: string
}

export interface RbacRoleResponse {
  id: number
  code: string
  name: string
  description: string
  builtIn: boolean
  userCount: number
  permissionIds: number[]
}

export interface RbacUserResponse {
  id: number
  username: string
  nickname: string
  email: string
  status: string
  roleIds: number[]
  roleCodes: string[]
}

export interface RefreshTokenRequest {
  refreshToken: string
}

export interface RegisterRequest {
  username: string
  password: string
  email: string
  emailCode: string
}

export interface ReviewDecisionRequest {
  decision: string
  comment: string
}

export interface ReviewSubmitRequest {
  targetType: string
  targetId: string
  title: string
  summary: string
}

export interface RolePermissionsRequest {
  permissionIds: number[]
}

export interface ScheduledJobResponse {
  key?: string
  target?: string
  trigger?: string
  lastStatus?: string
  lastFireTime?: string
  lastError?: string
  nextFireTime?: string
}

export interface SegmentItem {
  segment?: string
  label?: string
  userCount?: number
  eventCount?: number
  avgEventCount?: number
  share?: number
}

export interface SegmentOverview {
  totalUsers?: number
  windowDays?: number
  segments?: SegmentItem[]
}

export interface StepPerf {
  step?: string
  count?: number
  avgMs?: number
}

export interface Trend {
  days?: number
  points?: TrendPoint[]
}

export interface TrendPoint {
  statDate?: string
  uv?: number
  conversationCnt?: number
  tripCnt?: number
  exportCnt?: number
  conversionRate?: number
}

export interface TripPlanRequest {
  message: string
}

export interface TripPlanResponse {
  request: TripRequestResponse
  itinerary: ItineraryResponse
  mode: string
}

export interface TripRequestResponse {
  departureCity: string
  destinations: string[]
  startDate: string
  days: number
  travelers: number
  budget: number
  travelStyles: string[]
  transportPreference: string
  foodPreferences: string[]
  forbiddenItems: string[]
  accommodationPreferences: string[]
}

export interface UpdateUserStatusRequest {
  status: string
}

export interface UserPreferencesRequest {
  travelStyleDefault?: string
  foodHabit?: string
  forbiddenList?: string[]
  accommodationPreference?: string
  budgetLevel?: string
}

export interface UserPreferencesResponse {
  travelStyleDefault: string
  foodHabit: string
  forbiddenList: string[]
  accommodationPreference: string
  budgetLevel: string
  updateTime?: string
}

export interface UserResponse {
  id: number
  username: string
  email: string
  nickname: string
  phone: string
  role: string
  roles: string[]
  permissions: string[]
  status: string
  createTime: string
}

export interface UserRolesRequest {
  roleIds: number[]
}
