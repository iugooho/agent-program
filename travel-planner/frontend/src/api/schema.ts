/**
 * 本文件由 scripts/gen-api-types.mjs 从 docs/openapi.json 自动生成，请勿手动修改。
 * 重新生成：npm run gen:api
 */
export interface AccountDeletionRequest {
  verificationCode: string
}

export interface AdminAccessResponse {
  username: string
  role: string
  accessGranted: boolean
  message: string
}

export interface ApiResponseAdminAccessResponse {
  code: number
  message: string
  data: AdminAccessResponse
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

export interface ApiResponseChatExchangeResponse {
  code: number
  message: string
  data: ChatExchangeResponse
}

export interface ApiResponseChatMessagePageResponse {
  code: number
  message: string
  data: ChatMessagePageResponse
}

export interface ApiResponseConversationListResponse {
  code: number
  message: string
  data: ConversationListResponse
}

export interface ApiResponseConversationResponse {
  code: number
  message: string
  data: ConversationResponse
}

export interface ApiResponseEmailCodeResponse {
  code: number
  message: string
  data: EmailCodeResponse
}

export interface ApiResponseExportFileResponse {
  code: number
  message: string
  data: ExportFileResponse
}

export interface ApiResponseExportSubmitResponse {
  code: number
  message: string
  data: ExportSubmitResponse
}

export interface ApiResponseExportTaskResponse {
  code: number
  message: string
  data: ExportTaskResponse
}

export interface ApiResponseHealthResponse {
  code: number
  message: string
  data: HealthResponse
}

export interface ApiResponseItineraryDetailResponse {
  code: number
  message: string
  data: ItineraryDetailResponse
}

export interface ApiResponseItineraryPageResponse {
  code: number
  message: string
  data: ItineraryPageResponse
}

export interface ApiResponseListItineraryVersionResponse {
  code: number
  message: string
  data: ItineraryVersionResponse[]
}

export interface ApiResponseListRbacAuditLogResponse {
  code: number
  message: string
  data: RbacAuditLogResponse[]
}

export interface ApiResponseListSecurityEventResponse {
  code: number
  message: string
  data: SecurityEventResponse[]
}

export interface ApiResponseListTravelPlanSummaryResponse {
  code: number
  message: string
  data: TravelPlanSummaryResponse[]
}

export interface ApiResponseListUserSessionResponse {
  code: number
  message: string
  data: UserSessionResponse[]
}

export interface ApiResponseNotificationPreferencesResponse {
  code: number
  message: string
  data: NotificationPreferencesResponse
}

export interface ApiResponseRbacDepartmentResponse {
  code: number
  message: string
  data: RbacDepartmentResponse
}

export interface ApiResponseRbacOverviewResponse {
  code: number
  message: string
  data: RbacOverviewResponse
}

export interface ApiResponseRbacPermissionResponse {
  code: number
  message: string
  data: RbacPermissionResponse
}

export interface ApiResponseRbacRoleResponse {
  code: number
  message: string
  data: RbacRoleResponse
}

export interface ApiResponseSavedTravelPlanResponse {
  code: number
  message: string
  data: SavedTravelPlanResponse
}

export interface ApiResponseShareResponse {
  code: number
  message: string
  data: ShareResponse
}

export interface ApiResponseString {
  code: number
  message: string
  data: string
}

export interface ApiResponseTripPlanResponse {
  code: number
  message: string
  data: TripPlanResponse
}

export interface ApiResponseUserDataExportResponse {
  code: number
  message: string
  data: UserDataExportResponse
}

export interface ApiResponseUserOverviewResponse {
  code: number
  message: string
  data: UserOverviewResponse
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

export interface BudgetResponse {
  transport: number
  accommodation: number
  tickets: number
  meals: number
  others: number
  total: number
  perPerson: number
  budgetLimit: number
  overBudget: boolean
  suggestions: string[]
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

export interface ChatExchangeResponse {
  conversation: ConversationResponse
  userMessage: ChatMessageResponse
  reply: ChatMessageResponse
}

export interface ChatMessagePageResponse {
  items: ChatMessageResponse[]
  hasMore: boolean
  nextBeforeId?: number
}

export interface ChatMessageResponse {
  id: number
  conversationId: number
  role: string
  content: string
  msgType: string
  status: string
  model?: string
  errorMessage?: string
  createTime: string
  updateTime: string
}

export interface ConversationCreateRequest {
  title?: string
}

export interface ConversationListResponse {
  page: number
  size: number
  total: number
  items: ConversationResponse[]
}

export interface ConversationResponse {
  id: number
  title: string
  status: string
  messageCount: number
  lastMessagePreview: string
  lastMessageTime?: string
  createTime: string
  updateTime: string
}

export interface DayPlanResponse {
  dayNumber: number
  date: string
  city: string
  items: ItineraryItemResponse[]
  notes: string[]
}

export interface DepartmentCreateRequest {
  parentId?: number
  code: string
  name: string
  leaderUserId?: number
  sortOrder?: number
}

export interface DepartmentMembersRequest {
  userIds: number[]
}

export interface DepartmentUpdateRequest {
  parentId?: number
  name: string
  leaderUserId?: number
  status?: string
  sortOrder?: number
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

export interface ExportFileResponse {
  id: number
  type: string
  status: string
  fileName: string
  contentType: string
  sizeBytes: number
  storagePath: string
  downloadUrl: string
  expiresAt: string
  errorMessage: string
}

export interface ExportSubmitResponse {
  taskId: string
  fileId: number
  status: string
  progress: number
}

export interface ExportTaskResponse {
  taskId: string
  itineraryId: number
  taskType: string
  status: string
  step: string
  progress: number
  message: string
  failureReason: string
  file: ExportFileResponse
}

export interface HealthResponse {
  service: string
  status: string
  time: string
}

export interface HotelResponse {
  name: string
  address: string
  nightlyCost: number
  checkInDate: string
  checkOutDate: string
  notes: string
}

export interface ItineraryDetailResponse {
  id: number
  version: number
  status: string
  title: string
  totalCost: number
  shareToken: string
  startDate: string
  totalDays: number
  travelers: number
  destinations: string[]
  budget: BudgetResponse
  days: TripDayPlanResponse[]
  warnings: WarningResponse[]
  evidences: TripEvidenceRefResponse[]
  updateTime: string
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

export interface ItineraryPageResponse {
  items: ItinerarySummaryResponse[]
  nextCursor: number
  hasMore: boolean
}

export interface ItineraryPatchRequest {
  expectedVersion: number
  operations: PatchOperationRequest[]
  notes?: string
}

export interface ItineraryResponse {
  title: string
  totalBudget: number
  budgetSummary: BudgetSummaryResponse
  days: DayPlanResponse[]
  warnings: string[]
  evidences: EvidenceResponse[]
}

export interface ItinerarySummaryResponse {
  id: number
  title: string
  destinations: string[]
  startDate: string
  totalDays: number
  totalCost: number
  status: string
  version: number
  shareToken: string
  updateTime: string
}

export interface ItineraryVersionResponse {
  version: number
  status: string
  current: boolean
  totalCost: number
  title: string
  editor: string
  createTime: string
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

export interface NotificationPreferencesRequest {
  tripReminder?: boolean
  tripChange?: boolean
  systemMessage?: boolean
  emailEnabled?: boolean
}

export interface NotificationPreferencesResponse {
  tripReminder: boolean
  tripChange: boolean
  systemMessage: boolean
  emailEnabled: boolean
  updateTime?: string
}

export interface OptimizeRequest {
  expectedVersion: number
  operations?: PatchOperationRequest[]
}

export interface PatchOperationRequest {
  operation: string
  dayNo?: number
  itemId?: number
  target?: string
  targetPosition?: number
  payload?: Record<string, unknown>
}

export interface PermissionCreateRequest {
  code: string
  name: string
  module: string
  type: string
  parentId?: number
  routePath?: string
  riskLevel?: string
  description?: string
}

export interface ProfileUpdateRequest {
  nickname?: string
  phone?: string
  bio?: string
  newUsername?: string
  newPassword?: string
  newEmail?: string
  verificationCode?: string
  newEmailCode?: string
}

export interface RbacAuditLogResponse {
  id: number
  operatorId?: number
  operatorName?: string
  targetType: string
  targetId?: number
  action: string
  beforeValue?: string
  afterValue?: string
  clientIp?: string
  createTime: string
}

export interface RbacDepartmentResponse {
  id: number
  parentId?: number
  code: string
  name: string
  leaderUserId?: number
  status: string
  sortOrder: number
  memberIds: number[]
}

export interface RbacOverviewResponse {
  roles: RbacRoleResponse[]
  permissionGroups: RbacPermissionGroupResponse[]
  permissionPackages: RbacPermissionPackageResponse[]
  permissionDependencies: RbacPermissionDependencyResponse[]
  departments: RbacDepartmentResponse[]
  users: RbacUserResponse[]
}

export interface RbacPermissionDependencyResponse {
  permissionId: number
  requiredPermissionId: number
}

export interface RbacPermissionGroupResponse {
  module: string
  permissions: RbacPermissionResponse[]
}

export interface RbacPermissionPackageResponse {
  id: number
  code: string
  name: string
  description?: string
  permissionIds: number[]
}

export interface RbacPermissionResponse {
  id: number
  parentId?: number
  code: string
  name: string
  module: string
  type: string
  routePath?: string
  description: string
  status: string
  riskLevel: string
  builtIn: boolean
}

export interface RbacRoleResponse {
  id: number
  code: string
  name: string
  description: string
  builtIn: boolean
  status: string
  userCount: number
  permissionIds: number[]
  dataScope: string
  dataScopeDepartmentIds: number[]
}

export interface RbacUserResponse {
  id: number
  username: string
  nickname: string
  email: string
  status: string
  roleIds: number[]
  roleCodes: string[]
  departmentIds: number[]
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

export interface RoleCopyRequest {
  code: string
  name: string
  description?: string
  copyPermissions?: boolean
  copyMembers?: boolean
}

export interface RoleCreateRequest {
  code: string
  name: string
  description?: string
  permissionIds?: number[]
}

export interface RoleDataScopeRequest {
  dataScope: string
  departmentIds: number[]
}

export interface RolePermissionsRequest {
  permissionIds: number[]
  confirmHighRisk?: boolean
}

export interface RoleStatusRequest {
  status: string
}

export interface RoleUpdateRequest {
  name: string
  description?: string
}

export interface SavedTravelPlanResponse {
  id: number
  ownerId: number
  departmentId?: number
  request: TripRequestResponse
  itinerary: ItineraryResponse
  mode: string
  createTime: string
}

export interface SecurityEventResponse {
  id: number
  eventType: string
  description: string
  clientIp?: string
  userAgent?: string
  createTime: string
}

export interface SendMessageRequest {
  content: string
}

export interface ShareResponse {
  shareToken: string
  shareUrl: string
}

export interface TransportResponse {
  mode: string
  fromCity: string
  toCity: string
  departTime: string
  arriveTime: string
  durationMinutes: number
  cost: number
  notes: string
}

export interface TravelPlanSummaryResponse {
  id: number
  ownerId: number
  departmentId?: number
  title: string
  destinations: string[]
  startDate: string
  days: number
  totalBudget: number
  mode: string
  createTime: string
}

export interface TripDayPlanResponse {
  dayNo: number
  date: string
  city: string
  intensity: string
  hotel: HotelResponse
  transport: TransportResponse
  items: TripItineraryItemResponse[]
  dayTips: string
}

export interface TripEvidenceRefResponse {
  source: string
  description: string
  fetchedAt: string
}

export interface TripItineraryItemResponse {
  id: number
  seq: number
  type: string
  title: string
  startTime: string
  endTime: string
  location: string
  cost: number
  fixed: boolean
  notes: string
}

export interface TripPlanRequest {
  message: string
}

export interface TripPlanResponse {
  request: TripRequestResponse
  itinerary: ItineraryResponse
  mode: string
  savedPlanId: number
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

export interface UserDataExportResponse {
  profile: UserResponse
  preferences: UserPreferencesResponse
  notificationPreferences: NotificationPreferencesResponse
  trips: SavedTravelPlanResponse[]
}

export interface UserDepartmentsRequest {
  departmentIds: number[]
}

export interface UserOverviewResponse {
  totalTrips: number
  upcomingTrips: number
  cities: number
  totalDays: number
  nextTrip?: TravelPlanSummaryResponse
  recentTrips: TravelPlanSummaryResponse[]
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
  avatarUrl: string
  bio: string
  role: string
  roles: string[]
  permissions: string[]
  status: string
  createTime: string
  lastLoginTime: string
}

export interface UserRolesRequest {
  roleIds: number[]
}

export interface UserSessionResponse {
  sessionId: string
  clientIp?: string
  userAgent?: string
  createTime: string
  lastSeenTime: string
  expiresAt: string
  current: boolean
}

export interface WarningResponse {
  code: string
  level: string
  dayNo: number
  message: string
}
