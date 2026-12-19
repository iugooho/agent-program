<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'

import {
  fetchMyConversation,
  fetchSupportMessages,
  markSupportRead,
  type SupportConversationView,
  type SupportMessageView
} from '@/api/support'
import { createSupportChatClient, type SupportChatClient } from '@/realtime/supportChat'
import { getAccessToken } from '@/auth/tokenStorage'
import { SUPPORT_STICKERS, stickerLabel, stickerSrc } from '@/components/supportStickers'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

const open = ref(false)
const loading = ref(false)
const sending = ref(false)
/**
 * 实时连接的三态：正在连 / 已连上 / 断了。
 * 不能只用一个布尔——没连上时如果还写“已连接”，用户会以为消息发出去了，实际全丢。
 */
const connection = ref<'connecting' | 'online' | 'offline'>('connecting')
const conversation = ref<SupportConversationView | null>(null)
const messages = ref<SupportMessageView[]>([])
const draft = ref('')
const unread = ref(0)
const errorText = ref('')
const showStickers = ref(false)

const listEl = ref<HTMLElement | null>(null)
const inputEl = ref<HTMLTextAreaElement | null>(null)

let client: SupportChatClient | null = null
/** 已收到的最大消息 id，重连后按它拉增量，避免重复拉全量。 */
let lastMessageId = 0
/** 已提交但还没等到回推的 clientMsgId，收到就清掉“发送中”。 */
let pendingMsgId: string | null = null

const myId = computed(() => auth.user?.id ?? 0)
const closed = computed(() => conversation.value?.status === 'CLOSED')
const canSend = computed(() => draft.value.trim().length > 0 && !sending.value)
/** 顶部状态位文案：只有真的连上才说已连接，断线一律说未连接。 */
const connectionText = computed(() => {
  if (connection.value === 'online') {
    return '已连接'
  }
  return connection.value === 'connecting' ? '连接中…' : '未连接'
})
/** 会话已开但还没人接入：底部常驻「等待客服接入」。 */
const waitingAgent = computed(() => !closed.value && !conversation.value?.assigneeId)
const agentStateText = computed(() => {
  if (closed.value) {
    return '本轮会话已结束'
  }
  if (conversation.value?.assigneeId) {
    const name = conversation.value.assigneeName || '客服'
    return `客服 ${name} 正在为您服务`
  }
  return '等待客服接入…'
})

function timeOf(value?: string | null): string {
  if (!value) {
    return ''
  }
  // 后端返回 "2026-12-09 20:31:05"，只取时分
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) {
    return value.slice(11, 16)
  }
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}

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

/** 打开面板才算“已读”：接口里 openForUser 会顺手重置用户侧未读。 */
async function ensureConversation(): Promise<SupportConversationView | null> {
  if (conversation.value) {
    return conversation.value
  }
  loading.value = true
  errorText.value = ''
  try {
    const view = await fetchMyConversation()
    conversation.value = view
    const history = await fetchSupportMessages(view.id, undefined, 50)
    mergeMessages(history)
    void scrollToBottom()
    return view
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : '客服服务暂时不可用'
    return null
  } finally {
    loading.value = false
  }
}

function connect(): void {
  if (client || !myId.value) {
    return
  }
  // 没拿到 token 时客户端是个空壳，永远不会回调连接成功，直接判定为未连接
  if (!getAccessToken()) {
    connection.value = 'offline'
    return
  }
  connection.value = 'connecting'
  client = createSupportChatClient({
    userId: myId.value,
    onMessage: (message) => {
      mergeMessages([message])
      // 自己发的不算未读；面板没开也算未读，红点才会跳
      if (message.senderRole === 'ADMIN') {
        if (open.value) {
          void quietMarkRead()
        } else {
          unread.value += 1
        }
      }
    },
    onConversation: (view) => {
      if (conversation.value && conversation.value.id === view.id) {
        conversation.value = view
      }
    },
    onStatus: (value) => {
      connection.value = value ? 'online' : 'offline'
      if (value) {
        void pullMissed()
      }
    },
    onError: (message) => {
      errorText.value = message
      sending.value = false
      pendingMsgId = null
    }
  })
}

/** 断线期间后端不会补发，重连后按游标拉一次。 */
async function pullMissed(): Promise<void> {
  if (!conversation.value) {
    return
  }
  try {
    const missed = await fetchSupportMessages(conversation.value.id, lastMessageId || undefined, 50)
    mergeMessages(missed)
    if (open.value && missed.length) {
      void quietMarkRead()
    }
  } catch {
    // 拉增量失败不打扰用户，下次重连再补
  }
}

async function quietMarkRead(): Promise<void> {
  const id = conversation.value?.id
  if (!id) {
    return
  }
  try {
    await markSupportRead(id)
    if (conversation.value) {
      conversation.value = { ...conversation.value, unreadForUser: 0 }
    }
  } catch {
    // 已读失败不影响阅读
  }
}

async function toggle(): Promise<void> {
  open.value = !open.value
  if (!open.value) {
    return
  }
  unread.value = 0
  ensureConversation()
  connect()
  await nextTick()
  inputEl.value?.focus()
}

function close(): void {
  open.value = false
}

/**
 * 发一条消息（文字或表情走同一条通道，只差 contentType）。
 *
 * @param content 正文；表情是表情 id
 * @param contentType TEXT / STICKER
 */
async function dispatch(content: string, contentType: 'TEXT' | 'STICKER'): Promise<boolean> {
  if (!content || sending.value || !myId.value) {
    return false
  }
  if (contentType === 'TEXT' && content.length > 2000) {
    errorText.value = '单条消息不能超过 2000 字'
    return false
  }
  // 会话被结束过：先开一条新的，否则后端会以“会话已结束”拒收
  if (!conversation.value || closed.value) {
    const switchingFromClosed = closed.value
    conversation.value = null
    if (switchingFromClosed) {
      // 换到新会话：旧会话的消息和游标都不能留在新窗口里
      messages.value = []
      lastMessageId = 0
    }
    const view = await ensureConversation()
    if (!view) {
      return false
    }
  }
  connect()
  if (!client || !client.isConnected()) {
    errorText.value = '连接断开，正在重连，稍后再发一次'
    return false
  }
  errorText.value = ''
  const clientMsgId = newClientMsgId()
  const ok = client.send({
    conversationId: conversation.value?.id,
    content,
    contentType,
    clientMsgId
  })
  if (!ok) {
    errorText.value = '连接断开，正在重连，稍后再发一次'
    return false
  }
  pendingMsgId = clientMsgId
  sending.value = true
  // 回推丢了也不能一直转圈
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
  // 先清空再发：失败时下面会把草稿放回去，避免输入框一直挂着已发出的内容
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

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

watch(draft, () => {
  if (errorText.value) {
    errorText.value = ''
  }
})

onBeforeUnmount(() => {
  client?.disconnect()
  client = null
})
</script>

<template>
  <div class="support-root">
    <transition name="panel">
      <section v-if="open" class="support-panel" aria-label="在线客服">
        <header class="panel-head">
          <div class="head-main">
            <span class="head-title">在线客服</span>
            <span class="head-status" :class="connection">
              {{ connectionText }}
            </span>
          </div>
          <button class="icon-btn" type="button" aria-label="收起" @click="close">✕</button>
        </header>

        <div ref="listEl" class="msg-list">
          <p v-if="loading" class="hint">正在接入客服…</p>
          <template v-else>
            <p v-if="!messages.length" class="hint">
              有任何行程规划、订单或使用问题，直接发消息给管理员。
            </p>
            <template v-for="message in messages" :key="message.id">
              <!-- 接入 / 退出提示：居中小字，不做气泡 -->
              <p v-if="message.senderRole === 'SYSTEM'" class="sys-notice">{{ message.content }}</p>
              <div v-else class="msg-row" :class="{ mine: message.senderRole === 'USER' }">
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
            <p v-if="sending" class="hint sending">发送中…</p>
          </template>
        </div>

        <!-- 常驻状态条：等待客服接入 / 客服某某正在服务 / 本轮已结束 -->
        <p v-if="!loading" class="agent-state" :class="{ on: !waitingAgent }">
          {{ agentStateText }}
        </p>

        <p v-if="closed" class="notice">上一轮会话已结束，发送消息将开启新的咨询。</p>
        <p v-if="errorText" class="notice error">{{ errorText }}</p>

        <footer class="composer">
          <button
            class="sticker-btn"
            type="button"
            :class="{ active: showStickers }"
            aria-label="表情"
            @click="showStickers = !showStickers"
          >
            ☺
          </button>
          <textarea
            ref="inputEl"
            v-model="draft"
            class="composer-input"
            rows="2"
            maxlength="2000"
            placeholder="输入消息，Enter 发送，Shift+Enter 换行"
            @keydown="onKeydown"
          />
          <button class="send-btn" type="button" :disabled="!canSend" @click="send">
            {{ sending ? '发送中' : '发送' }}
          </button>
        </footer>

        <transition name="panel">
          <div v-if="showStickers" class="sticker-sheet">
            <button
              v-for="sticker in SUPPORT_STICKERS"
              :key="sticker.id"
              class="sticker-item"
              type="button"
              :title="sticker.label"
              @click="sendSticker(sticker.id)"
            >
              <img class="sticker-thumb" :src="stickerSrc(sticker.id) ?? ''" :alt="sticker.label" />
            </button>
          </div>
        </transition>
      </section>
    </transition>

    <button
      class="support-bubble"
      type="button"
      :aria-label="open ? '收起客服' : '联系客服'"
      @click="toggle"
    >
      <span class="bubble-icon">{{ open ? '✕' : '💬' }}</span>
      <span v-if="!open && unread > 0" class="badge">{{ unread > 99 ? '99+' : unread }}</span>
    </button>
  </div>
</template>

<style scoped>
.support-root {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 60;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 12px;
}

.support-bubble {
  position: relative;
  width: 52px;
  height: 52px;
  border: none;
  border-radius: 50%;
  background: #2563eb;
  color: #fff;
  font-size: 20px;
  cursor: pointer;
  box-shadow: 0 10px 24px rgba(37, 99, 235, 0.35);
  transition:
    transform 0.16s ease,
    box-shadow 0.16s ease;
}

.support-bubble:hover {
  transform: translateY(-2px);
  box-shadow: 0 14px 28px rgba(37, 99, 235, 0.42);
}

.badge {
  position: absolute;
  top: -4px;
  right: -4px;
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

.support-panel {
  width: 340px;
  height: 480px;
  display: flex;
  flex-direction: column;
  border-radius: 16px;
  background: #fff;
  border: 1px solid #e2e8f0;
  box-shadow: 0 20px 48px rgba(15, 23, 42, 0.18);
  overflow: hidden;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 16px;
  background: #0f172a;
  color: #fff;
}

.head-main {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.head-title {
  font-size: 14px;
  font-weight: 600;
}

.head-status {
  font-size: 11px;
  color: #94a3b8;
}

.head-status.online {
  color: #4ade80;
}

.head-status.offline {
  color: #f87171;
}

.icon-btn {
  border: none;
  background: transparent;
  color: #cbd5e1;
  cursor: pointer;
  font-size: 13px;
}

.msg-list {
  flex: 1;
  overflow-y: auto;
  padding: 14px 14px 6px;
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hint {
  margin: 8px 0;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.7;
  text-align: center;
}

.hint.sending {
  margin: 0;
  color: #94a3b8;
}

.msg-row {
  display: flex;
  justify-content: flex-start;
}

.msg-row.mine {
  justify-content: flex-end;
}

.bubble {
  max-width: 76%;
  padding: 8px 11px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid #e2e8f0;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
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

.notice {
  margin: 0;
  padding: 6px 14px;
  font-size: 11px;
  line-height: 1.6;
  color: #b45309;
  background: #fffbeb;
  border-top: 1px solid #fde68a;
}

/* 接入 / 退出提示：居中小字 */
.sys-notice {
  margin: 8px 0;
  font-size: 11px;
  color: #94a3b8;
  text-align: center;
}

/* 常驻状态条：等待客服接入 / 客服正在服务 */
.agent-state {
  margin: 0;
  padding: 6px 14px;
  font-size: 11px;
  color: #94a3b8;
  text-align: center;
  background: #f8fafc;
  border-top: 1px solid #eef2f7;
}

.agent-state.on {
  color: #0f766e;
}

.notice.error {
  color: #b91c1c;
  background: #fef2f2;
  border-top-color: #fecaca;
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 10px 12px 12px;
  border-top: 1px solid #e2e8f0;
  background: #fff;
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
  color: #0f172a;
  outline: none;
}

.composer-input:focus {
  border-color: #93c5fd;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.send-btn {
  padding: 0 14px;
  height: 34px;
  border: none;
  border-radius: 10px;
  background: #2563eb;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}

.send-btn:disabled {
  background: #cbd5e1;
  cursor: not-allowed;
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
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
  padding: 10px 12px;
  background: #fff;
  border-top: 1px solid #e2e8f0;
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

.msg-row.mine .bubble-sticker {
  background: #fff !important;
}

.sticker {
  display: block;
  width: 96px;
  height: 96px;
  border-radius: 10px;
  object-fit: cover;
}

.bubble-sticker .bubble-time {
  padding-right: 4px;
  color: #94a3b8 !important;
}

.panel-enter-active,
.panel-leave-active {
  transition:
    opacity 0.16s ease,
    transform 0.16s ease;
}

.panel-enter-from,
.panel-leave-to {
  opacity: 0;
  transform: translateY(8px) scale(0.98);
}
</style>
