/**
 * 本文件由 scripts/gen-api-types.mjs 从 docs/openapi.json 自动生成，请勿手动修改。
 * 重新生成：npm run gen:api
 */
export interface AgentItineraryResponse {
  runId?: string
  status?: string
  itinerary?: JsonNode
  error?: string
  errorCode?: number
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

export interface Answer {
  field: string
  value: string
}

export interface ApiResponseAgentItineraryResponse {
  code: number
  message: string
  data: AgentItineraryResponse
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

export interface ApiResponseHealthResponse {
  code: number
  message: string
  data: HealthResponse
}

export interface ApiResponseString {
  code: number
  message: string
  data: string
}

export interface GenerateTripRequest {
  query: string
  conversationId?: string
}

export interface HealthResponse {
  service: string
  status: string
  time: string
}

export type JsonNode = unknown

export interface ResumeAgentRunRequest {
  answers: Answer[]
}

export interface SseEmitter {
  timeout?: number
}
