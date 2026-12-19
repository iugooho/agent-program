<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { fetchPortraitDetail, fetchPortraitUsers } from '@/api/portraitAdmin'
import type { PortraitUserDetailView, PortraitUserView } from '@/api/portraitAdmin'
import type { EventView, TagView } from '@/api/schema'
import { useAuthStore } from '@/stores/auth'
import { usePortraitStore } from '@/stores/portrait'
import { favorites } from '@/utils/favorites'

const auth = useAuthStore()
const portrait = usePortraitStore()
const router = useRouter()

const DEMO_TARGET = { targetType: 'ATTRACTION', targetId: '1024', targetName: '西湖' }
const AUTO_REFRESH_MS = 10_000

/** 左栏每页人数。8 条一屏，再多就盖过右侧画像本身。 */
const USER_PAGE_SIZE = 8

/**
 * 有 admin.user.read 的人看全站用户，其他人只看自己。
 *
 * <p>不是两套页面：同一个布局，左栏在无权限时整块不渲染，右侧照常显示自己的画像。
 * 这样普通用户点进「用户画像」不会撞上 403，管理员也不用额外记一个入口。</p>
 */
const adminMode = computed(() => auth.can('admin.user.read'))

const users = ref<PortraitUserView[]>([])
const userTotal = ref(0)
const userPage = ref(1)
const keyword = ref('')
const selectedId = ref<number | null>(null)
const detail = ref<PortraitUserDetailView | null>(null)

const listLoading = ref(false)
const detailLoading = ref(false)
const errorText = ref('')

function dismissError() {
  errorText.value = ''
  portrait.dismissError()
}

/* ---------------- 展示元信息 ---------------- */

const TYPE_META: Record<string, { label: string; color: string; icon: string }> = {
  ATTRACTION: { label: '景点', color: '#2563eb', icon: '⛰' },
  RESTAURANT: { label: '餐厅', color: '#ea580c', icon: '🍜' },
  HOTEL: { label: '酒店', color: '#0d9488', icon: '🏨' },
  ITINERARY: { label: '行程', color: '#7c3aed', icon: '🧭' },
  KEYWORD: { label: '关键词', color: '#db2777', icon: '🔍' },
  PAGE: { label: '页面', color: '#64748b', icon: '📄' }
}

const EVENT_ICON: Record<string, string> = {
  VIEW: '👁',
  SEARCH: '🔍',
  CLICK: '👆',
  LIKE: '👍',
  FAVORITE: '★',
  SHARE: '↗',
  DWELL: '⏱',
  EXPORT: '⬇'
}

function metaOf(type?: string) {
  return TYPE_META[type ?? ''] ?? { label: type ?? '未知', color: '#94a3b8', icon: '·' }
}

function categoryType(category?: string): string {
  const map: Record<string, string> = {
    attraction: 'ATTRACTION',
    restaurant: 'RESTAURANT',
    hotel: 'HOTEL'
  }
  return map[category ?? ''] ?? 'ATTRACTION'
}

/* ---------------- 当前展示哪一个用户 ---------------- */

/** 管理员选中自己时，行为也算「本人」，可以看收藏和演示面板。 */
const viewingSelf = computed(() => !adminMode.value || selectedId.value === auth.user?.id)

const currentTags = computed<TagView[]>(() =>
  adminMode.value ? (detail.value?.user.tags ?? []) : portrait.tags
)
const currentBehaviors = computed(() =>
  adminMode.value ? (detail.value?.behaviors ?? []) : portrait.behaviors
)
const currentEvents = computed<EventView[]>(() =>
  adminMode.value ? (detail.value?.events ?? []) : portrait.events
)
const currentTotal = computed(() =>
  adminMode.value ? (detail.value?.user.totalEvents ?? 0) : portrait.totalEvents
)
const currentRecent = computed(() =>
  adminMode.value ? (detail.value?.user.recent7dEvents ?? 0) : portrait.recent7dEvents
)
const currentLastEventAt = computed(() =>
  adminMode.value ? detail.value?.user.lastEventAt : portrait.profile?.lastEventAt
)

/** 标题上的人名：管理员看别人时是「昵称（账号）」，看自己时是「我的画像」。 */
const subjectName = computed(() => {
  if (!adminMode.value) {
    return auth.user?.nickname || auth.user?.username || '我'
  }
  const user = detail.value?.user
  if (!user) {
    return '未选择用户'
  }
  const nickname = user.nickname?.trim()
  const username = user.username?.trim()
  if (nickname && username && nickname !== username) {
    return `${nickname}（${username}）`
  }
  return nickname || username || `用户 #${user.userId}`
})

const subjectInitial = computed(() => (subjectName.value || '·').slice(0, 1))

/* ---------------- 派生数据 ---------------- */

const lastActiveText = computed(() => {
  const raw = currentLastEventAt.value
  const date = parseDate(raw)
  return date ? relativeTime(date) : '还没有行为'
})

const categoryStats = computed(() => {
  const totals = new Map<string, { score: number; count: number }>()
  for (const tag of currentTags.value) {
    const key = tag.targetType ?? 'PAGE'
    const current = totals.get(key) ?? { score: 0, count: 0 }
    current.score += tag.score ?? 0
    current.count += 1
    totals.set(key, current)
  }
  const sum = [...totals.values()].reduce((acc, item) => acc + item.score, 0)
  return [...totals.entries()]
    .map(([key, value]) => ({
      key,
      label: metaOf(key).label,
      color: metaOf(key).color,
      icon: metaOf(key).icon,
      score: Math.round(value.score * 10) / 10,
      count: value.count,
      percent: sum <= 0 ? 0 : Math.round((value.score * 1000) / sum) / 10
    }))
    .sort((a, b) => b.score - a.score)
})

const summaryText = computed(() => {
  if (currentTags.value.length === 0) {
    return '这个用户还没有足够的行为。可以先去首页逛逛地图、收藏喜欢的目的地，或提交一次行程规划。'
  }
  const top = currentTags.value[0]
  const topMeta = metaOf(top.targetType)
  const runnerUp = currentTags.value[1]
  const categoryLine = categoryStats.value[0]
  const parts = [
    `最感兴趣的是「${top.name}」（${topMeta.label}）`,
    runnerUp ? `其次是「${runnerUp.name}」` : '',
    categoryLine && categoryLine.percent >= 50
      ? `注意力有 ${categoryLine.percent}% 落在${categoryLine.label}上`
      : ''
  ].filter(Boolean)
  return `${parts.join('，')}。`
})

function tagWidth(tag: TagView): number {
  const max = currentTags.value[0]?.score ?? 0
  if (max <= 0) {
    return 0
  }
  return Math.max(4, Math.round(((tag.score ?? 0) * 100) / max))
}

const maxBehavior = computed(() =>
  currentBehaviors.value.reduce((max, item) => Math.max(max, item.count ?? 0), 1)
)

const groupedEvents = computed(() => {
  const groups: Array<{ label: string; items: EventView[] }> = []
  for (const event of currentEvents.value) {
    const label = dayLabel(event.createTime)
    const last = groups[groups.length - 1]
    if (last && last.label === label) {
      last.items.push(event)
    } else {
      groups.push({ label, items: [event] })
    }
  }
  return groups
})

const recentFavorites = computed(() => favorites.value.slice(0, 6))
const totalUserPages = computed(() => Math.max(1, Math.ceil(userTotal.value / USER_PAGE_SIZE)))
let detailSequence = 0
let autoTimer: number | null = null
let autoRefreshing = false
let alive = false

/** 每次实时读取可见性，避免控制流分析把 await 前后的页面状态当成同一个值。 */
function pageHidden(): boolean {
  return document.visibilityState === 'hidden'
}

/* ---------------- 数据加载 ---------------- */

async function loadUsers(targetPage = 1): Promise<void> {
  listLoading.value = true
  errorText.value = ''
  try {
    const result = await fetchPortraitUsers(keyword.value, targetPage, USER_PAGE_SIZE)
    users.value = result.items ?? []
    userTotal.value = result.total ?? 0
    userPage.value = result.page ?? targetPage
    // 选中项不在当前页时退到第一个人，避免右侧显示的人和左栏对不上
    const stillVisible = users.value.some((item) => item.userId === selectedId.value)
    if (!stillVisible) {
      selectedId.value = users.value[0]?.userId ?? null
    }
  } catch (error: unknown) {
    errorText.value = readError(error, '加载用户列表失败')
    users.value = []
    userTotal.value = 0
  } finally {
    listLoading.value = false
  }
}

async function loadDetail(userId: number, silent = false): Promise<void> {
  const sequence = ++detailSequence
  if (!silent) {
    detailLoading.value = true
    errorText.value = ''
  }
  try {
    const result = await fetchPortraitDetail(userId)
    // 后台请求晚回来时，用户可能已经切到另一个人；旧响应不能把当前画像盖掉。
    if (sequence !== detailSequence || selectedId.value !== userId) {
      return
    }
    detail.value = result
    if (silent) {
      errorText.value = ''
    }
  } catch (error: unknown) {
    if (sequence !== detailSequence || silent) {
      return
    }
    errorText.value = readError(error, '加载画像详情失败')
    detail.value = null
  } finally {
    if (sequence === detailSequence && !silent) {
      detailLoading.value = false
    }
  }
}

function selectUser(userId: number): void {
  if (selectedId.value === userId) {
    return
  }
  selectedId.value = userId
}

async function refresh(): Promise<void> {
  if (adminMode.value) {
    await loadUsers(userPage.value)
    if (selectedId.value !== null) {
      await loadDetail(selectedId.value)
    }
    return
  }
  await portrait.load()
}

/**
 * 后台静默拉一次最新画像。
 *
 * <p>不切加载态、不闪失败提示；保留管理员当前选中的人与页码，若用户正在手动
 * 搜索/刷新或详情请求还没回来就跳过这一拍，避免两个响应互相覆盖。</p>
 */
async function refreshSilently(): Promise<void> {
  if (!alive || pageHidden() || autoRefreshing || listLoading.value || detailLoading.value) {
    return
  }
  autoRefreshing = true
  try {
    if (!adminMode.value) {
      await portrait.load(true)
      return
    }
    const pageAtStart = userPage.value
    const keywordAtStart = keyword.value
    const selectedAtStart = selectedId.value
    let result: Awaited<ReturnType<typeof fetchPortraitUsers>>
    try {
      result = await fetchPortraitUsers(keywordAtStart, pageAtStart, USER_PAGE_SIZE)
    } catch {
      // 后台一拍失败保留上次成功画面，下一拍继续；不把离线抖动甩给正在讲解的人。
      return
    }
    if (
      !alive ||
      pageHidden() ||
      keyword.value !== keywordAtStart ||
      userPage.value !== pageAtStart ||
      listLoading.value
    ) {
      return
    }
    users.value = result.items ?? []
    userTotal.value = result.total ?? 0
    userPage.value = result.page ?? pageAtStart
    if (selectedId.value === null && users.value.length > 0) {
      selectedId.value = users.value[0].userId
      return
    }
    if (selectedAtStart !== null && selectedId.value === selectedAtStart) {
      await loadDetail(selectedAtStart, true)
    }
  } finally {
    autoRefreshing = false
  }
}

function scheduleAutoRefresh(): void {
  if (autoTimer !== null) {
    window.clearTimeout(autoTimer)
  }
  if (!alive || pageHidden()) {
    return
  }
  autoTimer = window.setTimeout(async () => {
    autoTimer = null
    if (!pageHidden()) {
      await refreshSilently()
    }
    scheduleAutoRefresh()
  }, AUTO_REFRESH_MS)
}

function startAutoRefresh(): void {
  if (!alive) {
    return
  }
  scheduleAutoRefresh()
  document.addEventListener('visibilitychange', handleVisibilityRefresh)
  window.addEventListener('focus', handleWindowFocus)
}

function stopAutoRefresh(): void {
  alive = false
  if (autoTimer !== null) {
    window.clearTimeout(autoTimer)
    autoTimer = null
  }
  document.removeEventListener('visibilitychange', handleVisibilityRefresh)
  window.removeEventListener('focus', handleWindowFocus)
}

function handleVisibilityRefresh(): void {
  if (document.visibilityState !== 'visible') {
    if (autoTimer !== null) {
      window.clearTimeout(autoTimer)
      autoTimer = null
    }
    return
  }
  void refreshSilently()
  scheduleAutoRefresh()
}

function handleWindowFocus(): void {
  void refreshSilently()
}

function goUserPage(target: number): void {
  if (target < 1 || target > totalUserPages.value || target === userPage.value) {
    return
  }
  void loadUsers(target)
}

watch(selectedId, (next) => {
  if (adminMode.value && next !== null) {
    void loadDetail(next)
  }
})

watch(keyword, () => {
  void loadUsers(1)
})

/* ---------------- 工具函数 ---------------- */

function readError(error: unknown, fallback: string): string {
  return error instanceof Error ? error.message : fallback
}

function dayLabel(value?: string): string {
  const date = parseDate(value)
  if (!date) {
    return '更早'
  }
  const today = new Date()
  const startOfToday = new Date(today.getFullYear(), today.getMonth(), today.getDate()).getTime()
  const startOfThatDay = new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()
  const diffDays = Math.floor((startOfToday - startOfThatDay) / 86_400_000)
  if (diffDays === 0) {
    return '今天'
  }
  if (diffDays === 1) {
    return '昨天'
  }
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit' }).format(date)
}

function relativeTime(date: Date): string {
  const diffMs = Date.now() - date.getTime()
  if (diffMs < 60_000) {
    return '刚刚'
  }
  if (diffMs < 3_600_000) {
    return `${Math.floor(diffMs / 60_000)} 分钟前`
  }
  if (diffMs < 86_400_000) {
    return `${Math.floor(diffMs / 3_600_000)} 小时前`
  }
  return `${Math.floor(diffMs / 86_400_000)} 天前`
}

function parseDate(value?: string): Date | null {
  if (!value) {
    return null
  }
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? null : date
}

function formatTime(value?: string): string {
  const date = parseDate(value)
  return date
    ? new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit' }).format(date)
    : ''
}

function dwellText(ms?: number): string {
  if (!ms || ms < 1_000) {
    return ''
  }
  const totalSeconds = Math.round(ms / 1000)
  const minutes = Math.floor(totalSeconds / 60)
  const seconds = totalSeconds % 60
  return minutes > 0 ? `停留 ${minutes} 分 ${seconds} 秒` : `停留 ${seconds} 秒`
}

function eventTargetName(event: EventView): string {
  return event.targetName || `${metaOf(event.targetType).label} · ${event.targetId ?? '—'}`
}

async function demo(type: string, dwellMs?: number): Promise<void> {
  await portrait.recordOne({
    type,
    targetType: DEMO_TARGET.targetType,
    targetId: DEMO_TARGET.targetId,
    targetName: DEMO_TARGET.targetName,
    dwellMs
  })
}

function goSearch(): void {
  void router.push({ name: 'search' })
}

onMounted(async () => {
  alive = true
  await portrait.load()
  if (adminMode.value) {
    await loadUsers(1)
    if (selectedId.value !== null) {
      await loadDetail(selectedId.value)
    }
  }
  if (alive) {
    startAutoRefresh()
  }
})

onBeforeUnmount(() => {
  stopAutoRefresh()
})
</script>

<template>
  <section class="portrait-page">
    <header class="page-head">
      <p class="eyebrow">{{ adminMode ? 'USER PORTRAITS' : 'BEHAVIOR PROFILE' }}</p>
      <div class="head-row">
        <div>
          <h1>用户画像</h1>
          <p class="subtitle">
            <template v-if="adminMode">
              全站用户的行为画像。浏览、搜索、地图点击、提交规划、收藏、分享与停留时长实时累加，
              旧行为按 14 天半衰期衰减；本页每 10 秒自动更新，选左侧某个人即可查看。
            </template>
            <template v-else> 当前账号没有查看他人画像的权限，这里显示的是你自己的画像。 </template>
          </p>
        </div>
        <div class="refresh-cluster">
          <span class="auto-refresh-note"><i aria-hidden="true"></i>每 10 秒自动更新</span>
          <button
            type="button"
            class="refresh"
            :disabled="listLoading || detailLoading"
            title="也可以立即刷新，切回本页时会自动更新"
            @click="refresh"
          >
            {{ listLoading || detailLoading ? '加载中…' : '立即刷新' }}
          </button>
        </div>
      </div>
    </header>

    <div v-if="errorText || portrait.error" class="alert" role="alert">
      <span>{{ errorText || portrait.error }}</span>
      <button type="button" @click="dismissError">知道了</button>
    </div>

    <div class="layout" :class="{ split: adminMode }">
      <!-- 左栏：用户名单。没有管理权限时整块不渲染 -->
      <aside v-if="adminMode" class="user-panel">
        <div class="panel-head">
          <h2>用户</h2>
          <span class="hint">共 {{ userTotal }} 人</span>
        </div>
        <input v-model="keyword" class="user-search" placeholder="账号 / 昵称 / 邮箱" />
        <ul v-if="users.length > 0" class="user-list">
          <li
            v-for="item in users"
            :key="item.userId"
            :class="{ active: item.userId === selectedId }"
            @click="selectUser(item.userId)"
          >
            <span class="avatar">{{ (item.nickname || item.username || '·').slice(0, 1) }}</span>
            <span class="user-main">
              <span class="user-name">
                {{ item.nickname || item.username }}
                <span v-if="item.userId === auth.user?.id" class="self-tag">我</span>
              </span>
              <span class="user-meta">
                {{ item.totalEvents }} 次行为 · {{ item.recent7dEvents }} 次近 7 天
              </span>
              <span v-if="item.tags.length > 0" class="user-tags">
                <span
                  v-for="tag in item.tags"
                  :key="`${item.userId}-${tag.targetType}-${tag.name}`"
                  class="user-tag"
                >
                  {{ tag.name }}
                </span>
              </span>
            </span>
            <span
              class="user-dot"
              :style="{ background: metaOf(item.tags[0]?.targetType).color }"
            />
          </li>
        </ul>
        <p v-else-if="!listLoading" class="empty">没有匹配的用户。</p>

        <div v-if="totalUserPages > 1" class="user-pager">
          <button
            type="button"
            :disabled="userPage <= 1 || listLoading"
            @click="goUserPage(userPage - 1)"
          >
            上一页
          </button>
          <span>{{ userPage }} / {{ totalUserPages }}</span>
          <button
            type="button"
            :disabled="userPage >= totalUserPages || listLoading"
            @click="goUserPage(userPage + 1)"
          >
            下一页
          </button>
        </div>
      </aside>

      <div class="content">
        <!-- 选中的人是谁：管理员看别人时必须先把身份亮出来 -->
        <section v-if="adminMode" class="subject">
          <span class="avatar avatar-lg">{{ subjectInitial }}</span>
          <div>
            <p class="subject-name">{{ subjectName }}</p>
            <p class="subject-meta">
              <template v-if="selectedId !== null">用户 #{{ selectedId }} · </template>
              最近活跃 {{ lastActiveText }}
            </p>
          </div>
        </section>

        <section class="hero">
          <div class="hero-main">
            <span class="hero-label">画像摘要</span>
            <p class="hero-text">{{ summaryText }}</p>
          </div>
          <dl class="hero-stats">
            <div>
              <dt>累计行为</dt>
              <dd>{{ currentTotal }}</dd>
            </div>
            <div>
              <dt>近 7 天</dt>
              <dd>{{ currentRecent }}</dd>
            </div>
            <div>
              <dt>最近活跃</dt>
              <dd class="hero-small">{{ lastActiveText }}</dd>
            </div>
          </dl>
        </section>

        <section v-if="categoryStats.length > 0" class="card">
          <header class="card-head">
            <h2>偏好构成</h2>
            <span class="hint">按已上榜兴趣的衰减得分计算</span>
          </header>
          <div class="stack" role="img" aria-label="各类别兴趣占比">
            <span
              v-for="item in categoryStats"
              :key="item.key"
              class="stack-seg"
              :style="{ width: `${item.percent}%`, background: item.color }"
              :title="`${item.label} ${item.percent}%`"
            />
          </div>
          <ul class="legend">
            <li v-for="item in categoryStats" :key="item.key">
              <span class="dot" :style="{ background: item.color }" />
              <span class="legend-label">{{ item.icon }} {{ item.label }}</span>
              <span class="legend-value">{{ item.percent }}%</span>
              <span class="legend-count">{{ item.count }} 条</span>
            </li>
          </ul>
        </section>

        <div class="grid">
          <section class="card">
            <header class="card-head">
              <h2>兴趣排行</h2>
              <span class="hint">按衰减得分排序</span>
            </header>
            <p v-if="currentTags.length === 0" class="empty">还没有足够的行为数据。</p>
            <ul v-else class="tag-list">
              <li
                v-for="(tag, index) in currentTags"
                :key="`${tag.targetType}-${tag.name}`"
                class="tag-row"
              >
                <span class="rank" :class="{ top: index === 0 }">{{ index + 1 }}</span>
                <span class="tag-main">
                  <span class="tag-title">
                    <span class="tag-name">{{ tag.name }}</span>
                    <span
                      class="chip"
                      :style="{
                        color: metaOf(tag.targetType).color,
                        background: `${metaOf(tag.targetType).color}14`
                      }"
                    >
                      {{ metaOf(tag.targetType).label }}
                    </span>
                  </span>
                  <span class="tag-bar">
                    <span
                      class="tag-fill"
                      :style="{
                        width: `${tagWidth(tag)}%`,
                        background: metaOf(tag.targetType).color
                      }"
                    />
                  </span>
                </span>
                <span class="tag-score">{{ tag.score?.toFixed(1) }}</span>
              </li>
            </ul>
          </section>

          <section class="card">
            <header class="card-head">
              <h2>行为分布</h2>
              <span class="hint">累计次数</span>
            </header>
            <p v-if="currentBehaviors.length === 0" class="empty">暂无行为记录。</p>
            <ul v-else class="behavior-list">
              <li v-for="item in currentBehaviors" :key="item.type" class="behavior-row">
                <span class="behavior-icon">{{ EVENT_ICON[item.type ?? ''] ?? '·' }}</span>
                <span class="behavior-label">{{ item.label }}</span>
                <span class="behavior-bar">
                  <span
                    class="behavior-fill"
                    :style="{ width: `${Math.round(((item.count ?? 0) * 100) / maxBehavior)}%` }"
                  />
                </span>
                <span class="behavior-count">{{ item.count }}</span>
              </li>
            </ul>
          </section>
        </div>

        <!-- 收藏是浏览器本地数据，只有看自己时才有意义 -->
        <section v-if="viewingSelf" class="card">
          <header class="card-head">
            <h2>我的收藏</h2>
            <span class="hint">收藏权重 5，是点击的 5 倍</span>
          </header>
          <p v-if="recentFavorites.length === 0" class="empty">
            还没有收藏。在首页地图资料卡点「收藏」，喜欢的目的地就会出现在这里。
          </p>
          <template v-else>
            <ul class="fav-grid">
              <li v-for="item in recentFavorites" :key="item.id" class="fav-item">
                <span
                  class="fav-bar"
                  :style="{ background: metaOf(categoryType(item.category)).color }"
                />
                <span class="fav-body">
                  <span class="fav-title">{{ item.title }}</span>
                  <span class="fav-meta">
                    {{ metaOf(categoryType(item.category)).icon }}
                    {{ metaOf(categoryType(item.category)).label }}
                    <template v-if="item.city"> · {{ item.city }}</template>
                  </span>
                </span>
              </li>
            </ul>
            <button v-if="!adminMode" type="button" class="link-btn" @click="goSearch">
              去首页地图看看
            </button>
          </template>
        </section>

        <section class="card">
          <header class="card-head">
            <h2>最近行为</h2>
            <span class="hint">最多 20 条</span>
          </header>
          <p v-if="currentEvents.length === 0" class="empty">还没有上过报的行为。</p>
          <div v-else class="timeline">
            <div v-for="group in groupedEvents" :key="group.label" class="day-group">
              <span class="day-label">{{ group.label }}</span>
              <ul class="event-list">
                <li v-for="(event, index) in group.items" :key="`${event.createTime}-${index}`">
                  <span class="event-icon">{{ EVENT_ICON[event.type ?? ''] ?? '·' }}</span>
                  <span class="event-type">{{ event.label }}</span>
                  <span class="event-target">{{ eventTargetName(event) }}</span>
                  <span class="event-meta">
                    <span v-if="dwellText(event.dwellMs)" class="event-dwell">
                      {{ dwellText(event.dwellMs) }}
                    </span>
                    <time>{{ formatTime(event.createTime) }}</time>
                  </span>
                </li>
              </ul>
            </div>
          </div>
        </section>

        <details v-if="viewingSelf" class="card demo">
          <summary>
            <span>埋点演示</span>
            <span class="hint">点一下立刻上报，用于验证链路</span>
          </summary>
          <div class="demo-actions">
            <button type="button" @click="demo('CLICK')">点击「西湖」</button>
            <button type="button" @click="demo('LIKE')">点赞</button>
            <button type="button" @click="demo('FAVORITE')">收藏</button>
            <button type="button" @click="demo('SHARE')">分享</button>
            <button type="button" @click="demo('DWELL', 60_000)">模拟停留 1 分钟</button>
          </div>
          <p class="demo-note">
            权重：搜索 1.5、点击 1、点赞 3、分享 4、收藏 5、停留每分钟 1 分（单次最多 10 分钟）。
          </p>
        </details>
      </div>
    </div>
  </section>
</template>

<script lang="ts">
export default {
  name: 'PortraitView'
}
</script>

<style scoped>
.portrait-page {
  max-width: 1180px;
  margin: 0 auto;
  display: grid;
  gap: 16px;
  padding-bottom: 24px;
}

.page-head {
  margin-bottom: 2px;
}

.eyebrow {
  margin: 0;
  font-size: 11px;
  letter-spacing: 0.14em;
  color: #64748b;
}

.head-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

h1 {
  margin: 4px 0 6px;
  font-size: 26px;
}

.subtitle {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  max-width: 680px;
  line-height: 1.7;
}

.refresh-cluster {
  display: flex;
  align-items: flex-end;
  flex: 0 0 auto;
  flex-direction: column;
  gap: 6px;
}

.auto-refresh-note {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--nv-muted, #64748b);
  font-size: 10px;
  letter-spacing: 0.035em;
  white-space: nowrap;
}

.auto-refresh-note i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #73d9c8;
  box-shadow: 0 0 8px rgba(115, 217, 200, 0.54);
}

.refresh {
  flex-shrink: 0;
  padding: 8px 16px;
  border-radius: 999px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  cursor: pointer;
  font-size: 13px;
  transition:
    border-color 0.15s ease,
    color 0.15s ease;
}

.refresh:hover:not(:disabled) {
  border-color: #2563eb;
  color: #1d4ed8;
}

.refresh:disabled {
  cursor: progress;
  color: #94a3b8;
}

/* 两栏：左名单固定宽，右侧画像是主体 */
.layout {
  display: grid;
  gap: 16px;
}

.layout.split {
  grid-template-columns: 268px minmax(0, 1fr);
  align-items: start;
}

.user-panel {
  display: grid;
  gap: 10px;
  padding: 14px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  position: sticky;
  top: 12px;
}

.panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.panel-head h2 {
  margin: 0;
  font-size: 15px;
}

.user-search {
  width: 100%;
  padding: 8px 10px;
  border: 1px solid #dbe3ef;
  border-radius: 10px;
  font-size: 13px;
  outline: none;
}

.user-search:focus {
  border-color: #93c5fd;
  box-shadow: 0 0 0 3px rgb(37 99 235 / 10%);
}

.user-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
  max-height: 560px;
  overflow-y: auto;
}

.user-list li {
  position: relative;
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr);
  gap: 9px;
  align-items: start;
  padding: 9px 10px;
  border: 1px solid transparent;
  border-radius: 11px;
  cursor: pointer;
  transition:
    background 0.15s ease,
    border-color 0.15s ease;
}

.user-list li:hover {
  background: #f8fafc;
}

.user-list li.active {
  background: #eff6ff;
  border-color: #bfdbfe;
}

.avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  background: #0f172a;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}

.avatar-lg {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  font-size: 17px;
}

.user-main {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.user-name {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.self-tag {
  padding: 0 5px;
  border-radius: 999px;
  background: #e0f2fe;
  color: #0369a1;
  font-size: 10px;
  font-weight: 500;
}

.user-meta {
  font-size: 11px;
  color: #94a3b8;
}

.user-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 2px;
}

.user-tag {
  max-width: 90px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 10px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-dot {
  position: absolute;
  top: 10px;
  right: 8px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

.user-pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: 12px;
  color: #64748b;
}

.user-pager button {
  padding: 5px 9px;
  border: 1px solid #dbe3ef;
  border-radius: 8px;
  background: #ffffff;
  font-size: 12px;
  cursor: pointer;
}

.user-pager button:disabled {
  color: #cbd5e1;
  cursor: not-allowed;
}

.content {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.subject {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border: 1px solid #dbe3ef;
  border-radius: 14px;
  background: #ffffff;
}

.subject-name {
  margin: 0;
  font-size: 15px;
  font-weight: 650;
}

.subject-meta {
  margin: 3px 0 0;
  font-size: 12px;
  color: #94a3b8;
}

.hero {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1fr);
  gap: 20px;
  padding: 20px 22px;
  border-radius: 18px;
  background: linear-gradient(135deg, #0f172a, #1e293b);
  color: #e2e8f0;
}

.hero-label {
  font-size: 11px;
  letter-spacing: 0.14em;
  color: #94a3b8;
}

.hero-text {
  margin: 8px 0 0;
  font-size: 17px;
  line-height: 1.65;
  font-weight: 500;
}

.hero-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 0;
  align-content: center;
  padding-left: 20px;
  border-left: 1px solid rgb(148 163 184 / 28%);
}

.hero-stats dt {
  font-size: 11px;
  color: #94a3b8;
}

.hero-stats dd {
  margin: 4px 0 0;
  font-size: 24px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}

.hero-stats dd.hero-small {
  font-size: 14px;
  font-weight: 500;
  color: #cbd5e1;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
}

.card {
  padding: 16px 18px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  display: grid;
  gap: 12px;
}

.card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.card-head h2 {
  margin: 0;
  font-size: 16px;
}

.hint {
  font-size: 12px;
  color: #94a3b8;
}

.empty {
  margin: 0;
  color: #94a3b8;
  font-size: 13px;
  line-height: 1.7;
}

.stack {
  display: flex;
  height: 12px;
  border-radius: 999px;
  overflow: hidden;
  background: #eef2f7;
}

.stack-seg {
  height: 100%;
  transition: width 0.3s ease;
}

.legend {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 8px;
}

.legend li {
  display: grid;
  grid-template-columns: 10px auto 56px 56px;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}

.dot {
  width: 10px;
  height: 10px;
  border-radius: 3px;
}

.legend-label {
  color: #334155;
}

.legend-value {
  text-align: right;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  color: #0f172a;
}

.legend-count {
  text-align: right;
  color: #94a3b8;
  font-size: 12px;
}

.tag-list,
.behavior-list,
.event-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 10px;
}

.tag-row {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr) 44px;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}

.rank {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 7px;
  background: #f1f5f9;
  color: #64748b;
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.rank.top {
  background: #0f172a;
  color: #ffffff;
}

.tag-main {
  display: grid;
  gap: 5px;
  min-width: 0;
}

.tag-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.tag-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
}

.chip {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
}

.tag-bar,
.behavior-bar {
  display: block;
  height: 7px;
  border-radius: 999px;
  background: #eef2f7;
  overflow: hidden;
}

.tag-fill,
.behavior-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  transition: width 0.3s ease;
}

.tag-score {
  text-align: right;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

.behavior-row {
  display: grid;
  grid-template-columns: 20px 64px minmax(0, 1fr) 40px;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

.behavior-icon {
  text-align: center;
  font-size: 13px;
}

.behavior-label {
  color: #334155;
}

.behavior-fill {
  background: linear-gradient(90deg, #38bdf8, #6366f1);
}

.behavior-count {
  text-align: right;
  color: #475569;
  font-variant-numeric: tabular-nums;
}

.fav-grid {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 10px;
}

.fav-item {
  display: flex;
  gap: 10px;
  padding: 10px 12px 10px 0;
  border: 1px solid #e8eef7;
  border-radius: 12px;
  overflow: hidden;
  background: #fbfdff;
}

.fav-bar {
  flex-shrink: 0;
  width: 4px;
  border-radius: 0 4px 4px 0;
}

.fav-body {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.fav-title {
  font-size: 13px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fav-meta {
  font-size: 12px;
  color: #94a3b8;
}

.link-btn {
  justify-self: start;
  padding: 0;
  border: none;
  background: none;
  color: #2563eb;
  font-size: 13px;
  cursor: pointer;
}

.timeline {
  display: grid;
  gap: 14px;
}

.day-group {
  display: grid;
  gap: 8px;
}

.day-label {
  font-size: 12px;
  color: #94a3b8;
  letter-spacing: 0.06em;
}

.event-list li {
  display: grid;
  grid-template-columns: 20px 48px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  font-size: 13px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #f8fafc;
  border-left: 3px solid #e2e8f0;
}

.event-icon {
  text-align: center;
  font-size: 13px;
}

.event-type {
  color: #0284c7;
  font-weight: 600;
}

.event-target {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.event-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  color: #64748b;
  font-size: 12px;
  white-space: nowrap;
}

.demo summary {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  cursor: pointer;
  font-size: 16px;
  font-weight: 600;
  list-style: none;
}

.demo summary::-webkit-details-marker {
  display: none;
}

.demo[open] summary {
  padding-bottom: 12px;
  border-bottom: 1px solid #eef2f7;
}

.demo-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 12px;
}

.demo-actions button {
  padding: 8px 14px;
  border-radius: 999px;
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  cursor: pointer;
  font-size: 13px;
}

.demo-actions button:hover {
  border-color: #2563eb;
  color: #1d4ed8;
}

.demo-note {
  margin: 0;
  font-size: 12px;
  color: #94a3b8;
}

.alert {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-radius: 12px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.alert button {
  border: none;
  background: transparent;
  color: inherit;
  cursor: pointer;
}

@media (max-width: 980px) {
  .layout.split {
    grid-template-columns: minmax(0, 1fr);
  }

  .user-panel {
    position: static;
  }
}

@media (max-width: 860px) {
  .hero {
    grid-template-columns: minmax(0, 1fr);
  }

  .hero-stats {
    padding-left: 0;
    border-left: none;
    border-top: 1px solid rgb(148 163 184 / 28%);
    padding-top: 14px;
  }
}
</style>
