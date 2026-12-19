import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import {
  fetchAdminSupportMessages,
  fetchSupportConversations,
  markAdminSupportRead,
  type SupportConversationView,
  type SupportMessageView
} from '@/api/support'
import { createSupportChatClient, type SupportChatClientOptions } from '@/realtime/supportChat'
import { useAuthStore } from '@/stores/auth'
import AdminSupportView from '@/views/AdminSupportView.vue'

vi.mock('@/api/support', () => ({
  fetchSupportConversations: vi.fn(),
  fetchAdminSupportMessages: vi.fn(),
  markAdminSupportRead: vi.fn(),
  claimSupportConversation: vi.fn(),
  releaseSupportConversation: vi.fn(),
  closeSupportConversation: vi.fn()
}))

vi.mock('@/realtime/supportChat', () => ({
  createSupportChatClient: vi.fn()
}))

vi.mock('@/auth/tokenStorage', () => ({
  getAccessToken: () => 'token-123'
}))

const mockedList = vi.mocked(fetchSupportConversations)
const mockedMessages = vi.mocked(fetchAdminSupportMessages)
const mockedRead = vi.mocked(markAdminSupportRead)
const mockedCreateClient = vi.mocked(createSupportChatClient)

/** 捕获 admin 页传给实时客户端的回调，用于模拟断线/重连。 */
let captured: SupportChatClientOptions | null = null

const CONVERSATION: SupportConversationView = {
  id: 11,
  userId: 5,
  username: 'demo',
  nickname: '演示用户',
  status: 'OPEN',
  assigneeId: 1,
  assigneeName: '本地管理员',
  unreadForUser: 0,
  unreadForAdmin: 2,
  lastMessageAt: '2026-12-19 10:00:00',
  lastMessage: '在吗',
  lastMessageType: 'TEXT'
}

function message(id: number, content: string): SupportMessageView {
  return {
    id,
    conversationId: 11,
    senderId: 5,
    senderRole: 'USER',
    content,
    contentType: 'TEXT',
    createTime: '2026-12-19 10:00:00'
  }
}

async function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.user = {
    id: 1,
    username: 'admin',
    nickname: '本地管理员',
    email: '',
    phone: '',
    avatarUrl: '',
    bio: '',
    role: 'ADMIN',
    roles: ['ADMIN'],
    permissions: [],
    status: 'ACTIVE',
    createTime: '',
    lastLoginTime: ''
  } as never
  const wrapper = mount(AdminSupportView, { global: { plugins: [pinia] } })
  await flushPromises()
  return wrapper
}

describe('AdminSupportView 断线重连补拉', () => {
  beforeEach(() => {
    captured = null
    mockedList.mockReset().mockResolvedValue({ items: [CONVERSATION], total: 1, page: 1, size: 10 })
    mockedMessages.mockReset()
    mockedRead.mockReset().mockResolvedValue(undefined)
    mockedCreateClient.mockReset().mockImplementation((options) => {
      captured = options
      return {
        send: vi.fn(() => true),
        disconnect: vi.fn(),
        isConnected: () => true
      }
    })
  })

  it('重连后按最后一条消息 id 补拉当前会话，并刷新会话列表', async () => {
    mockedMessages
      .mockResolvedValueOnce([message(1, '第一条')])
      .mockResolvedValueOnce([message(2, '断线期间发的')])

    const wrapper = await mountView()

    // 点开一个会话：首次拉历史不带游标
    await wrapper.get('.conv-item').trigger('click')
    await flushPromises()
    expect(mockedMessages).toHaveBeenCalledWith(11, undefined, 50)
    expect(wrapper.text()).toContain('第一条')

    mockedList.mockClear()

    // 断线后再连上：推送不补历史，页面要自己按 afterId 对齐
    captured?.onStatus?.(false)
    captured?.onStatus?.(true)
    await flushPromises()

    expect(mockedMessages).toHaveBeenLastCalledWith(11, 1, 50)
    expect(mockedList).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('断线期间发的')
    // 补拉到的用户消息顺手标已读
    expect(mockedRead).toHaveBeenCalledWith(11)

    wrapper.unmount()
  })

  it('没选中会话时重连只刷新列表，不拉任何会话的消息', async () => {
    mockedMessages.mockResolvedValue([])
    const wrapper = await mountView()

    mockedList.mockClear()
    captured?.onStatus?.(true)
    await flushPromises()

    expect(mockedMessages).not.toHaveBeenCalled()
    expect(mockedList).toHaveBeenCalledTimes(1)

    wrapper.unmount()
  })
})
