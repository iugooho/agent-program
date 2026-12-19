<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import {
  cancelRun,
  deletePlanningHistory,
  describeError,
  fetchItinerary,
  fetchPlanningHistory,
  fetchPlanningSessions,
  fetchRunKnowledge,
  generateTrip,
  resumeRun,
  reworkItinerary
} from '../api'
import type { EditItem, PlanningSession } from '../api'
import { copyText, downloadText, safeName, toMarkdown, toPlainText } from '../export'
import { openRunEvents, type RunEventStream } from '../events'
import { track, trackClick } from '@/telemetry/track'
import { planPointTargetOf, trackPlanSubmitted } from '@/telemetry/userEvents'
import MarkdownText from '@/components/common/MarkdownText.vue'
import KnowledgePanel from '@/features/planner/components/KnowledgePanel.vue'
import type { PlannerKnowledgeHit } from '@/features/planner/components/KnowledgePanel.vue'
import TripMap from '@/features/planner/components/TripMap.vue'
import type { MapPoint } from '@/features/planner/components/TripMap.vue'
import PoiCard from '@/features/planner/components/PoiCard.vue'
import plannerTravelBg from '@/assets/planner-travel-bg.png'
import xiaofengAvatar from '@/assets/xiaofeng-avatar.webp'
import {
  agentTitle,
  type ClarifyQuestion,
  type Itinerary,
  type PlannerPhase,
  type RunEvent,
  type TimelineStep
} from '../types'

const route = useRoute()
const router = useRouter()

const SAMPLES: string[] = [
  '从成都去西安玩4天，两个人，预算5000，想看兵马俑',
  '国庆从上海出发去厦门，3天，4个人，预算8000，想住海边',
  '我想去杭州玩'
]

const SEGMENT_LABELS: Record<string, string> = {
  transit: '交通',
  transport: '交通',
  attraction: '景点',
  food: '餐饮',
  meal: '用餐',
  hotel: '住宿',
  free: '留白',
  todo: '待办'
}

const PHASE_LABELS: Record<PlannerPhase, string> = {
  idle: '待开始',
  running: '生成中',
  clarify: '等你补充',
  completed: '已完成',
  failed: '生成失败',
  cancelled: '已取消'
}

const WELCOME =
  '你好，我是小风，专治“想去玩但懒得做攻略”。把目的地、几天、大概预算丢给我，' +
  '我先排一版；排得不对直接说，改到顺眼为止。闲聊也行，我不困。'

type MessageRole = 'user' | 'assistant'
type MessageKind = 'text' | 'progress' | 'clarify' | 'itinerary' | 'error'

/** 一条对话消息。进度、成稿、追问都挂在消息上，这样历史不会被下一轮覆盖。 */
interface ChatMessage {
  id: number
  role: MessageRole
  kind: MessageKind
  text?: string
  /** 历史进度快照：只有"当前这一轮"的消息读实时 steps，其余读快照。 */
  steps?: TimelineStep[]
  /** 帧数同样快照一份，否则历史消息会跟着新一轮一直涨。 */
  frames?: number
  /** 成稿跟着消息走，避免第二轮生成时把上一轮的行程卡也换掉。 */
  itinerary?: Itinerary
}

let messageSeq = 0

function newTripId(): string {
  const day = new Date().toISOString().slice(0, 10).replace(/-/g, '')
  return `trip-${day}-${Math.random().toString(36).slice(2, 6)}`
}

/** 会话 ID 在一次对话里保持不变：上一版行程靠它找回，才能接着改。 */
function newConversationId(): string {
  return `conv-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`
}

const messages = ref<ChatMessage[]>([])
const listEl = ref<HTMLElement | null>(null)
const draft = ref('')
const tripId = ref(newTripId())
const conversationId = ref(newConversationId())
const runId = ref('')
const phase = ref<PlannerPhase>('idle')
const steps = ref<TimelineStep[]>([])
const eventCount = ref(0)
const clarifyQuestions = ref<ClarifyQuestion[]>([])
const answers = ref<Record<string, string>>({})
/** 已提交过的追问表指纹（field 排序拼串）。重连回放旧 clarify 事件时据此忽略。 */
const answeredBoards = new Set<string>()
const submitting = ref(false)
const progressOpen = ref(true)

/** 当前这轮的进度消息 / 追问消息 / 成稿消息，用 id 定位，避免拿着数组下标到处找。 */
const progressMessageId = ref<number | null>(null)
const clarifyMessageId = ref<number | null>(null)
const itineraryMessageId = ref<number | null>(null)

let stream: RunEventStream | null = null

/** 左侧会话历史：与聊天页共用 conversations 表，只是这里只列带行程的会话。 */
const sessions = ref<PlanningSession[]>([])
const sessionsLoading = ref(false)
const sessionError = ref('')
/** 当前打开的是历史会话时为 true，用来在侧栏高亮。 */
const activeThreadId = ref('')

/** 本轮是否已经通过 answer 事件把回复显示出来了，避免 run.end 再补一遍。 */
let answerShown = false

/** 知识库命中：agent 每次调 query_knowledge / explore_knowledge，结果都收进右栏。 */
const knowledgeHits = ref<PlannerKnowledgeHit[]>([])
const knowledgeCalls = ref(0)
const knowledgeAvailable = ref<boolean | null>(null)

/**
 * 行程地图上的点：成稿里每个带经纬度的安排都上一个点，按类型分色。
 * 交通、待办这类没有坐标也不该在地图上出现的段落直接跳过。
 */
const mapPoints = computed<MapPoint[]>(() => {
  const itinerary = latestItinerary.value
  if (!itinerary) return []
  const out: MapPoint[] = []
  const seen = new Set<string>()
  ;(itinerary.days ?? []).forEach((day) => {
    ;(day.segments ?? []).forEach((segment, index) => {
      const lat = segment.lat
      const lng = segment.lng
      if (typeof lat !== 'number' || typeof lng !== 'number') return
      if (!Number.isFinite(lat) || !Number.isFinite(lng)) return
      const kind =
        segment.type === 'attraction'
          ? '景点'
          : segment.type === 'food'
            ? '餐饮'
            : segment.type === 'hotel'
              ? '住宿'
              : null
      if (!kind) return
      const name = (segment.name ?? '').trim()
      if (!name) return
      // "午餐：柳巷面" 和 meals 里的 "柳巷面" 是同一家店，去前缀后就只留一个点
      const key = name.replace(/^(午餐|晚餐|早餐)[：:]\s*/, '')
      // 同一家酒店连住几晚会出现多次，图上一个点就够
      const dedupe = `${kind}|${key}`
      if (seen.has(dedupe)) return
      seen.add(dedupe)
      out.push({
        key: `${day.day ?? 0}-${index}-${name}`,
        name,
        kind,
        day: Number(day.day ?? 0),
        lat,
        lng,
        note: segment.note ?? '',
        address: segment.address ?? '',
        slot: segment.slot ?? '',
        start: segment.start ?? '',
        end: segment.end ?? '',
        durationMin: segment.duration_min,
        cost: segment.cost,
        openTime: segment.open_time ?? '',
        tel: segment.tel ?? '',
        transfer: segment.transfer?.road ?? '',
        poiId: segment.poi_id ?? ''
      })
    })
  })
  return out
})

/** 地图图例旁的计数：三类各几个，一眼能对上点了什么。 */
const mapCounts = computed(() => {
  const counts = { 景点: 0, 餐饮: 0, 住宿: 0 }
  mapPoints.value.forEach((point) => {
    counts[point.kind] += 1
  })
  return counts
})

/** 点地图上的标记：把这一条的名字和天数显示在图上，确认点对了。
 *  同一个点再点一次就收起——想关掉卡片时不用去别处找地方点。
 */
const mapPicked = ref<MapPoint | null>(null)
function pickMapPoint(point: MapPoint): void {
  if (mapPicked.value?.key === point.key) {
    mapPicked.value = null
    return
  }
  mapPicked.value = point
  const target = planPointTargetOf(point)
  if (target) {
    trackClick(target)
  }
}
/** 点地图空白处同样收起详情卡。 */
function clearMapPick(): void {
  mapPicked.value = null
}

const phaseLabel = computed(() => PHASE_LABELS[phase.value])
const busy = computed(() => phase.value === 'running' || phase.value === 'clarify')
const canSend = computed(() => !busy.value && draft.value.trim().length > 0)

function pushMessage(role: MessageRole, kind: MessageKind, text?: string): ChatMessage {
  messageSeq += 1
  const message: ChatMessage = { id: messageSeq, role, kind, text }
  messages.value.push(message)
  return message
}

function messageById(id: number | null): ChatMessage | undefined {
  if (id === null) return undefined
  return messages.value.find((message) => message.id === id)
}

async function scrollToBottom() {
  await nextTick()
  const element = listEl.value
  if (element) {
    element.scrollTop = element.scrollHeight
  }
}

function closeStream() {
  stream?.close()
  stream = null
}

function resetRunState() {
  steps.value = []
  eventCount.value = 0
  clarifyQuestions.value = []
  answers.value = {}
  answeredBoards.clear()
  clarifyMessageId.value = null
  itineraryMessageId.value = null
  progressMessageId.value = null
  answerShown = false
  phase.value = 'idle'
  knowledgeHits.value = []
  knowledgeCalls.value = 0
  knowledgeAvailable.value = null
}

function startConversation() {
  messages.value = []
  messageSeq = 0
  resetRunState()
  tripId.value = newTripId()
  conversationId.value = newConversationId()
  activeThreadId.value = ''
  pushMessage('assistant', 'text', WELCOME)
  draft.value = ''
}

/** 拉一次会话列表。失败不弹错，只是侧栏空着——聊天本身还是能用的。 */
async function loadSessions() {
  sessionsLoading.value = true
  sessionError.value = ''
  try {
    sessions.value = (await fetchPlanningSessions()) ?? []
  } catch (error) {
    sessionError.value = describeError(error)
  } finally {
    sessionsLoading.value = false
  }
}

/** 打开一条历史会话：恢复对话气泡，再把这一轮最近一次的成稿挂回去。 */
async function openSession(session: PlanningSession) {
  if (phase.value === 'running' && runId.value) {
    try {
      await cancelRun(tripId.value, runId.value)
    } catch {
      // 切会话是用户明确动作，取消失败也照切
    }
  }
  closeStream()
  resetRunState()
  messages.value = []
  messageSeq = 0
  tripId.value = session.tripId
  conversationId.value = session.threadId
  activeThreadId.value = session.threadId
  draft.value = ''

  let history: Awaited<ReturnType<typeof fetchPlanningHistory>> | null = null
  try {
    history = await fetchPlanningHistory(session.tripId)
  } catch (error) {
    sessionError.value = describeError(error)
  }

  if (history && history.conversationId !== 0) {
    for (const item of history.messages) {
      const role: MessageRole = item.role === 'USER' ? 'user' : 'assistant'
      const message = pushMessage(role, 'text', item.content)
      if (item.status === 'FAILED') {
        message.kind = 'error'
      }
    }
    // 成稿是一次性附加物：agent 侧 run 已随服务重启失效（404）时只丢成稿，
    // 聊天记录照常展示，不能因为拉不到成稿就把整条会话判成错误。
    if (history.latestRunId) {
      runId.value = history.latestRunId
      // 右栏与成稿互不影响：命中回放失败不该挡住行程展示
      void restoreKnowledge(session.tripId, history.latestRunId)
      try {
        const result = await fetchItinerary(session.tripId, history.latestRunId)
        if (result.itinerary) {
          const card = pushMessage('assistant', 'itinerary')
          card.itinerary = result.itinerary
          itineraryMessageId.value = card.id
          phase.value = 'completed'
        }
      } catch {
        runId.value = ''
        pushMessage(
          'assistant',
          'text',
          '这条会话的成稿已经过期（agent 服务重启后旧 run 不再保留），只能看聊天记录。'
        )
      }
    }
  }

  if (messages.value.length === 0) {
    pushMessage('assistant', 'text', WELCOME)
  }
  await scrollToBottom()
}

/** 从“我的行程”卡片进入时，按 tripId/threadId 自动恢复对应规划。 */
async function openSessionFromQuery(): Promise<void> {
  const tripIdValue = route.query.tripId
  const threadIdValue = route.query.threadId
  if (typeof tripIdValue !== 'string' || typeof threadIdValue !== 'string') return

  const session = sessions.value.find(
    (item) => item.tripId === tripIdValue && item.threadId === threadIdValue
  )
  if (!session) {
    sessionError.value = '没有找到这条行程记录，可能已被删除。'
    return
  }
  await openSession(session)
}

/**
 * 历史会话的知识库命中要单独回查：它原来只跟着 SSE 事件流走，
 * 关掉页面就没了，右栏会以为"这轮没查过知识库"。
 */
async function restoreKnowledge(tripIdValue: string, runIdValue: string) {
  try {
    const knowledge = await fetchRunKnowledge(tripIdValue, runIdValue)
    knowledgeHits.value = knowledge.hits
    knowledgeCalls.value = knowledge.calls
    knowledgeAvailable.value = knowledge.available
  } catch {
    // 老 run 没存命中就是没有，右栏保持空态即可，不打扰用户
  }
}

/** 删掉一条历史会话。 */
async function removeSession(session: PlanningSession) {
  try {
    await deletePlanningHistory(session.tripId)
  } catch (error) {
    sessionError.value = describeError(error)
    return
  }
  sessions.value = sessions.value.filter((item) => item.threadId !== session.threadId)
  if (session.threadId === conversationId.value) {
    startConversation()
    await scrollToBottom()
  }
}

async function applyInitialPrompt(): Promise<void> {
  const value = route.query.prompt
  if (typeof value !== 'string' || !value.trim()) return

  const prompt = value.trim()
  const shouldAutoSend = route.query.autoSend === '1'

  if (!shouldAutoSend) {
    draft.value = prompt
    await nextTick()
    document.getElementById('planner-input')?.focus()
    return
  }

  // 从景点「想去」进入时，明确开一个新会话，避免把地点发到旧对话里。
  await resetChat()
  draft.value = prompt
  await nextTick()
  await send()

  // 自动发送后清掉 query，避免刷新页面时重复发起同一轮请求。
  const nextQuery = { ...route.query }
  delete nextQuery.prompt
  delete nextQuery.autoSend
  await router.replace({ query: nextQuery })
}

watch(
  () => route.query.prompt,
  () => {
    void applyInitialPrompt()
  }
)

function autoResizeDraft(): void {
  const element = document.getElementById('planner-input') as HTMLTextAreaElement | null
  if (!element) return
  element.style.height = 'auto'
  element.style.height = `${Math.min(element.scrollHeight, 144)}px`
}

watch(draft, () => {
  void nextTick(autoResizeDraft)
})

onMounted(async () => {
  await applyInitialPrompt()
  await loadSessions()
  if (!route.query.prompt) {
    await openSessionFromQuery()
  }
  void nextTick(autoResizeDraft)
})

function snapshotProgress() {
  const message = messageById(progressMessageId.value)
  if (message) {
    message.steps = steps.value.map((step) => ({ ...step }))
    message.frames = eventCount.value
  }
  progressMessageId.value = null
}

/** 闲聊与问答没有行程可看，进度卡留着反而像机器人在自说自话，直接摘掉。 */
function dropProgressMessage() {
  const index = messages.value.findIndex((message) => message.id === progressMessageId.value)
  if (index >= 0) {
    messages.value.splice(index, 1)
  }
  progressMessageId.value = null
}

function subscribe() {
  closeStream()
  stream = openRunEvents(
    tripId.value,
    runId.value,
    {
      onEvent: handleEvent,
      onError: (error) => {
        phase.value = 'failed'
        snapshotProgress()
        pushMessage('assistant', 'error', `${error.message}（进度流已断开，可重新发起一次）`)
        void scrollToBottom()
      },
      onClose: () => {
        stream = null
      }
    },
    0
  )
}

async function send() {
  const text = draft.value.trim()
  if (!text || busy.value) return

  closeStream()
  resetRunState()
  tripId.value = newTripId()
  draft.value = ''
  trackPlanSubmitted(tripId.value, text)

  pushMessage('user', 'text', text)
  progressMessageId.value = pushMessage('assistant', 'progress').id
  phase.value = 'running'
  progressOpen.value = true
  await scrollToBottom()

  try {
    const accepted = await generateTrip(tripId.value, text, conversationId.value)
    runId.value = accepted.runId
    activeThreadId.value = conversationId.value
    subscribe()
  } catch (error) {
    phase.value = 'failed'
    snapshotProgress()
    pushMessage('assistant', 'error', `没跑通：${describeError(error)}`)
    void scrollToBottom()
  }
}

/** 追问回答完，进度条要挪到最新一条下面，否则新事件会更新到用户答案上方。 */
function moveProgressToBottom() {
  const index = messages.value.findIndex((message) => message.id === progressMessageId.value)
  if (index < 0) return
  const [message] = messages.value.splice(index, 1)
  messages.value.push(message)
}

async function submitAnswers() {
  if (phase.value !== 'clarify') return
  const filled = clarifyQuestions.value
    .map((question) => ({
      field: question.field,
      question: question.question,
      value: (answers.value[question.field] ?? '').trim()
    }))
    .filter((answer) => answer.value.length > 0)

  // 全是可留空项时，空着提交也有意义：后端会按默认补齐，不该点不动
  if (filled.length === 0 && clarifyQuestions.value.some((question) => !question.optional)) return

  submitting.value = true
  pushMessage(
    'user',
    'text',
    filled.length
      ? `补充：${filled.map((answer) => `${answer.question}→ ${answer.value}`).join('；')}`
      : '这几项都按默认来'
  )

  const clarifyMessage = messageById(clarifyMessageId.value)
  if (clarifyMessage) {
    clarifyMessage.kind = 'text'
    clarifyMessage.text = '好的，我按你补充的信息继续跑。'
  }
  clarifyMessageId.value = null
  answeredBoards.add(
    clarifyQuestions.value
      .map((question) => question.field)
      .sort()
      .join(',')
  )
  clarifyQuestions.value = []
  answers.value = {}
  phase.value = 'running'
  moveProgressToBottom()
  await scrollToBottom()

  try {
    await resumeRun(
      tripId.value,
      runId.value,
      filled.map((answer) => ({ field: answer.field, value: answer.value }))
    )
    // 续跑后一律重订阅：旧连接可能已被上游关掉，靠它自己恢复不可靠；
    // 从头重放是幂等的（步骤按 key 去重、答过的追问表和成稿气泡都会被跳过）
    subscribe()
  } catch (error) {
    phase.value = 'failed'
    snapshotProgress()
    pushMessage('assistant', 'error', `续跑失败：${describeError(error)}`)
  } finally {
    submitting.value = false
    void scrollToBottom()
  }
}

async function stop() {
  pushMessage('user', 'text', '先停一下，取消这次生成。')
  try {
    await cancelRun(tripId.value, runId.value)
    phase.value = 'cancelled'
    snapshotProgress()
    pushMessage('assistant', 'text', '已取消。需要的话换个说法再来一次。')
  } catch (error) {
    pushMessage('assistant', 'error', `取消失败：${describeError(error)}`)
  }
  closeStream()
  await scrollToBottom()
}

async function resetChat() {
  if (phase.value === 'running' && runId.value) {
    try {
      await cancelRun(tripId.value, runId.value)
    } catch {
      // 用户点"新对话"就是不想管这一轮了，取消失败也不打断
    }
  }
  closeStream()
  startConversation()
  await scrollToBottom()
}

async function loadItinerary() {
  const target = messageById(itineraryMessageId.value)
  if (!target) return
  try {
    const result = await fetchItinerary(tripId.value, runId.value)
    if (result.itinerary) {
      target.itinerary = result.itinerary
      await scrollToBottom()
      return
    }
    if (result.status === 'completed') {
      // 落库与事件有一瞬间的先后差，等一拍再取一次就够
      await new Promise((resolve) => setTimeout(resolve, 300))
      const retry = await fetchItinerary(tripId.value, runId.value)
      if (retry.itinerary) {
        target.itinerary = retry.itinerary
      }
    }
  } catch (error) {
    target.kind = 'error'
    target.text = `行程已生成，但取成稿失败：${describeError(error)}`
  }
  await scrollToBottom()
}

function asText(value: unknown): string {
  if (value === undefined || value === null) return ''
  if (typeof value === 'string') return value
  if (Array.isArray(value)) return value.map(asText).filter(Boolean).join('、')
  if (typeof value === 'object') return JSON.stringify(value)
  return String(value)
}

function asNumber(value: unknown): number {
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : 0
}

/** 追问被拆成 ask/wait 两个节点，时间线上不该出现两行，统一成“缺参追问”。 */
const STEP_ALIAS: Record<string, string> = {
  clarify_ask: 'clarify',
  clarify_wait: 'clarify'
}

/** 时间线按 agent 合并：同一个 agent 多轮往返只留一条，轮次与耗时更新成最新值。 */
function upsertStep(agent: string, round: number): TimelineStep | null {
  const name = STEP_ALIAS[agent.trim()] ?? agent.trim()
  if (!name) return null
  const existing = steps.value.find((step) => step.key === name)
  if (existing) {
    existing.round = Math.max(existing.round, round)
    return existing
  }
  const step: TimelineStep = {
    key: name,
    agent: name,
    title: agentTitle(name),
    round,
    state: 'running'
  }
  steps.value.push(step)
  return step
}

function handleEvent(event: RunEvent) {
  eventCount.value += 1
  // 有些事件只带 step 不带 agent，取不到名字就不进时间线，避免出现只有绿点的空行
  const agent = asText(event.agent) || asText(event.step)

  switch (event.type) {
    case 'run.start':
      phase.value = 'running'
      break
    case 'agent.plan': {
      const step = upsertStep(agent || 'supervisor', asNumber(event.round))
      if (!step) break
      step.state = 'done'
      const assign = asText(event.assign)
      step.detail = assign ? `指派：${assign}` : asText(event.note) || asText(event.decision)
      break
    }
    case 'agent.dispatch':
      break
    case 'step.start': {
      // resume 只是一次续跑标记，没有对应结束事件，画进时间线会永远停在“进行中”
      if (agent === 'resume') break
      const step = upsertStep(agent, asNumber(event.round))
      if (step) step.state = 'running'
      break
    }
    case 'step.end': {
      const step = upsertStep(agent, asNumber(event.round))
      if (!step) break
      step.state = 'done'
      step.ms = asNumber(event.ms)
      break
    }
    case 'agent.result': {
      const step = upsertStep(agent, asNumber(event.round))
      if (!step) break
      step.state = 'done'
      step.ms = asNumber(event.ms) || step.ms
      const status = asText(event.status)
      // 结果事件常常只带 status=ok，不能因此把上一轮写好的“指派/耗时”冲掉
      if (status && status !== 'ok') {
        step.detail = step.detail ? `${step.detail} · ${status}` : status
      }
      if (event.degraded) {
        step.detail = step.detail ? `${step.detail}（降级）` : '降级完成'
      }
      break
    }
    case 'tool.result': {
      // 知识库类工具：右栏也跟着更新，不用等整轮跑完
      const knowledge = event.knowledge as
        { hits?: unknown[]; total?: number; available?: boolean; edges?: number } | undefined
      if (!knowledge) break
      knowledgeCalls.value += 1
      if (knowledge.available === false) {
        knowledgeAvailable.value = false
        break
      }
      knowledgeAvailable.value = true
      // 智能体侧把工具名放在 agent 字段（server 的 on_step 签名是 kind/agent/extra）
      const tool = asText(event.name) || asText(event.agent) || 'query_knowledge'
      const incoming = (knowledge.hits ?? []) as Record<string, unknown>[]
      const merged = [...knowledgeHits.value]
      for (const hit of incoming) {
        if (!hit || typeof hit.name !== 'string') continue
        const row: PlannerKnowledgeHit = {
          key: String(hit.key ?? ''),
          name: hit.name,
          type: String(hit.type ?? ''),
          city: String(hit.city ?? ''),
          summary: String(hit.summary ?? ''),
          via: tool === 'explore_knowledge' ? '邻居展开' : '节点检索'
        }
        // 同一次对话里反复查到的同一个点只留一条，保留第一次的查询方式
        const dup = merged.some(
          (item) => (row.key && item.key === row.key) || (!row.key && item.name === row.name)
        )
        if (!dup) merged.push(row)
      }
      knowledgeHits.value = merged
      break
    }
    case 'clarify': {
      const questions = (event.questions ?? []) as ClarifyQuestion[]
      if (questions.length === 0) break
      // 提交后前端会重新订阅，服务端从头回放，旧 clarify 事件会再发一遍；
      // 已经答过的同一张表不能再摆出来，否则看着像没提交成功
      const fingerprint = questions
        .map((question) => question.field)
        .sort()
        .join(',')
      if (answeredBoards.has(fingerprint)) break
      clarifyQuestions.value = questions
      answers.value = Object.fromEntries(questions.map((question) => [question.field, '']))
      phase.value = 'clarify'
      // 同一轮可能收到重复的 clarify 事件：复用已有气泡，不再叠一张一样的表单
      if (!messageById(clarifyMessageId.value)) {
        clarifyMessageId.value = pushMessage('assistant', 'clarify').id
      }
      break
    }
    case 'itinerary': {
      const step = upsertStep('validate', asNumber(event.round))
      if (step) {
        step.state = 'done'
        step.detail = `成稿通过校验：${asNumber(event.days)} 天，估算 ${money(asNumber(event.estimated_total))}`
      }
      break
    }
    case 'answer': {
      const text = asText(event.answer) || asText(event.text)
      if (text && !answerShown) {
        pushMessage('assistant', 'text', text)
        answerShown = true
        void scrollToBottom()
      }
      break
    }
    case 'error': {
      const step = upsertStep(agent || 'abort', 0)
      if (step) {
        step.state = 'failed'
        step.detail = asText(event.message)
      }
      phase.value = 'failed'
      break
    }
    case 'run.end': {
      const status = asText(event.status)
      // awaiting 是服务端内部状态词，clarify 是旧契约的叫法，两者都表示"暂停等补充"
      if (status === 'clarify' || status === 'awaiting') {
        // 重放里带着上一轮的"等你补充"：表单已经交过了就别把界面拉回追问态
        if (clarifyQuestions.value.length > 0) {
          phase.value = 'clarify'
        }
        break
      }
      closeStream()
      if (status === 'answered') {
        // 只聊不动行程：收起时间线，把回答留在对话里
        dropProgressMessage()
        phase.value = 'completed'
        void loadSessions()
        const text = asText(event.answer)
        if (!answerShown && text) {
          pushMessage('assistant', 'text', text)
        }
        break
      }
      snapshotProgress()
      if (status === 'completed') {
        // 重订阅会从头重放一遍，成稿已经摆出来了就只刷新内容，不再叠一张卡
        const alreadyShown = phase.value === 'completed' && messageById(itineraryMessageId.value)
        phase.value = 'completed'
        if (!alreadyShown) {
          pushMessage(
            'assistant',
            'text',
            '排好了，左边是每天怎么走，钱也拆开摆着了。哪儿不顺眼就说，加一天、换景点、压预算都行。'
          )
          itineraryMessageId.value = pushMessage('assistant', 'itinerary').id
        }
        void loadItinerary()
        void loadSessions()
      } else if (status === 'cancelled') {
        phase.value = 'cancelled'
      } else if (status === 'failed') {
        phase.value = 'failed'
        pushMessage(
          'assistant',
          'error',
          asText(event.error) || '这次没生成成功，换个说法或缩小范围再试一次。'
        )
      }
      break
    }
    default:
      break
  }
  void scrollToBottom()
}

function money(value: number | undefined): string {
  if (value === undefined || value === null) return '—'
  return `¥${Math.round(Number(value)).toLocaleString('zh-CN')}`
}

function segmentLabel(type: string | undefined): string {
  return SEGMENT_LABELS[type ?? ''] ?? '安排'
}

/** 最新一份成稿：导出、复制都以它为准，而不是页面上第一条。 */
const latestItinerary = computed<Itinerary | null>(() => {
  for (let index = messages.value.length - 1; index >= 0; index -= 1) {
    const message = messages.value[index]
    if (message.itinerary) return message.itinerary
  }
  return null
})

const exportHint = ref('')
let exportHintTimer: ReturnType<typeof setTimeout> | null = null

function flashExport(text: string) {
  exportHint.value = text
  if (exportHintTimer) clearTimeout(exportHintTimer)
  exportHintTimer = setTimeout(() => {
    exportHint.value = ''
  }, 2800)
}

/** 复制成稿：微信里直接粘贴的纯文本版，没有管道符和井号。 */
async function copyItinerary() {
  const itinerary = latestItinerary.value
  if (!itinerary) return
  const ok = await copyText(toPlainText(itinerary))
  if (ok) {
    track({ type: 'EXPORT', targetType: 'ITINERARY', targetId: 'COPY', targetName: '复制成稿' })
  }
  flashExport(ok ? '已复制，可直接粘进微信' : '复制被浏览器拦了，改用“导出 TXT”')
}

/** 导出 Markdown / TXT：两种都是本地现拼，不占用服务端。 */
function downloadItinerary(format: 'md' | 'txt') {
  const itinerary = latestItinerary.value
  if (!itinerary) return
  const content = format === 'md' ? toMarkdown(itinerary) : toPlainText(itinerary)
  downloadText(
    safeName(itinerary.title || '行程', format),
    content,
    format === 'md' ? 'text/markdown' : 'text/plain'
  )
  track({
    type: 'EXPORT',
    targetType: 'ITINERARY',
    targetId: format.toUpperCase(),
    targetName: format.toUpperCase()
  })
  flashExport(`已导出 ${format.toUpperCase()}`)
}

/** PDF 走系统打印：浏览器自带“另存为 PDF”，比引一个字体包里带不动的库更稳。 */
function printItinerary() {
  if (!latestItinerary.value) return
  track({ type: 'EXPORT', targetType: 'ITINERARY', targetId: 'PDF', targetName: 'PDF' })
  window.print()
}

/**
 * 导出图片：把这张成稿卡直接截成 PNG，方便发微信群。
 *
 * 截图前先藏掉工具条和编辑面板——那些是操作界面，不该出现在要发出去的图上。
 * html2canvas 动态 import：只有点导出才加载，不为一个可选功能拖慢首屏。
 */
async function downloadItineraryImage(message: ChatMessage) {
  const el = document.querySelector<HTMLElement>(`[data-itinerary-id="${message.id}"]`)
  if (!el) {
    flashExport('成稿还没渲染完，稍等一下再导')
    return
  }
  const hidden: Array<{ node: HTMLElement; display: string }> = []
  try {
    flashExport('正在生成图片…')
    el.querySelectorAll<HTMLElement>('.export-bar, .edit-days').forEach((node) => {
      hidden.push({ node, display: node.style.display })
      node.style.display = 'none'
    })
    const { default: html2canvas } = await import('html2canvas')
    const canvas = await html2canvas(el, {
      backgroundColor: '#ffffff',
      scale: 2,
      useCORS: true,
      windowWidth: el.scrollWidth
    })
    const link = document.createElement('a')
    link.href = canvas.toDataURL('image/png')
    link.download = safeName(message.itinerary?.title || '行程', 'png')
    link.click()
    track({ type: 'EXPORT', targetType: 'ITINERARY', targetId: 'IMAGE', targetName: 'PNG 图片' })
    flashExport('图片已导出')
  } catch {
    flashExport('图片导出失败，可以改用「导出 PDF」')
  } finally {
    hidden.forEach(({ node, display }) => {
      node.style.display = display
    })
  }
}

/** 点间通行的一句话描述。 */
function transferText(
  transfer: NonNullable<import('../types').ItinerarySegment['transfer']>
): string {
  const minutes = Number(transfer.duration_min || 0)
  if (!minutes) return ''
  const km = Number(transfer.distance_m || 0) / 1000
  const parts = [`${transfer.mode || '通行'} ${minutes} 分钟`]
  if (km >= 0.1) parts.push(`${km.toFixed(1)} 公里`)
  if (transfer.lines && transfer.lines.length) parts.push(transfer.lines.join('/'))
  return parts.join(' · ')
}

/** ---------- 手动改稿：增删景点、调序、换酒店，然后让 agent 重排 ---------- */

interface EditDraftDay {
  date?: string
  theme?: string
  items: EditItem[]
}

const editMessageId = ref<number | null>(null)
const editDays = ref<EditDraftDay[]>([])
const editHotel = ref('')
const editBusy = ref(false)
const editHint = ref('')
const addDrafts = ref<Record<number, string>>({})

function isEditing(messageId: number): boolean {
  return editMessageId.value === messageId
}

/** 进入编辑：把成稿的分段还原成可提交的条目，坐标、票价一并带上，重排才算得准。 */
function startEdit(message: ChatMessage) {
  const itinerary = message.itinerary
  if (!itinerary) return
  if (!runId.value) {
    flashExport('这一版没有 run 记录，改不了，重新生成一次')
    return
  }
  editDays.value = (itinerary.days ?? []).map((day) => ({
    date: day.date,
    theme: day.label,
    items: (day.segments ?? [])
      .filter((segment) => segment.type !== 'transport' && segment.type !== 'hotel')
      .map((segment) => ({
        name: segment.name || '未命名安排',
        kind: segment.type || 'attraction',
        cost: Number(segment.cost || 0),
        duration_min: Number(segment.duration_min || 0),
        // 坐标与票价区间一起带走：重排时点间通行和门票估算都靠它们
        lat: Number(segment.lat || 0),
        lng: Number(segment.lng || 0),
        address: segment.address || '',
        open_time: segment.open_time || '',
        note: segment.note || '',
        ticket_low: Number(segment.ticket_low || 0),
        ticket_high: Number(segment.ticket_high || 0),
        ticket_basis: segment.ticket_basis || ''
      }))
  }))
  editHotel.value = itinerary.selected_hotel || ''
  editHint.value = ''
  addDrafts.value = {}
  editMessageId.value = message.id
}

function cancelEdit() {
  editMessageId.value = null
  editDays.value = []
  editHint.value = ''
  addDrafts.value = {}
}

/** 同一天内上移 / 下移一项。跨天要挪，就删了在另一天加，别把日期顺序搅乱。 */
function moveEditItem(dayIndex: number, itemIndex: number, delta: number) {
  const items = editDays.value[dayIndex]?.items
  if (!items) return
  const target = itemIndex + delta
  if (target < 0 || target >= items.length) return
  const copy = items.slice()
  ;[copy[itemIndex], copy[target]] = [copy[target], copy[itemIndex]]
  editDays.value[dayIndex].items = copy
}

function removeEditItem(dayIndex: number, itemIndex: number) {
  const items = editDays.value[dayIndex]?.items
  if (!items) return
  editDays.value[dayIndex].items = items.filter((_, index) => index !== itemIndex)
}

/** 手输一个安排：没有坐标也能排，门票按类型估算，通行退化成直线距离。 */
function addEditItem(dayIndex: number) {
  const name = (addDrafts.value[dayIndex] || '').trim()
  if (!name) return
  const duplicated = editDays.value.some((day) =>
    (day.items ?? []).some((item) => item.name.trim() === name)
  )
  if (duplicated) {
    editHint.value = `「${name}」已经在行程里了，要先删原项再添加`
    return
  }
  editDays.value[dayIndex].items = [
    ...editDays.value[dayIndex].items,
    {
      name,
      kind: 'attraction',
      cost: 0,
      duration_min: 120,
      lat: 0,
      lng: 0,
      address: '',
      open_time: '',
      note: '手动添加'
    }
  ]
  addDrafts.value[dayIndex] = ''
  editHint.value = ''
}

function editDayCost(day: EditDraftDay): string {
  return money(day.items.reduce((sum, item) => sum + Number(item.cost || 0), 0))
}

/** 保存：提交"改成了什么样"，时间与费用由 agent 重算后整份替换。 */
async function saveEdit(message: ChatMessage) {
  if (!message.itinerary || !runId.value) return
  if (!editDays.value.some((day) => day.items.length > 0)) {
    editHint.value = '至少留一项安排，不然这趟就没内容了'
    return
  }
  editBusy.value = true
  editHint.value = ''
  try {
    const picked = (message.itinerary.hotel_options ?? []).find(
      (option) => option.name === editHotel.value
    )
    const result = await reworkItinerary(
      tripId.value,
      runId.value,
      editDays.value.map((day) => ({
        date: day.date,
        theme: day.theme,
        items: day.items
      })),
      picked ? { name: picked.name, price: Number(picked.price || 0) } : null
    )
    if (!result) {
      editHint.value = '重排没有返回成稿，稍后再试'
      return
    }
    message.itinerary = result
    editMessageId.value = null
    trackClick({
      targetType: 'ITINERARY',
      targetId: tripId.value.slice(0, 64),
      targetName: `调整行程：${result.title || message.itinerary.title || '成稿'}`.slice(0, 200)
    })
    flashExport('已按你的修改重排')
  } catch (error) {
    editHint.value = describeError(error)
  } finally {
    editBusy.value = false
  }
}

function segmentWeekday(dayIndex: number): string {
  const labels = ['第一天', '第二天', '第三天', '第四天', '第五天', '第六天', '第七天']
  return labels[dayIndex] ?? `第 ${dayIndex + 1} 天`
}

function dayTitle(label: string | undefined, dayIndex: number): string {
  const text = (label ?? '').trim()
  if (!text || /^D\s*\d+$/i.test(text)) {
    return segmentWeekday(dayIndex)
  }
  return text
}

function daysAndPeople(value: Itinerary): string {
  const days = value.days_count ?? value.days?.length ?? '—'
  return `${days} 天 · ${value.people ?? '—'} 人`
}

/** 多城连线：legs 超过两段（去程+返程）才算，単城仍走原来的去程/返程两块 */
function isMultiCity(value: Itinerary): boolean {
  return (value.legs?.length ?? 0) > 2
}

function chainText(value: Itinerary): string {
  const cities = value.route_cities ?? []
  if (cities.length < 2) {
    return ''
  }
  const days = value.days ?? []
  // 每个城市几天，写在连线上，用户一眼能看出"哪座城几天"
  const parts = cities.map((city) => {
    const count = days.filter((day) => (day.city ?? cities[0]) === city).length
    return count > 0 ? `${city} ${count} 天` : city
  })
  return parts.join(' → ')
}

function budgetRowsOf(value: Itinerary) {
  const entries = Object.entries(value.budget_breakdown ?? {}).filter(
    ([, amount]) => Number(amount) > 0
  )
  const total = entries.reduce((sum, [, amount]) => sum + Number(amount), 0)
  return entries
    .sort((a, b) => Number(b[1]) - Number(a[1]))
    .map(([name, amount]) => ({
      name,
      value: Number(amount),
      percent: total > 0 ? Math.round((Number(amount) / total) * 100) : 0
    }))
}

function progressSteps(message: ChatMessage): TimelineStep[] {
  return message.id === progressMessageId.value ? steps.value : (message.steps ?? [])
}

function progressState(message: ChatMessage): string {
  if (message.id === progressMessageId.value) return phaseLabel.value
  return phase.value === 'completed' ? '已完成' : '本轮已结束'
}

function progressFrames(message: ChatMessage): number {
  return message.id === progressMessageId.value ? eventCount.value : (message.frames ?? 0)
}

function fillSample(sample: string) {
  draft.value = sample
  void nextTick(() => {
    const input = document.getElementById('planner-input') as HTMLTextAreaElement | null
    input?.focus()
  })
}

startConversation()

onBeforeUnmount(closeStream)
</script>

<template>
  <div class="planner-page" :style="{ '--planner-bg': `url(${plannerTravelBg})` }">
    <div class="planner-shell">
      <aside class="sessions" data-testid="planner-sessions">
        <div class="sessions-head">
          <span>规划会话</span>
          <button type="button" class="link" @click="resetChat">＋ 新对话</button>
        </div>
        <p v-if="sessionError" class="sessions-error">{{ sessionError }}</p>
        <p v-if="sessionsLoading && sessions.length === 0" class="sessions-empty">加载中…</p>
        <p v-else-if="sessions.length === 0" class="sessions-empty">
          还没有历史会话，问一句就有一条。
        </p>
        <ul v-else class="session-list">
          <li v-for="session in sessions" :key="session.threadId">
            <button
              type="button"
              class="session"
              :class="{ 'session--active': session.threadId === activeThreadId }"
              @click="openSession(session)"
            >
              <strong>{{ session.title }}</strong>
              <span>{{ session.lastMessagePreview || '暂无消息' }}</span>
            </button>
            <button
              type="button"
              class="session-del"
              title="删除这个会话"
              @click.stop="removeSession(session)"
            >
              ×
            </button>
          </li>
        </ul>
      </aside>

      <section class="chat">
        <header class="chat-head">
          <div>
            <p class="eyebrow">LANGGRAPH · MULTI-AGENT</p>
            <h1>多 Agent 行程规划</h1>
          </div>
          <div class="head-actions">
            <span class="phase" :class="`phase--${phase}`">{{ phaseLabel }}</span>
            <button type="button" class="ghost" @click="resetChat">新对话</button>
          </div>
        </header>

        <div ref="listEl" class="messages" aria-live="polite">
          <div
            v-for="message in messages"
            :key="message.id"
            class="msg"
            :class="`msg--${message.role}`"
          >
            <span v-if="message.role === 'user'" class="avatar">我</span>
            <img v-else class="avatar avatar--ai" :src="xiaofengAvatar" alt="小风" />
            <div class="bubble" :class="{ 'bubble--error': message.kind === 'error' }">
              <MarkdownText v-if="message.text" class="text" :content="message.text" />

              <!-- 进度：一条消息持续更新，历史轮次读快照 -->
              <div v-if="message.kind === 'progress'" class="progress" data-testid="progress">
                <div class="progress-head">
                  <span
                    v-if="message.id === progressMessageId && phase === 'running'"
                    class="spinner"
                  />
                  <strong>{{ progressState(message) }}</strong>
                  <span class="frames">· {{ progressFrames(message) }} 帧</span>
                  <button
                    v-if="progressSteps(message).length > 0"
                    type="button"
                    class="link"
                    @click="progressOpen = !progressOpen"
                  >
                    {{ progressOpen ? '收起' : '展开' }}
                  </button>
                </div>
                <ol v-if="progressOpen && progressSteps(message).length > 0" class="timeline">
                  <li
                    v-for="step in progressSteps(message)"
                    :key="step.key"
                    :class="`step step--${step.state}`"
                  >
                    <span class="dot" />
                    <div class="step-body">
                      <p class="step-title">
                        <span class="step-name">{{ step.title }}</span>
                        <span v-if="step.ms" class="step-ms">{{ step.ms }} ms</span>
                        <span v-else-if="step.state === 'running'" class="step-ms step-ms--live">
                          进行中
                        </span>
                      </p>
                      <p v-if="step.detail" class="step-detail">{{ step.detail }}</p>
                    </div>
                  </li>
                </ol>
                <p v-else-if="progressOpen" class="muted">正在启动，等第一个事件…</p>
              </div>

              <!-- 追问：直接在气泡里填 -->
              <div v-if="message.kind === 'clarify'" class="clarify" data-testid="clarify">
                <p class="text">
                  还差
                  {{ clarifyQuestions.length }}
                  项信息，一次填完我接着跑（标"可留空"的不填就按默认来）：
                </p>
                <div v-for="question in clarifyQuestions" :key="question.field" class="field">
                  <label :for="`answer-${question.field}`">
                    {{ question.question }}
                    <span v-if="question.optional" class="muted">可留空</span>
                  </label>
                  <input
                    :id="`answer-${question.field}`"
                    v-model="answers[question.field]"
                    type="text"
                    :placeholder="question.hint"
                    @keydown.enter.prevent="submitAnswers"
                  />
                </div>
                <button
                  type="button"
                  class="primary"
                  :disabled="submitting"
                  data-testid="clarify-submit"
                  @click="submitAnswers"
                >
                  {{ submitting ? '提交中…' : '提交并继续' }}
                </button>
              </div>

              <!-- 成稿 -->
              <div
                v-if="message.kind === 'itinerary' && message.itinerary"
                class="itinerary"
                data-testid="itinerary"
                :data-itinerary-id="message.id"
              >
                <div class="itinerary-head">
                  <div>
                    <p class="eyebrow">ITINERARY</p>
                    <h2>
                      {{ message.itinerary.title || `${message.itinerary.destination ?? ''} 行程` }}
                    </h2>
                  </div>
                  <div class="metrics">
                    <div class="metric">
                      <span>估算总价</span>
                      <strong>{{ money(message.itinerary.estimated_total) }}</strong>
                    </div>
                    <div class="metric">
                      <span>预算</span>
                      <strong>{{ money(message.itinerary.budget) }}</strong>
                    </div>
                    <div class="metric">
                      <span>天数 / 人数</span>
                      <strong>{{ daysAndPeople(message.itinerary) }}</strong>
                    </div>
                  </div>
                </div>

                <div class="export-bar">
                  <button type="button" class="export-btn" @click="copyItinerary">复制成稿</button>
                  <button type="button" class="export-btn" @click="downloadItinerary('md')">
                    导出 MD
                  </button>
                  <button type="button" class="export-btn" @click="downloadItinerary('txt')">
                    导出 TXT
                  </button>
                  <button type="button" class="export-btn" @click="printItinerary">导出 PDF</button>
                  <button type="button" class="export-btn" @click="downloadItineraryImage(message)">
                    导出图片
                  </button>
                  <button
                    v-if="!isEditing(message.id)"
                    type="button"
                    class="export-btn"
                    @click="startEdit(message)"
                  >
                    编辑行程
                  </button>
                  <span v-if="exportHint" class="export-hint">{{ exportHint }}</span>
                </div>

                <p v-if="message.itinerary.narrative" class="narrative">
                  {{ message.itinerary.narrative }}
                </p>

                <div v-if="budgetRowsOf(message.itinerary).length > 0" class="budget">
                  <h3>
                    费用拆分
                    <span v-if="(message.itinerary.people || 1) > 1" class="budget-scope">
                      {{ message.itinerary.people }} 人合计
                    </span>
                  </h3>
                  <div
                    v-for="row in budgetRowsOf(message.itinerary)"
                    :key="row.name"
                    class="budget-row"
                  >
                    <span class="budget-name">{{ row.name }}</span>
                    <div class="bar"><span :style="{ width: `${row.percent}%` }" /></div>
                    <span class="budget-value">{{ money(row.value) }}</span>
                  </div>
                </div>

                <div
                  v-if="
                    !isEditing(message.id) &&
                    (message.itinerary.selected_hotel ||
                      (message.itinerary.hotel_options ?? []).length > 0)
                  "
                  class="hotel-block"
                >
                  <h3>
                    住宿
                    <span v-if="message.itinerary.hotel_note" class="hotel-note">{{
                      message.itinerary.hotel_note
                    }}</span>
                  </h3>
                  <ul>
                    <li
                      v-for="option in message.itinerary.hotel_options ?? []"
                      :key="option.name"
                      :class="{ picked: option.name === message.itinerary.selected_hotel }"
                    >
                      <span class="hotel-name">
                        <em
                          v-if="option.name === message.itinerary.selected_hotel"
                          class="hotel-badge"
                          >已选</em
                        >
                        <em v-if="option.city" class="hotel-city">{{ option.city }}</em>
                        {{ option.name }}
                      </span>
                      <span class="hotel-price">¥{{ Math.round(option.price || 0) }}/晚</span>
                      <span v-if="option.rating" class="hotel-rating"
                        >{{ option.rating.toFixed(1) }} 分</span
                      >
                      <span v-if="(option.highlights ?? []).length > 0" class="hotel-why">
                        {{ (option.highlights ?? []).join(' · ') }}
                      </span>
                    </li>
                  </ul>
                </div>

                <div v-if="isEditing(message.id)" class="edit-days">
                  <div v-if="(message.itinerary.hotel_options ?? []).length > 1" class="edit-hotel">
                    <label for="hotel-pick">住宿</label>
                    <select id="hotel-pick" v-model="editHotel">
                      <option value="">保持原来的选择</option>
                      <option
                        v-for="option in message.itinerary.hotel_options"
                        :key="option.name"
                        :value="option.name"
                      >
                        {{ option.name
                        }}<template v-if="option.price">
                          · ¥{{ Math.round(option.price) }}/晚</template
                        ><template v-if="option.rating"> · {{ option.rating }} 分</template>
                      </option>
                    </select>
                    <span class="edit-hint-inline">换一家，重排时会按新房价重算住宿费</span>
                  </div>

                  <article
                    v-for="(day, dayIndex) in editDays"
                    :key="`edit-${dayIndex}`"
                    class="day"
                  >
                    <header>
                      <div>
                        <span class="day-no">D{{ dayIndex + 1 }}</span>
                        <strong>{{ dayTitle(day.theme, dayIndex) }}</strong>
                      </div>
                      <span class="day-cost">{{ editDayCost(day) }}</span>
                    </header>
                    <ul class="segments">
                      <li v-for="(item, itemIndex) in day.items" :key="`${dayIndex}-${itemIndex}`">
                        <span class="seg-type">{{ segmentLabel(item.kind) }}</span>
                        <span class="seg-time">{{
                          item.duration_min ? `${item.duration_min} 分钟` : '—'
                        }}</span>
                        <span class="seg-name">{{ item.name }}</span>
                        <span class="seg-cost">{{ money(item.cost) }}</span>
                        <span class="edit-actions">
                          <button
                            type="button"
                            :disabled="itemIndex === 0"
                            title="上移"
                            @click="moveEditItem(dayIndex, itemIndex, -1)"
                          >
                            ↑
                          </button>
                          <button
                            type="button"
                            :disabled="itemIndex === day.items.length - 1"
                            title="下移"
                            @click="moveEditItem(dayIndex, itemIndex, 1)"
                          >
                            ↓
                          </button>
                          <button
                            type="button"
                            class="edit-del"
                            title="删掉这一项"
                            @click="removeEditItem(dayIndex, itemIndex)"
                          >
                            ✕
                          </button>
                        </span>
                      </li>
                    </ul>
                    <div class="edit-add">
                      <input
                        v-model="addDrafts[dayIndex]"
                        type="text"
                        placeholder="加一个安排，比如「大唐不夜城」，回车即可"
                        @keyup.enter="addEditItem(dayIndex)"
                      />
                      <button type="button" @click="addEditItem(dayIndex)">＋ 添加</button>
                    </div>
                  </article>

                  <div class="edit-footer">
                    <button
                      type="button"
                      class="export-btn edit-save"
                      :disabled="editBusy"
                      @click="saveEdit(message)"
                    >
                      {{ editBusy ? '重排中…' : '保存并重排' }}
                    </button>
                    <button
                      type="button"
                      class="export-btn"
                      :disabled="editBusy"
                      @click="cancelEdit"
                    >
                      放弃修改
                    </button>
                    <span v-if="editHint" class="export-hint">{{ editHint }}</span>
                  </div>
                </div>

                <div v-else class="days">
                  <article
                    v-for="(day, index) in message.itinerary.days ?? []"
                    :key="day.day ?? index"
                    class="day"
                  >
                    <header>
                      <div>
                        <span class="day-no">D{{ day.day ?? index + 1 }}</span>
                        <strong>{{ dayTitle(day.label, index) }}</strong>
                      </div>
                      <span class="day-cost">{{ money(day.cost) }}</span>
                    </header>
                    <ul class="segments">
                      <li
                        v-for="(segment, segIndex) in day.segments ?? []"
                        :key="`${index}-${segIndex}`"
                      >
                        <span class="seg-type">{{ segmentLabel(segment.type) }}</span>
                        <span class="seg-time">
                          {{ segment.start || '—'
                          }}<template v-if="segment.end">–{{ segment.end }}</template>
                        </span>
                        <span class="seg-name">
                          <em v-if="segment.slot" class="seg-slot">{{ segment.slot }}</em
                          >{{ segment.name || '未命名安排' }}
                        </span>
                        <span class="seg-cost">{{ money(segment.cost) }}</span>
                        <span v-if="segment.note" class="seg-note">{{ segment.note }}</span>
                        <span v-if="segment.address" class="seg-place">
                          {{ segment.address
                          }}<template v-if="segment.open_time"> · {{ segment.open_time }}</template>
                        </span>
                        <span
                          v-if="segment.transfer && transferText(segment.transfer)"
                          class="seg-hop"
                        >
                          ↳ 从上一站：{{ transferText(segment.transfer) }}
                        </span>
                      </li>
                    </ul>
                  </article>
                </div>

                <div
                  v-if="message.itinerary.tips && message.itinerary.tips.length > 0"
                  class="tips"
                >
                  <h3>出行提示</h3>
                  <ul>
                    <li v-for="tip in message.itinerary.tips" :key="tip">{{ tip }}</li>
                  </ul>
                </div>

                <div v-if="message.itinerary.origin_note" class="origin-note">
                  {{ message.itinerary.origin_note }}
                </div>

                <!-- 多城连线：整条链逐段列出来，只展示去程和返程会让中间的城际段变成空白 -->
                <div v-if="isMultiCity(message.itinerary)" class="transfer multi-legs">
                  <h3>城际与往返交通</h3>
                  <p class="leg-chain">{{ chainText(message.itinerary) }}</p>
                  <ul>
                    <li
                      v-for="(leg, legIndex) in message.itinerary.legs ?? []"
                      :key="'leg-' + legIndex"
                    >
                      <span class="leg-date">{{ leg.date || '日期待定' }}</span>
                      <strong>{{ leg.from }} → {{ leg.to }}</strong>
                      <template v-if="leg.picked && leg.picked.no">
                        <span class="leg-no">{{ leg.picked.no }}</span>
                        <span v-if="leg.picked.mode" class="transfer-mode">{{
                          leg.picked.mode
                        }}</span>
                        <span class="transfer-time">
                          {{ leg.picked.depart }} → {{ leg.picked.arrive }}
                          <template v-if="leg.picked.from_station || leg.picked.to_station">
                            （{{ leg.picked.from_station }} → {{ leg.picked.to_station }}）
                          </template>
                        </span>
                        <span class="transfer-meta">
                          {{ leg.picked.seat }} ¥{{ Math.round(leg.picked.price ?? 0) }}
                        </span>
                      </template>
                      <span v-else class="leg-empty">未查到班次，需自行购票</span>
                    </li>
                  </ul>
                </div>

                <div
                  v-if="
                    !isMultiCity(message.itinerary) &&
                    message.itinerary.transport_options &&
                    message.itinerary.transport_options.length > 0
                  "
                  class="transfer"
                >
                  <h3>去程交通</h3>
                  <ul>
                    <li
                      v-for="option in message.itinerary.transport_options"
                      :key="option.mode + option.no + option.depart"
                    >
                      <span v-if="option.mode" class="transfer-mode">{{ option.mode }}</span>
                      <strong>{{ option.no }}</strong>
                      <span class="transfer-time">
                        {{ option.depart }} {{ option.from_station }} → {{ option.arrive }}
                        {{ option.to_station }}
                      </span>
                      <span class="transfer-meta">
                        {{ option.duration_h.toFixed(1) }}h · {{ option.seat }} ¥{{
                          Math.round(option.price)
                        }}
                      </span>
                    </li>
                  </ul>
                </div>

                <div
                  v-if="
                    !isMultiCity(message.itinerary) &&
                    message.itinerary.return_options &&
                    message.itinerary.return_options.length > 0
                  "
                  class="transfer"
                >
                  <h3>返程交通</h3>
                  <ul>
                    <li
                      v-for="option in message.itinerary.return_options"
                      :key="'back-' + option.mode + option.no + option.depart"
                    >
                      <span v-if="option.mode" class="transfer-mode">{{ option.mode }}</span>
                      <strong>{{ option.no }}</strong>
                      <span class="transfer-time">
                        {{ option.depart }} {{ option.from_station }} → {{ option.arrive }}
                        {{ option.to_station }}
                      </span>
                      <span class="transfer-meta">
                        {{ option.duration_h.toFixed(1) }}h · {{ option.seat }} ¥{{
                          Math.round(option.price)
                        }}
                      </span>
                    </li>
                  </ul>
                </div>

                <div
                  v-if="message.itinerary.data_notes && message.itinerary.data_notes.length > 0"
                  class="data-note"
                >
                  <h3>数据说明</h3>
                  <ul>
                    <li v-for="note in message.itinerary.data_notes" :key="note">{{ note }}</li>
                  </ul>
                </div>

                <div
                  v-if="
                    message.itinerary.degraded_agents &&
                    message.itinerary.degraded_agents.length > 0
                  "
                  class="notice"
                >
                  以下环节处于降级状态，信息可能不完整：{{
                    message.itinerary.degraded_agents.map(agentTitle).join('、')
                  }}
                </div>
              </div>
            </div>
          </div>
        </div>

        <footer class="composer">
          <div v-if="messages.length <= 1" class="samples">
            <button
              v-for="sample in SAMPLES"
              :key="sample"
              type="button"
              class="chip"
              @click="fillSample(sample)"
            >
              {{ sample }}
            </button>
          </div>
          <div class="input-row">
            <textarea
              id="planner-input"
              v-model="draft"
              rows="1"
              :disabled="busy"
              :placeholder="
                phase === 'clarify'
                  ? '先回答上面的问题，或点“新对话”重新开始'
                  : '例如：从成都去西安玩4天，两个人，预算5000，想看兵马俑'
              "
              @keydown.enter.exact.prevent="send"
            />
            <button
              v-if="phase === 'running' || phase === 'clarify'"
              type="button"
              class="ghost"
              @click="stop"
            >
              停止
            </button>
            <button type="button" class="send" :disabled="!canSend" @click="send">发送</button>
          </div>
          <p class="hint">Enter 发送，Shift + Enter 换行；缺参数时我会先反问，答完从断点继续。</p>
        </footer>
      </section>

      <aside class="kg" data-testid="planner-knowledge">
        <KnowledgePanel
          :hits="knowledgeHits"
          :calls="knowledgeCalls"
          :available="knowledgeAvailable"
        />

        <section class="trip" data-testid="planner-map">
          <div class="trip-head">
            <span>行程地图</span>
            <span v-if="mapPoints.length > 0" class="trip-legend">
              <span><i class="legend-dot legend-dot--spot" />景点 {{ mapCounts['景点'] }}</span>
              <span><i class="legend-dot legend-dot--food" />餐饮 {{ mapCounts['餐饮'] }}</span>
              <span><i class="legend-dot legend-dot--stay" />住宿 {{ mapCounts['住宿'] }}</span>
            </span>
          </div>
          <TripMap
            :points="mapPoints"
            :selected-key="mapPicked?.key ?? ''"
            height="240px"
            @pick="pickMapPoint"
            @blank="clearMapPick"
          />
          <PoiCard v-if="mapPicked" :point="mapPicked" />
          <p v-else-if="mapPoints.length > 0" class="trip-tip">
            点地图上的圆点，这里显示这一站的详情和实景图。
          </p>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.planner-shell {
  display: grid;
  grid-template-columns: 240px minmax(0, 920px) 340px;
  gap: 16px;
  max-width: 1500px;
  margin: 0 auto;
}

/* 左侧会话历史：视觉上比聊天区轻，别抢主线 */
.sessions {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 128px);
  min-height: 560px;
  padding: 12px;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  background: #f9fafb;
  overflow: hidden;
}

.sessions-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 2px 4px 10px;
  color: #374151;
  font-size: 13px;
  font-weight: 700;
}

.session-list {
  flex: 1;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow-y: auto;
}

.session-list li {
  position: relative;
  margin-bottom: 6px;
}

.session {
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  padding: 8px 26px 8px 10px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: #ffffff;
  text-align: left;
  cursor: pointer;
}

.session:hover {
  border-color: #c7d2fe;
}

.session--active {
  border-color: #2563eb;
  background: #eff6ff;
}

.session strong {
  color: #111827;
  font-size: 13px;
  line-height: 1.45;
  overflow-wrap: anywhere;
  white-space: normal;
}

.session span {
  color: #6b7280;
  font-size: 11px;
  line-height: 1.5;
  overflow-wrap: anywhere;
  white-space: normal;
}

.session-del {
  position: absolute;
  top: 6px;
  right: 6px;
  padding: 0 4px;
  border: none;
  background: transparent;
  color: #9ca3af;
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
}

.session-del:hover {
  color: #dc2626;
}

.sessions-empty,
.sessions-error {
  margin: 8px 4px;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.5;
}

.sessions-error {
  color: #dc2626;
}

@media (max-width: 1360px) {
  .planner-shell {
    grid-template-columns: 200px minmax(0, 1fr) 300px;
  }
}

@media (max-width: 1120px) {
  .planner-shell {
    grid-template-columns: 190px minmax(0, 1fr);
  }

  /* 窄屏不再整列隐藏：知识库和行程地图折到聊天区下面横着排。
     之前这里 display:none，窗口一窄地图就"凭空消失"，比挤一点糟得多 */
  .planner-shell > .kg {
    grid-column: 1 / -1;
    flex-direction: row;
    align-items: stretch;
    height: auto;
    min-height: 0;
  }

  .planner-shell > .kg > * {
    flex: 1 1 0;
    min-width: 0;
  }
}

@media (max-width: 900px) {
  .planner-shell {
    grid-template-columns: 1fr;
  }

  .sessions {
    height: auto;
    max-height: 200px;
    min-height: 0;
  }
}

/* 知识库右栏：上知识库、下行程地图，各自滚动，互不挤压 */
.kg {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: calc(100vh - 128px);
  min-height: 560px;
  overflow-y: auto;
}

.trip {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  background: #fff;
  /* 换详情卡时高度会变，关掉滚动锚定，免得点一个点整块面板自己往上跳 */
  overflow-anchor: none;
}

.trip-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  color: #111827;
  font-size: 13px;
  font-weight: 700;
}

.trip-legend {
  display: flex;
  gap: 8px;
  color: #6b7280;
  font-size: 10.5px;
  font-weight: 500;
}

/* 图例圆点：颜色必须和地图标记同源（景点蓝、餐饮橙、住宿绿）。
   别复用全局 .dot——那是步骤条的实心白点，写在后面会把这里盖成白底。 */
.trip-legend .legend-dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  margin-right: 4px;
  border-radius: 50%;
  vertical-align: middle;
}

.legend-dot--spot {
  background: #2563eb;
}

.legend-dot--food {
  background: #f97316;
}

.legend-dot--stay {
  background: #10b981;
}

.trip-tip {
  margin: 0;
  color: #94a3b8;
  font-size: 11px;
  line-height: 1.6;
}

.chat {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: calc(100vh - 128px);
  min-height: 560px;
  max-width: 920px;
  margin: 0 auto;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  background: #ffffff;
  overflow: hidden;
}

.chat-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 20px;
  border-bottom: 1px solid #e5e7eb;
}

.eyebrow {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.08em;
}

.chat-head h1 {
  margin: 0;
  font-size: 22px;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.phase {
  padding: 4px 12px;
  border-radius: 999px;
  background: #e5e7eb;
  color: #374151;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.phase--running {
  background: #dbeafe;
  color: #1d4ed8;
}

.phase--clarify {
  background: #fef3c7;
  color: #b45309;
}

.phase--completed {
  background: #dcfce7;
  color: #15803d;
}

.phase--failed {
  background: #fee2e2;
  color: #b91c1c;
}

.messages {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px;
  overflow-y: auto;
  background: #f8fafc;
}

.msg {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.msg--user {
  flex-direction: row-reverse;
}

.avatar {
  flex: 0 0 auto;
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: #2563eb;
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
}

.msg--user .avatar {
  background: #0f172a;
}

.bubble {
  max-width: min(760px, 88%);
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #ffffff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

.msg--user .bubble {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

.bubble--error {
  border-color: #fecaca;
  background: #fff5f5;
  color: #991b1b;
}

.text {
  margin: 0;
  font-size: 14px;
  line-height: 1.75;
  /* 换行由 renderMarkdown 生成的 <p>/<br> 表达，这里保留 pre-wrap 会多出空行 */
  white-space: normal;
}

.bubble .text + .clarify,
.bubble .text + .itinerary {
  margin-top: 12px;
}

.progress {
  min-width: 248px;
}

.progress-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #374151;
}

.frames {
  color: #9ca3af;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.link {
  margin-left: auto;
  padding: 0;
  border: 0;
  background: none;
  color: #2563eb;
  font-size: 12px;
  cursor: pointer;
}

.spinner {
  width: 10px;
  height: 10px;
  border: 2px solid #bfdbfe;
  border-top-color: #2563eb;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.timeline {
  position: relative;
  margin: 12px 0 0;
  padding: 0;
  list-style: none;
}

.step {
  position: relative;
  display: grid;
  grid-template-columns: 12px minmax(0, 1fr);
  gap: 10px;
  padding-bottom: 12px;
}

.step:last-child {
  padding-bottom: 0;
}

/* 竖线画在圆点正下方，最后一条不画，时间线才有“走到头”的感觉 */
.step:not(:last-child)::before {
  content: '';
  position: absolute;
  left: 5px;
  top: 15px;
  bottom: 2px;
  width: 1px;
  background: #e5e7eb;
}

.dot {
  width: 10px;
  height: 10px;
  margin-top: 4px;
  border: 2px solid #cbd5e1;
  border-radius: 50%;
  background: #ffffff;
  box-sizing: border-box;
}

.step--running .dot {
  border-color: #2563eb;
  background: #dbeafe;
  box-shadow: 0 0 0 3px #eff6ff;
}

.step--done .dot {
  border-color: #16a34a;
  background: #16a34a;
}

.step--failed .dot {
  border-color: #dc2626;
  background: #dc2626;
}

.step-title {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin: 0;
  font-size: 13px;
  line-height: 1.35;
}

.step-name {
  font-weight: 600;
  color: #111827;
}

.step-round {
  color: #9ca3af;
  font-size: 11px;
  font-style: normal;
  font-weight: 500;
}

.step-ms {
  margin-left: auto;
  color: #9ca3af;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.step-ms--live {
  color: #2563eb;
}

.step-detail {
  margin: 2px 0 0;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.5;
  word-break: break-word;
}

.muted {
  margin: 8px 0 0;
  color: #9ca3af;
  font-size: 12px;
}

.clarify .field {
  display: grid;
  gap: 6px;
  margin-top: 10px;
}

.clarify label {
  font-size: 13px;
  font-weight: 600;
  color: #374151;
}

.clarify label .muted {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 400;
}

.clarify input {
  width: 100%;
  box-sizing: border-box;
  padding: 9px 11px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  font: inherit;
  color: inherit;
}

.clarify input:focus {
  border-color: #2563eb;
  outline: 2px solid #dbeafe;
}

.primary {
  margin-top: 12px;
  padding: 9px 16px;
  border: 1px solid #2563eb;
  border-radius: 8px;
  background: #2563eb;
  color: #ffffff;
  font: inherit;
  cursor: pointer;
}

.primary:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.itinerary-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 16px;
}

.itinerary-head h2 {
  margin: 0;
  font-size: 21px;
}

.metrics {
  display: flex;
  gap: 10px;
}

.metric {
  min-width: 96px;
  padding: 10px;
  border-radius: 10px;
  background: #f8fafc;
}

.metric span {
  display: block;
  color: #6b7280;
  font-size: 12px;
}

.metric strong {
  display: block;
  margin-top: 4px;
  font-size: 15px;
}

.narrative {
  margin: 12px 0 0;
  color: #4b5563;
  font-size: 13px;
  line-height: 1.75;
}

.budget {
  margin-top: 18px;
}

.budget h3,
.tips h3 {
  margin: 0 0 8px;
  font-size: 13px;
  color: #374151;
}

.budget-scope {
  margin-left: 6px;
  font-weight: 400;
  color: #6b7280;
}

.budget-row {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr) 76px;
  gap: 10px;
  align-items: center;
  margin-bottom: 8px;
  font-size: 13px;
}

.budget-name {
  color: #4b5563;
}

.bar {
  height: 8px;
  border-radius: 999px;
  background: #f1f5f9;
  overflow: hidden;
}

.bar span {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #60a5fa, #2563eb);
}

.budget-value {
  text-align: right;
  color: #111827;
  font-variant-numeric: tabular-nums;
}

/* 住宿：选中一家 + 另外几家候选，理由直接写在每行后面 */
.hotel-block {
  margin-top: 18px;
}

.hotel-block h3 {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: baseline;
  margin: 0 0 8px;
  font-size: 14px;
  color: #111827;
}

.hotel-note {
  font-weight: 400;
  font-size: 12px;
  color: #6b7280;
}

.hotel-block ul {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.hotel-block li {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) auto auto;
  gap: 4px 10px;
  align-items: center;
  padding: 8px 10px;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #fff;
  font-size: 13px;
}

.hotel-block li.picked {
  border-color: #bfdbfe;
  background: #f5f9ff;
}

.hotel-name {
  color: #111827;
}

.hotel-badge {
  margin-right: 4px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #2563eb;
  color: #fff;
  font-size: 11px;
  font-style: normal;
}

.hotel-price {
  color: #111827;
  font-variant-numeric: tabular-nums;
}

.hotel-city {
  margin-right: 4px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
  font-style: normal;
}

.hotel-rating {
  color: #b45309;
  font-size: 12px;
}

.hotel-why {
  grid-column: 1 / -1;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.5;
}

/* 多城连线：一行一段，日期在最前，首选班次紧跟"从哪到哪" */
.multi-legs .leg-chain {
  margin: 0 0 8px;
  color: #1d4ed8;
  font-size: 13px;
}

.multi-legs li {
  grid-template-columns: auto minmax(0, auto) 1fr auto;
}

.leg-date {
  color: #6b7280;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.leg-no {
  color: #111827;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.leg-empty {
  grid-column: 2 / -1;
  color: #b45309;
  font-size: 12px;
}

.days {
  display: grid;
  gap: 12px;
  margin-top: 18px;
}

/* 编辑态与只读态共用 .day 的骨架，只是多了一列操作按钮 */
.edit-days {
  display: grid;
  gap: 12px;
  margin-top: 18px;
}

.edit-hotel {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  padding: 10px 12px;
  border: 1px dashed #c7d2fe;
  border-radius: 10px;
  background: #f8faff;
  font-size: 13px;
  color: #4b5563;
}

.edit-hotel select {
  flex: 1 1 240px;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: #111827;
  font-size: 13px;
}

.edit-hint-inline {
  color: #6b7280;
  font-size: 12px;
}

.edit-actions {
  grid-column: 1 / -1;
  display: flex;
  justify-content: flex-end;
  gap: 6px;
}

.edit-actions button {
  width: 30px;
  height: 26px;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  background: #fff;
  color: #4b5563;
  cursor: pointer;
  line-height: 1;
}

.edit-actions button:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.edit-actions .edit-del {
  color: #dc2626;
  border-color: #fecaca;
}

.edit-add {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.edit-add input {
  flex: 1;
  min-width: 0;
  padding: 7px 10px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  font-size: 13px;
}

.edit-add button {
  padding: 7px 12px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: #374151;
  font-size: 13px;
  cursor: pointer;
  white-space: nowrap;
}

.edit-footer {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  padding-top: 4px;
}

.edit-save {
  background: #2563eb;
  border-color: #2563eb;
  color: #fff;
}

.edit-save:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.day {
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
}

.day header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.day-no {
  margin-right: 8px;
  padding: 2px 8px;
  border-radius: 6px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
}

.day-cost {
  color: #6b7280;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.segments {
  margin: 10px 0 0;
  padding: 0;
  list-style: none;
}

.segments li {
  display: grid;
  grid-template-columns: 48px 46px minmax(0, 1fr) 66px;
  gap: 8px;
  align-items: baseline;
  padding: 6px 0;
  border-top: 1px dashed #f1f5f9;
  font-size: 13px;
}

.seg-type {
  color: #2563eb;
  font-size: 12px;
}

.seg-time {
  color: #6b7280;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.seg-cost {
  text-align: right;
  color: #4b5563;
  font-variant-numeric: tabular-nums;
}

.seg-note {
  grid-column: 3 / -1;
  color: #9ca3af;
  font-size: 12px;
}

.seg-slot {
  display: inline-block;
  margin-right: 6px;
  padding: 0 6px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
  font-style: normal;
  line-height: 18px;
}

.seg-place {
  grid-column: 3 / -1;
  color: #9ca3af;
  font-size: 12px;
}

.seg-hop {
  grid-column: 3 / -1;
  color: #047857;
  font-size: 12px;
}

.export-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}

.export-btn {
  padding: 4px 10px;
  border: 1px solid #d1d5db;
  border-radius: 999px;
  background: #fff;
  color: #374151;
  font-size: 12px;
  cursor: pointer;
}

.export-btn:hover {
  border-color: #2563eb;
  color: #2563eb;
}

.export-hint {
  color: #059669;
  font-size: 12px;
}

.tips {
  margin-top: 18px;
}

.tips ul {
  margin: 0;
  padding-left: 18px;
  color: #4b5563;
  font-size: 13px;
  line-height: 1.8;
}

.notice {
  margin-top: 14px;
  padding: 9px 11px;
  border-radius: 8px;
  background: #fffbeb;
  color: #92400e;
  font-size: 12px;
}

.origin-note {
  margin-top: 14px;
  padding: 9px 11px;
  border-radius: 8px;
  background: #eff6ff;
  color: #1e4e8c;
  font-size: 12px;
}

.data-note {
  margin-top: 14px;
  padding: 10px 12px;
  border: 1px solid #eef0f3;
  border-radius: 8px;
  background: #fafafa;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.7;
}

.data-note h3 {
  margin: 0 0 4px;
  color: #9ca3af;
  font-size: 11px;
  font-weight: 500;
  letter-spacing: 0.04em;
}

.data-note ul {
  margin: 0;
  padding-left: 16px;
}

.transfer {
  margin-top: 14px;
  padding: 10px 12px;
  border: 1px solid #eef0f3;
  border-radius: 8px;
  background: #ffffff;
  font-size: 12px;
  line-height: 1.7;
}

.transfer h3 {
  margin: 0 0 6px;
  color: #9ca3af;
  font-size: 11px;
  font-weight: 500;
  letter-spacing: 0.04em;
}

.transfer ul {
  margin: 0;
  padding: 0;
  list-style: none;
}

.transfer li {
  display: flex;
  gap: 10px;
  align-items: baseline;
  color: #374151;
}

.transfer li + li {
  margin-top: 4px;
}

.transfer strong {
  color: #111827;
  font-weight: 600;
}

.transfer-mode {
  display: inline-block;
  padding: 1px 6px;
  margin-right: 6px;
  border-radius: 4px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
  line-height: 16px;
}

.transfer-time {
  color: #4b5563;
}

.transfer-meta {
  margin-left: auto;
  color: #9ca3af;
}

.composer {
  padding: 12px 16px 14px;
  border-top: 1px solid #e5e7eb;
  background: #ffffff;
}

.samples {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.chip {
  padding: 6px 10px;
  border: 1px dashed #c7d2fe;
  border-radius: 999px;
  background: #f5f8ff;
  color: #3730a3;
  font-size: 12px;
  cursor: pointer;
}

.input-row {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}

textarea {
  flex: 1;
  padding: 10px 12px;
  border: 1px solid #d1d5db;
  border-radius: 10px;
  font: inherit;
  color: inherit;
  resize: none;
}

textarea:focus {
  border-color: #2563eb;
  outline: 2px solid #dbeafe;
}

textarea:disabled {
  background: #f9fafb;
  color: #9ca3af;
}

.send {
  padding: 10px 18px;
  border: 1px solid #2563eb;
  border-radius: 10px;
  background: #2563eb;
  color: #ffffff;
  font: inherit;
  cursor: pointer;
}

.send:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.ghost {
  padding: 9px 14px;
  border: 1px solid #d1d5db;
  border-radius: 10px;
  background: #ffffff;
  color: #374151;
  font: inherit;
  cursor: pointer;
}

.hint {
  margin: 8px 0 0;
  color: #9ca3af;
  font-size: 12px;
}

@media (max-width: 720px) {
  .chat {
    height: calc(100vh - 96px);
    border-radius: 0;
    border-left: 0;
    border-right: 0;
  }

  .metrics {
    flex-wrap: wrap;
  }

  .segments li {
    grid-template-columns: 44px minmax(0, 1fr) 60px;
  }

  .seg-time {
    display: none;
  }
}

/* 旅行背景融合：三栏使用统一的轻玻璃质感，保留消息和输入区的可读性 */
.sessions,
.chat,
.trip {
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: 0 18px 50px rgba(15, 23, 42, 0.12);
  backdrop-filter: blur(14px) saturate(1.25);
  -webkit-backdrop-filter: blur(14px) saturate(1.25);
}

.sessions {
  background: rgba(255, 255, 255, 0.5);
}

.chat {
  background: rgba(255, 255, 255, 0.66);
}

.trip {
  background: rgba(255, 255, 255, 0.58);
}

.session {
  background: rgba(255, 255, 255, 0.58);
}

.session:hover {
  background: rgba(255, 255, 255, 0.78);
  border-color: rgba(199, 210, 254, 0.9);
}

.session--active {
  background: rgba(219, 234, 254, 0.84);
  border-color: rgba(37, 99, 235, 0.36);
}

.chat-head,
.composer {
  border-color: rgba(148, 163, 184, 0.24);
}

.messages {
  background: transparent;
}

.composer {
  background: rgba(255, 255, 255, 0.52);
  backdrop-filter: blur(11px);
  -webkit-backdrop-filter: blur(11px);
}

.chip {
  background: rgba(255, 255, 255, 0.68);
  border-color: rgba(199, 210, 254, 0.82);
}

textarea {
  background: rgba(255, 255, 255, 0.82);
}

.ghost {
  background: rgba(255, 255, 255, 0.72);
}

:deep(.kg-panel) {
  border: 1px solid rgba(255, 255, 255, 0.72);
  background: rgba(255, 255, 255, 0.58);
  box-shadow: 0 18px 50px rgba(15, 23, 42, 0.12);
  backdrop-filter: blur(14px) saturate(1.25);
  -webkit-backdrop-filter: blur(14px) saturate(1.25);
}

:deep(.trip-map) {
  border-color: rgba(255, 255, 255, 0.68);
  background: rgba(248, 250, 252, 0.56);
}

/* 右侧知识库与行程地图合并为同一个玻璃面板，仅用分隔线区分 */
.kg {
  gap: 0;
  padding: 0;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.58);
  box-shadow: 0 18px 50px rgba(15, 23, 42, 0.12);
  backdrop-filter: blur(14px) saturate(1.25);
  -webkit-backdrop-filter: blur(14px) saturate(1.25);
}

.kg > :deep(.kg-panel),
.kg > .trip {
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  backdrop-filter: none;
  -webkit-backdrop-filter: none;
}

.kg > :deep(.kg-panel) {
  padding: 14px 16px 12px;
}

.kg > .trip {
  gap: 8px;
  padding: 14px 16px 16px;
  border-top: 1px solid rgba(148, 163, 184, 0.24);
}

@media (max-width: 1120px) {
  .kg {
    flex-direction: row;
  }

  .kg > .trip {
    border-top: 0;
    border-left: 1px solid rgba(148, 163, 184, 0.24);
  }
}

@media (max-width: 900px) {
  .kg {
    flex-direction: column;
  }

  .kg > .trip {
    border-left: 0;
    border-top: 1px solid rgba(148, 163, 184, 0.24);
  }
}

/* 三栏合并为一个整体玻璃工作台，仅保留栏间分隔线 */
.planner-shell {
  gap: 0;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.58);
  box-shadow: 0 22px 60px rgba(15, 23, 42, 0.14);
  backdrop-filter: blur(15px) saturate(1.25);
  -webkit-backdrop-filter: blur(15px) saturate(1.25);
  overflow: hidden;
}

.sessions,
.chat,
.kg {
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  backdrop-filter: none;
  -webkit-backdrop-filter: none;
}

.sessions {
  border-right: 1px solid rgba(148, 163, 184, 0.24);
}

.chat {
  border-right: 1px solid rgba(148, 163, 184, 0.24);
}

.kg {
  padding: 0;
}

@media (max-width: 1120px) {
  .planner-shell {
    border-radius: 16px;
  }

  .chat {
    border-right: 0;
  }

  .kg {
    border-top: 1px solid rgba(148, 163, 184, 0.24);
  }
}

@media (max-width: 900px) {
  .sessions,
  .chat {
    border-right: 0;
    border-bottom: 1px solid rgba(148, 163, 184, 0.24);
  }

  .kg {
    border-top: 0;
  }
}

/* 统一对话排版：固定头像列、消息宽度、气泡圆角与段落间距 */
.messages {
  gap: 22px;
  padding: 26px clamp(18px, 3vw, 34px) 22px;
  scrollbar-width: thin;
  scrollbar-color: rgba(148, 163, 184, 0.55) transparent;
}

.messages::-webkit-scrollbar {
  width: 8px;
}

.messages::-webkit-scrollbar-thumb {
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.45);
}

.msg {
  width: 100%;
  max-width: 880px;
  gap: 12px;
  margin: 0 auto;
}

.msg--user {
  /* row-reverse 下 flex-start 才是物理右侧 */
  justify-content: flex-start;
}

.avatar {
  width: 64px;
  height: 64px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: 0 6px 16px rgba(15, 23, 42, 0.14);
}

.msg--assistant .avatar {
  background: linear-gradient(135deg, #2563eb, #38bdf8);
}

.avatar--ai {
  padding: 0;
  object-fit: cover;
  background: #ffffff;
  border-color: rgba(255, 255, 255, 0.92);
}

.msg--user .avatar {
  background: linear-gradient(135deg, #0f172a, #334155);
}

.bubble {
  max-width: min(720px, 86%);
  padding: 13px 16px;
  border-radius: 16px;
  line-height: 1.75;
}

.msg--assistant .bubble {
  border-color: rgba(226, 232, 240, 0.92);
  border-bottom-left-radius: 6px;
  background: rgba(255, 255, 255, 0.88);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.06);
}

.msg--user .bubble {
  max-width: min(680px, 82%);
  border-color: rgba(37, 99, 235, 0.96);
  border-bottom-right-radius: 6px;
  background: linear-gradient(135deg, #2563eb, #1d4ed8);
  box-shadow: 0 10px 26px rgba(37, 99, 235, 0.22);
}

.msg--assistant .bubble:has(.clarify),
.msg--assistant .bubble:has(.itinerary) {
  width: 100%;
  max-width: 100%;
}

.text {
  font-size: 14.5px;
}

.text :deep(p) {
  margin: 0 0 8px;
}

.text :deep(p:last-child) {
  margin-bottom: 0;
}

.text :deep(ul),
.text :deep(ol) {
  margin: 8px 0 0;
  padding-left: 20px;
}

.text :deep(li + li) {
  margin-top: 4px;
}

.msg--user .text :deep(a) {
  color: #dbeafe;
}

@media (max-width: 760px) {
  .messages {
    gap: 18px;
    padding: 20px 14px;
  }

  .msg {
    gap: 9px;
  }

  .avatar {
    width: 48px;
    height: 48px;
    font-size: 14px;
  }

  .bubble {
    max-width: calc(100% - 38px);
    padding: 11px 13px;
    border-radius: 14px;
  }

  .msg--user .bubble {
    max-width: calc(100% - 38px);
  }
}

/* 海岸旅行背景与连续玻璃工作台：参考设计稿的最终视觉层 */
.planner-page {
  position: relative;
  min-height: calc(100vh - 76px);
  margin: -24px;
  padding: 24px;
  background-image:
    linear-gradient(180deg, rgba(239, 248, 255, 0.64), rgba(224, 242, 254, 0.42)), var(--planner-bg);
  background-size: cover;
  background-position: center;
  background-attachment: scroll;
}

.planner-shell {
  grid-template-columns: 264px minmax(0, 920px) 348px;
  max-width: 1560px;
  border-radius: 24px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.58), rgba(255, 255, 255, 0.38));
  box-shadow:
    0 28px 80px rgba(15, 42, 78, 0.18),
    inset 0 1px 0 rgba(255, 255, 255, 0.82);
  backdrop-filter: blur(14px) saturate(1.32);
  -webkit-backdrop-filter: blur(14px) saturate(1.32);
}

.sessions {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.48), rgba(255, 255, 255, 0.28));
}

.chat {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.4), rgba(255, 255, 255, 0.22));
}

.kg {
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.46), rgba(255, 255, 255, 0.3));
}

.sessions-head {
  padding: 4px 6px 12px;
  color: #1e3a5f;
  font-size: 14px;
}

.session {
  padding: 11px 28px 11px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.56);
  box-shadow: 0 6px 18px rgba(30, 64, 175, 0.05);
}

.session:hover {
  border-color: rgba(96, 165, 250, 0.72);
  background: rgba(255, 255, 255, 0.76);
}

.session--active {
  border-color: rgba(37, 99, 235, 0.42);
  background: linear-gradient(135deg, rgba(219, 234, 254, 0.92), rgba(239, 246, 255, 0.72));
  box-shadow: 0 10px 24px rgba(37, 99, 235, 0.12);
}

.session strong {
  font-size: 13.5px;
}

.session span {
  color: #64748b;
}

.chat-head {
  padding: 20px 26px 16px;
  border-bottom-color: rgba(255, 255, 255, 0.58);
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.42), rgba(255, 255, 255, 0.16));
}

.eyebrow {
  margin-bottom: 7px;
  font-size: 12.5px;
  letter-spacing: 0.11em;
}

.chat-head h1 {
  font-size: 25px;
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.phase {
  padding: 6px 14px;
  border: 1px solid rgba(255, 255, 255, 0.7);
  border-radius: 999px;
  box-shadow: 0 5px 14px rgba(15, 23, 42, 0.06);
}

.phase--idle {
  background: rgba(248, 235, 207, 0.92);
  color: #9a6b2f;
}

.chat-head .ghost {
  min-height: 40px;
  padding: 0 18px;
  border-color: rgba(147, 197, 253, 0.82);
  border-radius: 13px;
  background: rgba(255, 255, 255, 0.78);
  color: #1d4ed8;
  font-weight: 650;
  box-shadow: 0 8px 20px rgba(37, 99, 235, 0.1);
  transition:
    transform 0.18s ease,
    background 0.18s ease,
    box-shadow 0.18s ease;
}

.chat-head .ghost:hover {
  transform: translateY(-1px);
  background: rgba(255, 255, 255, 0.96);
  box-shadow: 0 12px 26px rgba(37, 99, 235, 0.16);
}

.composer {
  margin: 0 18px 18px;
  padding: 14px 16px 12px;
  border: 1px solid rgba(255, 255, 255, 0.46);
  border-radius: 20px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.34), rgba(255, 255, 255, 0.2));
  box-shadow:
    0 14px 34px rgba(56, 116, 184, 0.07),
    inset 0 1px 0 rgba(255, 255, 255, 0.58);
  backdrop-filter: blur(12px) saturate(1.12);
  -webkit-backdrop-filter: blur(12px) saturate(1.12);
}

.samples {
  gap: 8px;
  margin-bottom: 10px;
}

.chip {
  padding: 7px 12px;
  border: 1px solid rgba(174, 207, 244, 0.58);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.28);
  color: #3d6fae;
  box-shadow: none;
  transition:
    transform 0.16s ease,
    background 0.16s ease,
    border-color 0.16s ease;
}

.chip:hover {
  transform: translateY(-1px);
  border-color: rgba(104, 158, 226, 0.72);
  background: rgba(255, 255, 255, 0.52);
}

textarea {
  height: 48px;
  min-height: 48px;
  max-height: 144px;
  padding: 12px 15px;
  line-height: 1.55;
  border-color: rgba(198, 222, 248, 0.58);
  border-radius: 15px;
  background: rgba(255, 255, 255, 0.34);
  color: #334e68;
  box-shadow: inset 0 1px 2px rgba(56, 116, 184, 0.03);
  overflow-y: auto;
}

textarea::placeholder {
  color: #8aa0b8;
}

textarea:focus {
  border-color: rgba(112, 169, 238, 0.82);
  outline: 0;
  background: rgba(255, 255, 255, 0.52);
  box-shadow: 0 0 0 3px rgba(96, 165, 250, 0.11);
}

.send {
  align-self: flex-end;
  min-height: 48px;
  padding: 0 27px;
  border-color: transparent;
  border-radius: 14px;
  background: linear-gradient(135deg, #6aa5f7, #3f83ed);
  box-shadow: 0 9px 20px rgba(63, 131, 237, 0.18);
  color: #ffffff;
  font-weight: 650;
  transition:
    transform 0.16s ease,
    box-shadow 0.16s ease,
    background 0.16s ease;
}

.send:disabled {
  opacity: 1;
  background: linear-gradient(135deg, #b8d2f6, #a7c6f2);
  box-shadow: none;
  color: rgba(255, 255, 255, 0.92);
  cursor: not-allowed;
}

.send:not(:disabled):hover {
  transform: translateY(-1px);
  background: linear-gradient(135deg, #5b9af5, #2f74e6);
  box-shadow: 0 12px 26px rgba(63, 131, 237, 0.24);
}

.hint {
  margin-top: 9px;
  color: #7890a8;
}

:deep(.kg-panel) {
  padding: 18px 18px 14px;
  border: 0;
  background: transparent;
  box-shadow: none;
  backdrop-filter: none;
  -webkit-backdrop-filter: none;
}

:deep(.kg-panel__head) {
  color: #1e3a5f;
  font-size: 15px;
}

:deep(.kg-panel__empty) {
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.75;
}

.kg > .trip {
  padding: 16px 18px 18px;
}

.trip-head {
  color: #1e3a5f;
  font-size: 15px;
}

@media (max-width: 1360px) {
  .planner-shell {
    grid-template-columns: 220px minmax(0, 1fr) 310px;
  }
}

@media (max-width: 1120px) {
  .planner-shell {
    grid-template-columns: 220px minmax(0, 1fr);
  }
}

@media (max-width: 900px) {
  .planner-shell {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 680px) {
  .planner-page {
    min-height: calc(100vh - 64px);
    margin: -16px;
    padding: 16px;
    background-attachment: scroll;
  }

  .chat-head {
    padding: 16px 18px 14px;
  }

  .chat-head h1 {
    font-size: 21px;
  }

  .composer {
    margin: 0 12px 12px;
    padding: 13px 13px 11px;
    border-radius: 17px;
  }
}
</style>
