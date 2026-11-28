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

export interface ApiResponseHealthResponse {
  code: number
  message: string
  data: HealthResponse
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

export interface ApiResponseListString {
  code: number
  message: string
  data: string[]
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

export interface ApiResponsePageResponseToolCallItemResponse {
  code: number
  message: string
  data: PageResponseToolCallItemResponse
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

export interface ApiResponseString {
  code: number
  message: string
  data: string
}

export interface ApiResponseToolCallEvidenceResponse {
  code: number
  message: string
  data: ToolCallEvidenceResponse
}

export interface ApiResponseToolResultAttractionDetail {
  code: number
  message: string
  data: ToolResultAttractionDetail
}

export interface ApiResponseToolResultListAttractionSummary {
  code: number
  message: string
  data: ToolResultListAttractionSummary
}

export interface ApiResponseToolResultListHotelItem {
  code: number
  message: string
  data: ToolResultListHotelItem
}

export interface ApiResponseToolResultListRestaurantItem {
  code: number
  message: string
  data: ToolResultListRestaurantItem
}

export interface ApiResponseToolResultListTransportOption {
  code: number
  message: string
  data: ToolResultListTransportOption
}

export interface ApiResponseToolResultReservationCheckResult {
  code: number
  message: string
  data: ToolResultReservationCheckResult
}

export interface ApiResponseToolResultRouteMatrix {
  code: number
  message: string
  data: ToolResultRouteMatrix
}

export interface ApiResponseToolResultWeatherForecast {
  code: number
  message: string
  data: ToolResultWeatherForecast
}

export interface ApiResponseTripPlanResponse {
  code: number
  message: string
  data: TripPlanResponse
}

export interface ApiResponseTripSourceResponse {
  code: number
  message: string
  data: TripSourceResponse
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

export interface AttractionDetail {
  attractionId?: number
  name?: string
  city?: string
  address?: string
  category?: string
  tags?: string[]
  latitude?: number
  longitude?: number
  ticketPrice?: number
  openInfo?: string
  suggestedHours?: number
  reservationRequired?: boolean
  reservationNote?: string
  closedNotice?: string
  visitDate?: string
  tips?: string[]
}

export interface AttractionDetailRequest {
  attractionId?: number
  visitDate?: string
}

export interface AttractionSearchRequest {
  city?: string
  date?: string
  styles?: string[]
  maxDurationHours?: number
  limit?: number
}

export interface AttractionSummary {
  attractionId?: number
  name?: string
  city?: string
  address?: string
  category?: string
  tags?: string[]
  latitude?: number
  longitude?: number
  ticketPrice?: number
  suggestedHours?: number
  openInfo?: string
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

export interface DailyWeather {
  date?: string
  summary?: string
  temperatureRange?: string
  lowTemperature?: number
  highTemperature?: number
  precipitationChance?: number
  windScale?: string
  outdoorFriendly?: boolean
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

export interface EvidenceItemResponse {
  id?: number
  refType?: string
  refId?: number
  toolCallId?: number
  sourceName?: string
  sourceUrl?: string
  queryTime?: string
  expiresAt?: string
  degraded?: boolean
  disclaimer?: string
}

export interface EvidenceResponse {
  source: string
  description: string
  fetchedAt: string
}

export interface GeoPoint {
  key?: string
  name?: string
  latitude?: number
  longitude?: number
}

export interface HealthResponse {
  service: string
  status: string
  time: string
}

export interface HotelItem {
  hotelId?: number
  name?: string
  city?: string
  location?: string
  pricePerNight?: number
  score?: number
  facilities?: string[]
  latitude?: number
  longitude?: number
  recommendReason?: string
  bookingUrl?: string
}

export interface HotelSearchRequest {
  city?: string
  location?: string
  checkIn?: string
  nights?: number
  maxPricePerNight?: number
  facilities?: string[]
  limit?: number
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

export interface MatrixEntry {
  originKey?: string
  destinationKey?: string
  distanceMeters?: number
  durationMinutes?: number
  reachable?: boolean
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

export interface PageResponseToolCallItemResponse {
  items?: ToolCallItemResponse[]
  total?: number
  page?: number
  size?: number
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

export interface ReservationCheckRequest {
  attractionId?: number
  visitDate?: string
  visitorCount?: number
  hasIdCard?: boolean
}

export interface ReservationCheckResult {
  attractionId?: number
  attractionName?: string
  visitDate?: string
  visitable?: boolean
  reservationRequired?: boolean
  reservationChannel?: string
  reasons?: string[]
  notices?: string[]
}

export interface RestaurantItem {
  restaurantId?: number
  name?: string
  city?: string
  category?: string
  signatureDishes?: string[]
  address?: string
  latitude?: number
  longitude?: number
  pricePerPerson?: number
  score?: number
  dietaryTags?: string[]
}

export interface RestaurantSearchRequest {
  city?: string
  location?: string
  keyword?: string
  taste?: string
  dietary?: string[]
  anchorLatitude?: number
  anchorLongitude?: number
  maxDistanceMeters?: number
  maxPricePerPerson?: number
  limit?: number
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

export interface RouteMatrix {
  mode?: string
  entries?: MatrixEntry[]
}

export interface RouteMatrixRequest {
  origins?: GeoPoint[]
  destinations?: GeoPoint[]
  mode?: string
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

export interface ToolCallEvidenceResponse {
  toolCallId?: number
  items?: EvidenceItemResponse[]
  total?: number
}

export interface ToolCallItemResponse {
  id?: number
  toolName?: string
  userId?: number
  conversationId?: number
  messageId?: number
  requestParam?: unknown
  status?: string
  costMs?: number
  degraded?: boolean
  degradeReason?: string
  errorMessage?: string
  createTime?: string
}

export interface ToolProvenance {
  sourceName?: string
  sourceUrl?: string
  queryTime?: string
  expiresAt?: string
  degraded?: boolean
  degradeReason?: "NONE" | "TIMEOUT" | "CIRCUIT_OPEN" | "RATE_LIMITED" | "SOURCE_ERROR" | "NOT_CONFIGURED" | "STALE_CACHE"
  disclaimer?: string
}

export interface ToolResultAttractionDetail {
  data?: AttractionDetail
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultListAttractionSummary {
  data?: AttractionSummary[]
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultListHotelItem {
  data?: HotelItem[]
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultListRestaurantItem {
  data?: RestaurantItem[]
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultListTransportOption {
  data?: TransportOption[]
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultReservationCheckResult {
  data?: ReservationCheckResult
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultRouteMatrix {
  data?: RouteMatrix
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface ToolResultWeatherForecast {
  data?: WeatherForecast
  provenance?: ToolProvenance
  warnings?: string[]
  degraded?: boolean
}

export interface TransportOption {
  transportType?: string
  code?: string
  operator?: string
  fromStation?: string
  toStation?: string
  departTime?: string
  arriveTime?: string
  durationMinutes?: number
  lowestPrice?: number
  seatClass?: string
  transferCount?: number
}

export interface TransportSearchRequest {
  fromCity?: string
  toCity?: string
  date?: string
  transportType?: string
  sortBy?: string
  maxResults?: number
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

export interface TripSourceResponse {
  tripId?: number
  items?: EvidenceItemResponse[]
  total?: number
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

export interface WeatherForecast {
  city?: string
  days?: DailyWeather[]
  dressingAdvice?: string
  rainTips?: string[]
  severeAlerts?: string[]
}

export interface WeatherRequest {
  city?: string
  startDate?: string
  endDate?: string
}
