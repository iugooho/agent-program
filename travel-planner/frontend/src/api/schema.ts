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

export interface AdminPageResponseAdminTripResponse {
  items: AdminTripResponse[]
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

export interface AdminPageResponseClientErrorLog {
  items: ClientErrorLog[]
  total: number
  page: number
  size: number
}

export interface AdminPageResponseLoginLog {
  items: LoginLog[]
  total: number
  page: number
  size: number
}

export interface AdminPageResponsePortraitUserResponse {
  items: PortraitUserResponse[]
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

export interface AdminTripDetailResponse {
  id: number
  ownerId: number
  ownerName: string
  mode: string
  departmentId?: number
  requestPayload: string
  itineraryPayload: string
  createTime: string
  updateTime: string
}

export interface AdminTripResponse {
  id: number
  ownerId: number
  ownerName: string
  mode: string
  payloadSize: number
  createTime: string
  updateTime: string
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

export interface AgentItineraryResponse {
  runId?: string
  status?: string
  itinerary?: JsonNode
  error?: string
  errorCode?: number
}

export interface AgentReplayView {
  trace?: AgentTraceView
  timeline?: AgentTraceView[]
  tripId?: string
  runId?: string
}

export interface AgentRunAcceptedResponse {
  runId: string
  tripId: string
  status: string
}

export interface AgentRunStatusResponse {
  runId: string
  tripId: string
  status: string
  errorCode: number
  message: string
}

export interface AgentTraceView {
  id?: number
  tripId?: string
  runId?: string
  kind?: string
  agentName?: string
  round?: number
  status?: string
  durationMs?: number
  outputDigest?: string
  outputText?: string
  errorMsg?: string
  eventId?: string
  seq?: number
  attempt?: number
  requestId?: string
  reasonCode?: string
  errorCode?: string
  createTime?: string
}

export interface Aggregate {
  statDate?: string
  tripCnt?: number
  conversationCnt?: number
}

export interface Answer {
  field: string
  value: string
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

export interface ApiResponseAdminPageResponseAdminTripResponse {
  code: number
  message: string
  data: AdminPageResponseAdminTripResponse
}

export interface ApiResponseAdminPageResponseAdminUserResponse {
  code: number
  message: string
  data: AdminPageResponseAdminUserResponse
}

export interface ApiResponseAdminPageResponseClientErrorLog {
  code: number
  message: string
  data: AdminPageResponseClientErrorLog
}

export interface ApiResponseAdminPageResponseLoginLog {
  code: number
  message: string
  data: AdminPageResponseLoginLog
}

export interface ApiResponseAdminPageResponsePortraitUserResponse {
  code: number
  message: string
  data: AdminPageResponsePortraitUserResponse
}

export interface ApiResponseAdminReviewResponse {
  code: number
  message: string
  data: AdminReviewResponse
}

export interface ApiResponseAdminTripDetailResponse {
  code: number
  message: string
  data: AdminTripDetailResponse
}

export interface ApiResponseAdminUserResponse {
  code: number
  message: string
  data: AdminUserResponse
}

export interface ApiResponseAgentItineraryResponse {
  code: number
  message: string
  data: AgentItineraryResponse
}

export interface ApiResponseAgentReplayView {
  code: number
  message: string
  data: AgentReplayView
}

export interface ApiResponseAgentRunAcceptedResponse {
  code: number
  message: string
  data: AgentRunAcceptedResponse
}

export interface ApiResponseAgentRunStatusResponse {
  code: number
  message: string
  data: AgentRunStatusResponse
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

export interface ApiResponseCorrectionResult {
  code: number
  message: string
  data: CorrectionResult
}

export interface ApiResponseDetailResponse {
  code: number
  message: string
  data: DetailResponse
}

export interface ApiResponseEmailCodeResponse {
  code: number
  message: string
  data: EmailCodeResponse
}

export interface ApiResponseEventIngestResponse {
  code: number
  message: string
  data: EventIngestResponse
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

export interface ApiResponseJsonNode {
  code: number
  message: string
  data: JsonNode
}

export interface ApiResponseKgEdgeView {
  code: number
  message: string
  data: KgEdgeView
}

export interface ApiResponseKgGraphPayload {
  code: number
  message: string
  data: KgGraphPayload
}

export interface ApiResponseKgNodeView {
  code: number
  message: string
  data: KgNodeView
}

export interface ApiResponseListAgentTraceView {
  code: number
  message: string
  data: AgentTraceView[]
}

export interface ApiResponseListCityFacet {
  code: number
  message: string
  data: CityFacet[]
}

export interface ApiResponseListEventView {
  code: number
  message: string
  data: EventView[]
}

export interface ApiResponseListItineraryVersionResponse {
  code: number
  message: string
  data: ItineraryVersionResponse[]
}

export interface ApiResponseListMapStringObject {
  code: number
  message: string
  data: (Record<string, unknown>)[]
}

export interface ApiResponseListPlanningSessionView {
  code: number
  message: string
  data: PlanningSessionView[]
}

export interface ApiResponseListProductLineView {
  code: number
  message: string
  data: ProductLineView[]
}

export interface ApiResponseListPromptConfigView {
  code: number
  message: string
  data: PromptConfigView[]
}

export interface ApiResponseListRankItem {
  code: number
  message: string
  data: RankItem[]
}

export interface ApiResponseListRbacAuditLogResponse {
  code: number
  message: string
  data: RbacAuditLogResponse[]
}

export interface ApiResponseListRuntimeAlertRow {
  code: number
  message: string
  data: RuntimeAlertRow[]
}

export interface ApiResponseListRuntimeEventView {
  code: number
  message: string
  data: RuntimeEventView[]
}

export interface ApiResponseListRuntimeGroupRow {
  code: number
  message: string
  data: RuntimeGroupRow[]
}

export interface ApiResponseListRuntimeRunSummary {
  code: number
  message: string
  data: RuntimeRunSummary[]
}

export interface ApiResponseListScheduledJobResponse {
  code: number
  message: string
  data: ScheduledJobResponse[]
}

export interface ApiResponseListSecurityEventResponse {
  code: number
  message: string
  data: SecurityEventResponse[]
}

export interface ApiResponseListStepPerf {
  code: number
  message: string
  data: StepPerf[]
}

export interface ApiResponseListString {
  code: number
  message: string
  data: string[]
}

export interface ApiResponseListSuggestion {
  code: number
  message: string
  data: Suggestion[]
}

export interface ApiResponseListSupportMessageView {
  code: number
  message: string
  data: SupportMessageView[]
}

export interface ApiResponseListSuspiciousIp {
  code: number
  message: string
  data: SuspiciousIp[]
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

export interface ApiResponseLogOverview {
  code: number
  message: string
  data: LogOverview
}

export interface ApiResponseManualRunResponse {
  code: number
  message: string
  data: ManualRunResponse
}

export interface ApiResponseMapStringLong {
  code: number
  message: string
  data: Record<string, number>
}

export interface ApiResponseMapStringObject {
  code: number
  message: string
  data: Record<string, unknown>
}

export interface ApiResponseMqStatus {
  code: number
  message: string
  data: MqStatus
}

export interface ApiResponseNotificationPreferencesResponse {
  code: number
  message: string
  data: NotificationPreferencesResponse
}

export interface ApiResponseOverview {
  code: number
  message: string
  data: Overview
}

export interface ApiResponsePageResponseToolCallItemResponse {
  code: number
  message: string
  data: PageResponseToolCallItemResponse
}

export interface ApiResponsePlanningHistoryView {
  code: number
  message: string
  data: PlanningHistoryView
}

export interface ApiResponsePoiDetail {
  code: number
  message: string
  data: PoiDetail
}

export interface ApiResponseProductLineView {
  code: number
  message: string
  data: ProductLineView
}

export interface ApiResponseProfileResponse {
  code: number
  message: string
  data: ProfileResponse
}

export interface ApiResponsePromptConfigView {
  code: number
  message: string
  data: PromptConfigView
}

export interface ApiResponseRbacDepartmentResponse {
  code: number
  message: string
  data: RbacDepartmentResponse
}

export interface ApiResponseRbacEffectivePermissionResponse {
  code: number
  message: string
  data: RbacEffectivePermissionResponse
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

export interface ApiResponseReplay {
  code: number
  message: string
  data: Replay
}

export interface ApiResponseRuntimeEventPage {
  code: number
  message: string
  data: RuntimeEventPage
}

export interface ApiResponseRuntimeEventView {
  code: number
  message: string
  data: RuntimeEventView
}

export interface ApiResponseSavedTravelPlanResponse {
  code: number
  message: string
  data: SavedTravelPlanResponse
}

export interface ApiResponseSearchResult {
  code: number
  message: string
  data: SearchResult
}

export interface ApiResponseSearchStatus {
  code: number
  message: string
  data: SearchStatus
}

export interface ApiResponseSegmentOverview {
  code: number
  message: string
  data: SegmentOverview
}

export interface ApiResponseShareResponse {
  code: number
  message: string
  data: ShareResponse
}

export interface ApiResponseSupportConversationPage {
  code: number
  message: string
  data: SupportConversationPage
}

export interface ApiResponseSupportConversationView {
  code: number
  message: string
  data: SupportConversationView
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

export interface ApiResponseTrend {
  code: number
  message: string
  data: Trend
}

export interface ApiResponseTripCreatedResponse {
  code: number
  message: string
  data: TripCreatedResponse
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

export interface BehaviorView {
  type?: string
  label?: string
  count?: number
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

export interface CityFacet {
  city?: string
  count?: number
}

export interface ClientErrorLog {
  id?: number
  userId?: number
  username?: string
  kind?: string
  message?: string
  source?: string
  route?: string
  stack?: string
  clientTime?: string
  createTime?: string
}

export interface ClientErrorRequest {
  kind: string
  message: string
  source?: string
  stack?: string
  route?: string
  line?: number
  column?: number
  clientTime?: string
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
  tripId?: number
  messageCount: number
  lastMessagePreview: string
  lastMessageTime?: string
  createTime: string
  updateTime: string
}

export interface CorrectionResult {
  original?: string
  corrected?: boolean
  suggestion?: string
  reason?: string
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

export interface DetailResponse {
  user?: PortraitUserResponse
  behaviors?: BehaviorView[]
  events?: EventView[]
  generatedAt?: string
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

export interface EventIngestRequest {
  events: EventItem[]
}

export interface EventIngestResponse {
  accepted?: number
  receivedAt?: string
}

export interface EventItem {
  type: string
  targetType: string
  targetId: string
  targetName?: string
  dwellMs?: number
  clientTime?: string
}

export interface EventView {
  type?: string
  label?: string
  targetType?: string
  targetId?: string
  targetName?: string
  dwellMs?: number
  createTime?: string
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

export interface GenerateTripRequest {
  query: string
  conversationId?: string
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

export interface HotelResponse {
  name: string
  address: string
  nightlyCost: number
  checkInDate: string
  checkOutDate: string
  notes: string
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

export type JsonNode = unknown

export interface KgEdgeUpsertRequest {
  sourceKey: string
  targetKey: string
  relation?: string
  weight?: number
  km?: number
  description?: string
}

export interface KgEdgeView {
  edgeKey?: string
  sourceKey?: string
  targetKey?: string
  relation?: string
  weight?: number
  km?: number
  description?: string
  source?: string
}

export interface KgGraphPayload {
  nodes?: KgNodeView[]
  edges?: KgEdgeView[]
  totalNodes?: number
  totalEdges?: number
  types?: Record<string, number>
}

export interface KgNodeUpsertRequest {
  nodeKey?: string
  name: string
  type?: string
  province?: string
  city?: string
  district?: string
  lat?: number
  lng?: number
  description?: string
  aliases?: string[]
}

export interface KgNodeView {
  nodeKey?: string
  name?: string
  type?: string
  province?: string
  city?: string
  district?: string
  lat?: number
  lng?: number
  degree?: number
  description?: string
  aliases?: string[]
  source?: string
}

export interface LogOverview {
  audit?: TableStat
  login?: TableStat
  runtime?: TableStat
  error?: TableStat
  trend?: TrendPoint[]
  suspiciousIps?: SuspiciousIp[]
}

export interface LoginLog {
  id?: number
  userId?: number
  username?: string
  eventType?: string
  description?: string
  clientIp?: string
  userAgent?: string
  createTime?: string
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

export interface MatrixEntry {
  originKey?: string
  destinationKey?: string
  distanceMeters?: number
  durationMinutes?: number
  reachable?: boolean
}

export interface MqStatus {
  enabled?: boolean
  queue?: string
  deadLetterQueue?: string
  ready?: number
  consumers?: number
  deadLetterCount?: number
  published?: number
  fallbackToDb?: number
  failed?: number
  consumed?: number
  dropped?: number
  breakerOpen?: boolean
  connected?: boolean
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
  onlineUsers?: number
}

export interface PageResponseToolCallItemResponse {
  items?: ToolCallItemResponse[]
  total?: number
  page?: number
  size?: number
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
  moduleKey: string
  action: string
  name: string
  type: string
  parentId?: number
  routePath?: string
  riskLevel?: string
  description?: string
}

export interface PlanningHistoryView {
  conversationId?: number
  tripId?: string
  latestRunId?: string
  messages?: PlanningMessageView[]
}

export interface PlanningMessageView {
  id?: number
  role?: string
  content?: string
  status?: string
  createTime?: string
}

export interface PlanningProgressResponse {
  tripId?: number
  stage?: string
  stageLabel?: string
  status?: string
  statusLabel?: string
  percent?: number
  message?: string
  stages?: StageView[]
  updatedAt?: string
}

export interface PlanningSessionView {
  conversationId?: number
  threadId?: string
  tripId?: string
  title?: string
  latestRunId?: string
  messageCount?: number
  lastMessagePreview?: string
  lastMessageTime?: string
}

export interface PoiDetail {
  id?: number
  name?: string
  category?: string
  city?: string
  district?: string
  province?: string
  address?: string
  summary?: string
  detail?: string
  rating?: number
  price?: number
  priceUnit?: string
  tags?: string[]
  imageUrl?: string
  latitude?: number
  longitude?: number
  sourceName?: string
}

export interface PortraitUserResponse {
  userId?: number
  username?: string
  nickname?: string
  avatarUrl?: string
  totalEvents?: number
  recent7dEvents?: number
  lastEventAt?: string
  tags?: TagView[]
}

export interface ProductLineCommand {
  code?: string
  title?: string
  origin?: string
  cities?: string
  days?: number
  price?: number
  highlights?: string
  auditLog?: string
  operator?: string
}

export interface ProductLineStatusCommand {
  status?: string
  operator?: string
  auditLog?: string
}

export interface ProductLineView {
  id?: number
  code?: string
  title?: string
  origin?: string
  cities?: string
  days?: number
  price?: number
  highlights?: string
  status?: string
  auditLog?: string
  updateBy?: string
  updateTime?: string
}

export interface ProfileResponse {
  userId?: number
  totalEvents?: number
  recent7dEvents?: number
  tags?: TagView[]
  behaviors?: BehaviorView[]
  lastEventAt?: string
  generatedAt?: string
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

export interface PromptConfigView {
  configKey?: string
  styleTag?: string
  version?: number
  content?: string
  auditLog?: string
  updateBy?: string
  updateTime?: string
}

export interface PromptPublishCommand {
  styleTag?: string
  content?: string
  auditLog?: string
  operator?: string
}

export interface RankItem {
  name?: string
  value?: number
}

export interface RbacAssignedRoleResponse {
  id: number
  code: string
  name: string
  builtIn: boolean
  dataScope: string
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
  requestId?: string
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

export interface RbacEffectivePermissionResponse {
  userId: number
  username: string
  nickname: string
  roles: RbacAssignedRoleResponse[]
  permissionGroups: RbacPermissionGroupResponse[]
  permissionCount: number
}

export interface RbacOverviewResponse {
  roles: RbacRoleResponse[]
  permissionGroups: RbacPermissionGroupResponse[]
  permissionPackages: RbacPermissionPackageResponse[]
  permissionDependencies: RbacPermissionDependencyResponse[]
  departments: RbacDepartmentResponse[]
  users: RbacUserResponse[]
}

export interface RbacPackageApplyRequest {
  confirmHighRisk?: boolean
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
  moduleKey: string
  action: string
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

export interface Replay {
  replayed?: number
  remaining?: number
  enabled?: boolean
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

export interface ResumeAgentRunRequest {
  answers: Answer[]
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

export interface ReworkItineraryRequest {
  days: (Record<string, unknown>)[]
  hotel?: Record<string, unknown>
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

export interface RuntimeAlertRow {
  toolName?: string
  reasonCode?: string
  abnormalCount?: number
  degradedCount?: number
  failedCount?: number
  lastTime?: string
}

export interface RuntimeEventPage {
  items?: RuntimeEventView[]
  total?: number
  page?: number
  size?: number
}

export interface RuntimeEventView {
  id?: number
  eventId?: string
  eventSource?: string
  eventType?: string
  status?: string
  runId?: string
  tripId?: string
  userId?: number
  traceId?: number
  toolCallId?: number
  requestId?: string
  agentName?: string
  toolName?: string
  round?: number
  seq?: number
  attempt?: number
  reasonCode?: string
  reasonText?: string
  errorCode?: string
  sourceName?: string
  fallbackAction?: string
  city?: string
  adcode?: string
  durationMs?: number
  detail?: string
  createTime?: string
}

export interface RuntimeGroupRow {
  groupKey?: string
  totalCount?: number
  degradedCount?: number
  failedCount?: number
  avgDurationMs?: number
}

export interface RuntimeRunSummary {
  runId?: string
  tripId?: string
  userId?: number
  startTime?: string
  lastTime?: string
  eventCount?: number
  degradedCount?: number
  failedCount?: number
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

export interface ScheduledJobResponse {
  key?: string
  target?: string
  trigger?: string
  lastStatus?: string
  lastFireTime?: string
  lastError?: string
  nextFireTime?: string
}

export interface SearchHit {
  id?: number
  title?: string
  city?: string
  summary?: string
  score?: number
  highlights?: Record<string, string[]>
  sourceName?: string
  degraded?: boolean
  category?: string
  price?: number
  rating?: number
  imageUrl?: string
}

export interface SearchRequest {
  keyword?: string
  city?: string
  tags?: string[]
  minPrice?: number
  maxPrice?: number
  page?: number
  size?: number
  mode?: string
  category?: string
  cursor?: string
}

export interface SearchResult {
  total?: number
  page?: number
  size?: number
  hits?: SearchHit[]
  corrected?: boolean
  correctedFrom?: string
  correctedTo?: string
  semantic?: boolean
  nextCursor?: string
}

export interface SearchStatus {
  available?: boolean
  semanticAvailable?: boolean
}

export interface SecurityEventResponse {
  id: number
  eventType: string
  description: string
  clientIp?: string
  userAgent?: string
  createTime: string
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

export interface SendMessageRequest {
  content: string
}

export interface ShareResponse {
  shareToken: string
  shareUrl: string
}

export interface SseEmitter {
  timeout?: number
}

export interface StageView {
  stage?: string
  stageLabel?: string
  status?: string
  statusLabel?: string
}

export interface StepPerf {
  step?: string
  count?: number
  avgMs?: number
}

export interface Suggestion {
  text?: string
  type?: string
  weight?: number
  city?: string
}

export interface SupportConversationPage {
  items?: SupportConversationView[]
  total?: number
  page?: number
  size?: number
}

export interface SupportConversationView {
  id?: number
  userId?: number
  username?: string
  nickname?: string
  status?: string
  assigneeId?: number
  assigneeName?: string
  unreadForUser?: number
  unreadForAdmin?: number
  lastMessageAt?: string
  lastMessage?: string
  lastMessageType?: string
}

export interface SupportMessageView {
  id?: number
  conversationId?: number
  senderId?: number
  senderRole?: string
  content?: string
  contentType?: string
  clientMsgId?: string
  createTime?: string
}

export interface SuspiciousIp {
  clientIp?: string
  failureCount?: number
  firstTime?: string
  lastTime?: string
  accounts?: string
}

export interface TableStat {
  total?: number
  today?: number
  todayIssues?: number
}

export interface TagView {
  name?: string
  targetType?: string
  score?: number
  percent?: number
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
  requestId?: string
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

export interface TripCreateRequest {
  message: string
}

export interface TripCreatedResponse {
  tripId?: number
  conversationId?: number
  title?: string
  progress?: PlanningProgressResponse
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

export interface UpdateUserStatusRequest {
  status: string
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
