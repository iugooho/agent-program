<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, nextTick, ref } from 'vue'

import {
  claimSupportConversation,
  closeSupportConversation,
  releaseSupportConversation,
  fetchAdminSupportMessages,
  fetchSupportConversations,
  markAdminSupportRead,
  type SupportConversationView,
  type SupportMessageView
} from '@/api/support'
import { createSupportChatClient, type SupportChatClient } from '@/realtime/supportChat'
import { getAccessToken } from '@/auth/tokenStorage'
import { SUPPORT_STICKERS, previewOf, stickerLabel, stickerSrc } from '@/components/supportStickers'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

const PAGE_SIZE = 10

const conversations = ref<SupportConversationView[]>([])
const total = ref(0)
const page = ref(1)
const statusFilter = ref<'OPEN' | 'CLOSED' | ''>('OPEN')
const listLoading = ref(false)
const listError = ref('')

const selected = ref<SupportConversationView | null>(null)
const messages = ref<SupportMessageView[]>([])
const detailLoading = ref(false)
/** 实时连接三态：正在连 / 已连上 / 断了；断线时不能再显示“已连接”。 */
const connection = ref<'connecting' | 'online' | 'offline'>('connecting')
const sending = ref(false)
const draft = ref('')
const actionError = ref('')
const showStickers = ref(false)

const listEl = ref<HTMLElement | null>(null)
let client: SupportChatClient | null = null
let lastMessageId = 0
let pendingMsgId: string | null = null

const selectedId = computed(() => selected.value?.id ?? null)
const connectionText = computed(() => {
  if (connection.value === 'online') {
    return '实时已连接'
  }
  return connection.value === 'connecting' ? '连接中…' : '实时未连接'
})
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))
const selectedClosed = computed(() => selected.value?.status === 'CLOSED')
/** 只有自己接入的会话才能发言：未接入 / 别人接入 / 已结束都锁输入框。 */
const canReply = computed(
  () =>
    !!selected.value &&
    selected.value.status === 'OPEN' &&
    selected.value.assigneeId === (auth.user?.id ?? 0)
)
const replyLockedHint = computed(() => {
  if (!selected.value) {
    return ''
  }
  if (selectedClosed.value) {
    return '会话已结束，无法继续回复。'
  }
  if (!selected.value.assigneeId) {
    return '请先点击右上角「接入对话」，之后才能回复用户。'
  }
  if (!canReply.value) {
    return `${selected.value.assigneeName || '其他客服'} 已接入该会话，你无法回复。`
  }
  return ''
})

async function loadList(reset = false): Promise<void> {
  if (reset) {
    page.value = 1
  }
  listLoading.value = true
  listError.value = ''
  try {
    const result = await fetchSupportConversations(
      statusFilter.value || undefined,
      page.value,
      PAGE_SIZE
    )
    conversations.value = result.items
    total.value = result.total
  } catch (error) {
    listError.value = error instanceof Error ? error.message : '会话列表加载失败'
  } finally {
    listLoading.value = false
  }
}

function sortAndMerge(view: SupportConversationView): void {
  const rest = conversations.value.filter((item) => item.id !== view.id)
  // 关掉的会话在“进行中”筛选里应该消失
  if (statusFilter.value && view.status !== statusFilter.value) {
    conversations.value = rest
    total.value = Math.max(0, total.value - 1)
    return
  }
  conversations.value = [view, ...rest].sort((a, b) => {
    const left = a.lastMessageAt ?? ''
    const right = b.lastMessageAt ?? ''
    return right.localeCompare(left)
  })
}

async function openConversation(view: SupportConversationView): Promise<void> {
  selected.value = view
  messages.value = []
  lastMessageId = 0
  draft.value = ''
  actionError.value = ''
  detailLoading.value = true
  try {
    const history = await fetchAdminSupportMessages(view.id, undefined, 50)
    messages.value = history
    lastMessageId = history.length ? history[history.length - 1].id : 0
    void scrollToBottom()
    await markAdminSupportRead(view.id)
    view.unreadForAdmin = 0
  } catch (error) {
    actionError.value = error instanceof Error ? error.message : '消息加载失败'
  } finally {
    detailLoading.value = false
  }
}

/** 新消息只追到当前会话，别的会话只更新列表摘要。 */
function mergeMessages(incoming: SupportMessageView[]): void {
  if (!incoming.length) {
    return
  }
  const seen = new Set(messages.value.map((item) => item.id))
  const fresh = incoming.filter((item) => !seen.has(item.id))
  if (!fresh.length) {
    return
  }
  messages.value = [...messages.value, ...fresh].sort((a, b) => a.id - b.id)
  lastMessageId = Math.max(lastMessageId, ...fresh.map((item) => item.id))
  if (pendingMsgId && fresh.some((item) => item.clientMsgId === pendingMsgId)) {
    pendingMsgId = null
    sending.value = false
  }
  void scrollToBottom()
}

async function scrollToBottom(): Promise<void> {
  await nextTick()
  const el = listEl.value
  if (el) {
    el.scrollTop = el.scrollHeight
  }
}

/**
 * 断线期间后端不会补推：重连成功后按 afterId 补拉当前会话的漏消息，并刷新一次会话列表。
 */
async function resyncAfterReconnect(): Promise<void> {
  const target = selected.value
  if (target) {
    try {
      const missed = await fetchAdminSupportMessages(
        target.id,
        lastMessageId > 0 ? lastMessageId : undefined,
        50
      )
      if (selected.value?.id === target.id) {
        mergeMessages(missed)
        if (missed.some((item) => item.senderRole === 'USER')) {
          await markAdminSupportRead(target.id)
        }
      }
    } catch (error) {
      actionError.value = error instanceof Error ? error.message : '重连后补拉消息失败'
    }
  }
  await loadList()
}

function connect(): void {
  if (client) {
    return
  }
  // 没 token 时客户端是空壳，不会有任何状态回调，直接算未连接
  if (!getAccessToken()) {
    connection.value = 'offline'
    return
  }
  connection.value = 'connecting'
  client = createSupportChatClient({
    admin: true,
    onMessage: (message) => {
      if (message.conversationId === selectedId.value) {
        mergeMessages([message])
        if (message.senderRole === 'USER') {
          void markAdminSupportRead(message.conversationId)
        }
      }
    },
    onConversation: (view) => sortAndMerge(view),
    onStatus: (value) => {
      connection.value = value ? 'online' : 'offline'
      if (value) {
        void resyncAfterReconnect()
      }
    },
    onError: (message) => {
      actionError.value = message
      sending.value = false
      pendingMsgId = null
    }
  })
}

/**
 * 发一条消息，文字和表情共用，只差 contentType。
 *
 * @param content 正文；表情是表情 id
 * @param contentType TEXT / STICKER
 */
async function dispatch(content: string, contentType: 'TEXT' | 'STICKER'): Promise<boolean> {
  const target = selected.value
  if (!content || !target || sending.value || !canReply.value) {
    return false
  }
  if (contentType === 'TEXT' && content.length > 2000) {
    actionError.value = '单条消息不能超过 2000 字'
    return false
  }
  if (!client || !client.isConnected()) {
    actionError.value = '实时连接未建立，暂时无法发送'
    return false
  }
  actionError.value = ''
  const clientMsgId = newClientMsgId()
  const ok = client.send({ conversationId: target.id, content, contentType, clientMsgId })
  if (!ok) {
    actionError.value = '实时连接未建立，暂时无法发送'
    return false
  }
  pendingMsgId = clientMsgId
  sending.value = true
  window.setTimeout(() => {
    if (pendingMsgId === clientMsgId) {
      pendingMsgId = null
      sending.value = false
    }
  }, 6000)
  return true
}

async function send(): Promise<void> {
  const content = draft.value.trim()
  if (!content) {
    return
  }
  draft.value = ''
  const ok = await dispatch(content, 'TEXT')
  if (!ok) {
    draft.value = content
  }
}

async function sendSticker(id: string): Promise<void> {
  showStickers.value = false
  await dispatch(id, 'STICKER')
}

function newClientMsgId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID()
  }
  return `${Date.now()}-${Math.random().toString(16).slice(2, 10)}`
}

async function claim(): Promise<void> {
  const target = selected.value
  if (!target) {
    return
  }
  actionError.value = ''
  try {
    const view = await claimSupportConversation(target.id)
    selected.value = view
    sortAndMerge(view)
  } catch (error) {
    actionError.value = error instanceof Error ? error.message : '接管失败'
  }
}

async function releaseConversation(): Promise<void> {
  const target = selected.value
  if (!target) {
    return
  }
  actionError.value = ''
  try {
    const view = await releaseSupportConversation(target.id)
    selected.value = view
    sortAndMerge(view)
  } catch (error) {
    actionError.value = error instanceof Error ? error.message : '退出接待失败'
  }
}

async function closeConversation(): Promise<void> {
  const target = selected.value
  if (!target) {
    return
  }
  actionError.value = ''
  try {
    const view = await closeSupportConversation(target.id)
    selected.value = view
    sortAndMerge(view)
  } catch (error) {
    actionError.value = error instanceof Error ? error.message : '结束会话失败'
  }
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

function timeOf(value?: string | null): string {
  if (!value) {
    return ''
  }
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) {
    return value.slice(5, 16)
  }
  const pad = (input: number) => String(input).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function changePage(next: number): void {
  if (next < 1 || next > totalPages.value) {
    return
  }
  page.value = next
  void loadList()
}

onMounted(() => {
  void loadList(true)
  connect()
})

onBeforeUnmount(() => {
  client?.disconnect()
  client = null
})
</script>

<template>
  <section class="support-admin">
    <header class="page-head">
      <div>
        <h1>在线客服</h1>
        <p class="sub">普通用户发来的咨询都在这里，实时到达。共 {{ total }} 条会话。</p>
      </div>
      <div class="head-actions">
        <span class="conn" :class="connection">{{ connectionText }}</span>
        <select v-model="statusFilter" class="filter" @change="loadList(true)">
          <option value="OPEN">进行中</option>
          <option value="CLOSED">已结束</option>
          <option value="">全部</option>
        </select>
        <button class="ghost" type="button" :disabled="listLoading" @click="loadList()">
          刷新
        </button>
      </div>
    </header>

    <div class="layout">
      <aside class="conv-panel">
        <p v-if="listLoading" class="hint">加载中…</p>
        <p v-else-if="listError" class="hint error">{{ listError }}</p>
        <p v-else-if="!conversations.length" class="hint">暂无会话</p>
        <ul v-else class="conv-list">
          <li
            v-for="item in conversations"
            :key="item.id"
            class="conv-item"
            :class="{ active: item.id === selectedId }"
            @click="openConversation(item)"
          >
            <div class="conv-line">
              <span class="conv-name">{{ item.nickname || item.username }}</span>
              <span class="conv-time">{{ timeOf(item.lastMessageAt) }}</span>
            </div>
            <div class="conv-line">
              <span class="conv-last">{{
                previewOf(item.lastMessage, item.lastMessageType) || '（暂无消息）'
              }}</span>
              <span v-if="item.unreadForAdmin > 0" class="conv-unread">{{
                item.unreadForAdmin
              }}</span>
            </div>
            <div class="conv-tags">
              <span class="tag" :class="item.status === 'OPEN' ? 'open' : 'closed'">
                {{ item.status === 'OPEN' ? '进行中' : '已结束' }}
              </span>
              <span v-if="item.assigneeId" class="tag assignee">
                {{ item.assigneeName || '已接入' }}
              </span>
            </div>
          </li>
        </ul>

        <div class="pager">
          <button
            class="ghost small"
            type="button"
            :disabled="page <= 1"
            @click="changePage(page - 1)"
          >
            上一页
          </button>
          <span class="pager-text">{{ page }} / {{ totalPages }}</span>
          <button
            class="ghost small"
            type="button"
            :disabled="page >= totalPages"
            @click="changePage(page + 1)"
          >
            下一页
          </button>
        </div>
      </aside>

      <main class="chat-panel">
        <template v-if="selected">
          <header class="chat-head">
            <div class="chat-title">
              <strong>{{ selected.nickname || selected.username }}</strong>
              <span class="chat-sub"
                >#{{ selected.id }} · {{ selected.status === 'OPEN' ? '进行中' : '已结束' }}</span
              >
            </div>
            <div class="chat-actions">
              <button
                v-if="selected.status === 'OPEN' && !selected.assigneeId"
                class="ghost small"
                type="button"
                @click="claim"
              >
                接入对话
              </button>
              <span v-else-if="selected.assigneeId" class="chat-sub">
                客服 {{ selected.assigneeName || '' }} 已接入
              </span>
              <button
                v-if="canReply"
                class="ghost small"
                type="button"
                @click="releaseConversation"
              >
                退出接待
              </button>
              <button v-if="canReply" class="danger small" type="button" @click="closeConversation">
                结束对话
              </button>
            </div>
          </header>

          <div ref="listEl" class="msg-list">
            <p v-if="detailLoading" class="hint">加载中…</p>
            <p v-else-if="!messages.length" class="hint">用户还没发消息</p>
            <template v-for="message in messages" :key="message.id">
              <!-- 接入 / 退出提示：居中一行小字 -->
              <p v-if="message.senderRole === 'SYSTEM'" class="sys-notice">{{ message.content }}</p>
              <div v-else class="msg-row" :class="{ mine: message.senderRole === 'ADMIN' }">
                <div
                  class="bubble"
                  :class="{ 'bubble-sticker': message.contentType === 'STICKER' }"
                >
                  <img
                    v-if="message.contentType === 'STICKER' && stickerSrc(message.content)"
                    class="sticker"
                    :src="stickerSrc(message.content) ?? ''"
                    :alt="stickerLabel(message.content) ?? '表情'"
                  />
                  <p v-else class="bubble-text">{{ message.content }}</p>
                  <span class="bubble-time">{{ timeOf(message.createTime) }}</span>
                </div>
              </div>
            </template>
            <p v-if="sending" class="hint">发送中…</p>
          </div>

          <p v-if="replyLockedHint" class="notice">{{ replyLockedHint }}</p>
          <p v-if="actionError" class="notice error">{{ actionError }}</p>

          <footer class="composer">
            <button
              class="sticker-btn"
              type="button"
              :class="{ active: showStickers }"
              aria-label="表情"
              :disabled="!canReply"
              @click="showStickers = !showStickers"
            >
              ☺
            </button>
            <textarea
              v-model="draft"
              class="composer-input"
              rows="2"
              maxlength="2000"
              :disabled="!canReply"
              :placeholder="
                canReply ? '回复用户，Enter 发送，Shift+Enter 换行' : '接入对话后才能回复'
              "
              @keydown="onKeydown"
            />
            <button
              class="primary"
              type="button"
              :disabled="!canReply || sending || !draft.trim()"
              @click="send"
            >
              发送
            </button>
          </footer>

          <div v-if="showStickers" class="sticker-sheet">
            <button
              v-for="sticker in SUPPORT_STICKERS"
              :key="sticker.id"
              class="sticker-item"
              type="button"
              :title="sticker.label"
              :disabled="!canReply"
              @click="sendSticker(sticker.id)"
            >
              <img class="sticker-thumb" :src="stickerSrc(sticker.id) ?? ''" :alt="sticker.label" />
            </button>
          </div>
        </template>
        <div v-else class="empty">选择左侧会话开始回复</div>
      </main>
    </div>
  </section>
</template>

<style scoped>
.support-admin {
  padding: 24px 28px 28px;
  color: #0f172a;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.page-head h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
}

.sub {
  margin: 6px 0 0;
  font-size: 12px;
  color: #64748b;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.conn {
  font-size: 12px;
  color: #94a3b8;
}

.conn.online {
  color: #16a34a;
}

.conn.offline {
  color: #dc2626;
}

.filter {
  height: 32px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid #e2e8f0;
  background: #fff;
  font-size: 12px;
  color: #0f172a;
}

.ghost,
.primary,
.danger {
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: 12px;
  cursor: pointer;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #334155;
}

.ghost:hover {
  border-color: #93c5fd;
  color: #1d4ed8;
}

.primary {
  background: #2563eb;
  border-color: #2563eb;
  color: #fff;
}

.primary:disabled {
  background: #cbd5e1;
  border-color: #cbd5e1;
  cursor: not-allowed;
}

.danger {
  color: #b91c1c;
  border-color: #fecaca;
  background: #fef2f2;
}

.small {
  height: 28px;
  padding: 0 10px;
}

.layout {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 16px;
  height: calc(100vh - 190px);
  min-height: 460px;
}

.conv-panel,
.chat-panel {
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 14px;
  overflow: hidden;
}

.conv-list {
  list-style: none;
  margin: 0;
  padding: 8px;
  flex: 1;
  overflow-y: auto;
}

.conv-item {
  padding: 10px 10px 8px;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.14s ease;
}

.conv-item:hover {
  background: #f8fafc;
}

.conv-item.active {
  background: #eff6ff;
}

.conv-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.conv-name {
  font-size: 13px;
  font-weight: 600;
}

.conv-time {
  font-size: 11px;
  color: #94a3b8;
}

.conv-last {
  flex: 1;
  font-size: 12px;
  color: #64748b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conv-unread {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 9px;
  background: #ef4444;
  color: #fff;
  font-size: 11px;
  line-height: 18px;
  text-align: center;
}

.conv-tags {
  display: flex;
  gap: 6px;
  margin-top: 6px;
}

.tag {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10px;
}

.tag.open {
  background: #dcfce7;
  color: #15803d;
}

.tag.closed {
  background: #e2e8f0;
  color: #475569;
}

.tag.assignee {
  background: #e0f2fe;
  color: #0369a1;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  border-top: 1px solid #e2e8f0;
}

.pager-text {
  font-size: 11px;
  color: #64748b;
}

.chat-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  border-bottom: 1px solid #e2e8f0;
}

.chat-title {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.chat-sub {
  font-size: 11px;
  color: #94a3b8;
}

.chat-actions {
  display: flex;
  gap: 8px;
}

.msg-list {
  flex: 1;
  overflow-y: auto;
  padding: 14px 16px;
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.msg-row {
  display: flex;
  justify-content: flex-start;
}

.msg-row.mine {
  justify-content: flex-end;
}

.bubble {
  max-width: 66%;
  padding: 8px 11px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid #e2e8f0;
}

.msg-row.mine .bubble {
  background: #2563eb;
  border-color: #2563eb;
  color: #fff;
}

.bubble-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}

.bubble-time {
  display: block;
  margin-top: 4px;
  font-size: 10px;
  color: #94a3b8;
  text-align: right;
}

.msg-row.mine .bubble-time {
  color: rgba(255, 255, 255, 0.72);
}

.sticker-btn {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #475569;
  font-size: 17px;
  line-height: 1;
  cursor: pointer;
}

.sticker-btn.active,
.sticker-btn:hover {
  border-color: #93c5fd;
  color: #1d4ed8;
  background: #eff6ff;
}

.sticker-sheet {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 8px;
  padding: 10px 12px 12px;
  border-top: 1px solid #e2e8f0;
  background: #fff;
}

.sticker-item {
  padding: 0;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #f8fafc;
  cursor: pointer;
  overflow: hidden;
  transition:
    transform 0.12s ease,
    border-color 0.12s ease;
}

.sticker-item:hover {
  transform: translateY(-1px);
  border-color: #93c5fd;
}

.sticker-item img {
  display: block;
  width: 100%;
  aspect-ratio: 1;
  object-fit: cover;
}

.bubble-sticker {
  padding: 4px;
  background: #fff !important;
  border-color: #e2e8f0 !important;
}

.sticker {
  display: block;
  width: 104px;
  height: 104px;
  border-radius: 10px;
  object-fit: cover;
}

.bubble-sticker .bubble-time {
  padding-right: 4px;
  color: #94a3b8 !important;
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 10px 12px 12px;
  border-top: 1px solid #e2e8f0;
}

.composer-input {
  flex: 1;
  resize: none;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 8px 10px;
  font-size: 13px;
  line-height: 1.5;
  font-family: inherit;
  outline: none;
}

.composer-input:focus {
  border-color: #93c5fd;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.hint {
  margin: 12px;
  font-size: 12px;
  color: #94a3b8;
  text-align: center;
}

/* 系统提示：XX 已接入对话 / XX 已退出对话 */
.sys-notice {
  margin: 10px 0;
  font-size: 11px;
  color: #94a3b8;
  text-align: center;
}

.hint.error {
  color: #b91c1c;
}

.notice {
  margin: 0;
  padding: 6px 16px;
  font-size: 11px;
  color: #b45309;
  background: #fffbeb;
  border-top: 1px solid #fde68a;
}

.notice.error {
  color: #b91c1c;
  background: #fef2f2;
  border-top-color: #fecaca;
}

.empty {
  flex: 1;
  display: grid;
  place-items: center;
  font-size: 13px;
  color: #94a3b8;
}
</style>
