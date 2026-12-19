import { http } from '@/api/http'

interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
}

interface ApiErrorBody {
  code?: number
  message?: string
}

/** 一条客服消息。 */
export interface SupportMessageView {
  id: number
  conversationId: number
  senderId: number
  senderRole: 'USER' | 'ADMIN' | 'SYSTEM'
  content: string
  contentType: string
  clientMsgId?: string | null
  createTime?: string | null
}

/** 会话摘要，不含消息列表。 */
export interface SupportConversationView {
  id: number
  userId: number
  username: string
  nickname?: string
  status: 'OPEN' | 'CLOSED'
  assigneeId?: number | null
  /** 接待客服的显示名，未接入时为空；「客服已接入」提示用它 */
  assigneeName?: string | null
  unreadForUser: number
  unreadForAdmin: number
  lastMessageAt?: string | null
  lastMessage?: string | null
  /** 最后一条消息类型，STICKER 时 lastMessage 是表情 id */
  lastMessageType?: string | null
}

/** 后台会话列表的一页。 */
export interface SupportConversationPage {
  items: SupportConversationView[]
  total: number
  page: number
  size: number
}

/** 客服接口错误，页面据此提示而不是弹“网络错误”。 */
export class SupportApiError extends Error {
  readonly code: number

  constructor(message: string, code: number) {
    super(message)
    this.name = 'SupportApiError'
    this.code = code
  }
}

function unwrap<T>(response: ApiEnvelope<T>): T {
  if (response.code !== 0) {
    throw new SupportApiError(response.message || '请求失败', response.code)
  }
  return response.data
}

function toError(error: unknown): never {
  if (error instanceof SupportApiError) {
    throw error
  }
  const body = (error as { response?: { data?: ApiErrorBody } })?.response?.data
  if (body?.message) {
    throw new SupportApiError(body.message, body.code ?? -1)
  }
  throw new SupportApiError(error instanceof Error ? error.message : '客服服务暂时不可用', -1)
}

/** 取当前用户的客服会话，没有会自动新建。 */
export async function fetchMyConversation(): Promise<SupportConversationView> {
  try {
    const { data } = await http.get<ApiEnvelope<SupportConversationView>>(
      '/v1/support/conversation'
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}

/** 拉会话历史；afterId 用于断线重连后只补漏掉的消息。 */
export async function fetchSupportMessages(
  conversationId: number,
  afterId?: number,
  limit = 50
): Promise<SupportMessageView[]> {
  try {
    const { data } = await http.get<ApiEnvelope<SupportMessageView[]>>(
      `/v1/support/conversations/${conversationId}/messages`,
      { params: { afterId, limit } }
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}

/** 标记用户侧已读。 */
export async function markSupportRead(conversationId: number): Promise<void> {
  try {
    await http.post<ApiEnvelope<null>>(`/v1/support/conversations/${conversationId}/read`)
  } catch (error: unknown) {
    toError(error)
  }
}

/** 后台：会话列表。 */
export async function fetchSupportConversations(
  status?: string,
  page = 1,
  size = 20
): Promise<SupportConversationPage> {
  try {
    const { data } = await http.get<ApiEnvelope<SupportConversationPage>>(
      '/v1/admin/support/conversations',
      { params: { status, page, size } }
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}

/** 后台：拉某个会话的消息。 */
export async function fetchAdminSupportMessages(
  conversationId: number,
  afterId?: number,
  limit = 50
): Promise<SupportMessageView[]> {
  try {
    const { data } = await http.get<ApiEnvelope<SupportMessageView[]>>(
      `/v1/admin/support/conversations/${conversationId}/messages`,
      { params: { afterId, limit } }
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}

/** 后台：标记已读。 */
export async function markAdminSupportRead(conversationId: number): Promise<void> {
  try {
    await http.post<ApiEnvelope<null>>(`/v1/admin/support/conversations/${conversationId}/read`)
  } catch (error: unknown) {
    toError(error)
  }
}

/** 后台：接管会话。 */
export async function claimSupportConversation(
  conversationId: number
): Promise<SupportConversationView> {
  try {
    const { data } = await http.post<ApiEnvelope<SupportConversationView>>(
      `/v1/admin/support/conversations/${conversationId}/claim`
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}

/** 后台：退出接待。会话仍进行中，之后可以再接入。 */
export async function releaseSupportConversation(
  conversationId: number
): Promise<SupportConversationView> {
  try {
    const { data } = await http.post<ApiEnvelope<SupportConversationView>>(
      `/v1/admin/support/conversations/${conversationId}/release`
    )
    return unwrap(data)
  } catch (error) {
    return toError(error)
  }
}

/** 后台：结束会话。 */
export async function closeSupportConversation(
  conversationId: number
): Promise<SupportConversationView> {
  try {
    const { data } = await http.post<ApiEnvelope<SupportConversationView>>(
      `/v1/admin/support/conversations/${conversationId}/close`
    )
    return unwrap(data)
  } catch (error: unknown) {
    return toError(error)
  }
}
