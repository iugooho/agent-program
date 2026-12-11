<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

import {
  fetchItinerary,
  fetchPlanningSessions,
  type PlanningSession
} from '@/features/planner/api'
import type { Itinerary } from '@/features/planner/types'
import TripItineraryDetail from '@/views/trip/TripItineraryDetail.vue'
import plannerTravelBg from '@/assets/planner-travel-bg.png'

const router = useRouter()

const keyword = ref('')
const sessions = ref<PlanningSession[]>([])
const loading = ref(false)
const error = ref('')

const selectedThreadId = ref<string | null>(null)
const itinerary = ref<Itinerary | null>(null)
const detailLoading = ref(false)
const detailError = ref('')
let detailRequestSeq = 0

/** 只有真正产生过 Agent 运行记录的会话，才作为“已生成行程”展示。 */
const generatedTrips = computed(() =>
  sessions.value.filter((session) => Boolean(session.latestRunId))
)

const filteredTrips = computed(() => {
  const word = keyword.value.trim().toLowerCase()
  if (!word) return generatedTrips.value
  return generatedTrips.value.filter((session) =>
    [session.title, session.lastMessagePreview]
      .join(' ')
      .toLowerCase()
      .includes(word)
  )
})

const selectedSession = computed(
  () => sessions.value.find((session) => session.threadId === selectedThreadId.value) ?? null
)

const stats = computed(() => ({
  total: generatedTrips.value.length,
  conversations: sessions.value.length
}))

onMounted(() => {
  void initialize()
})

async function initialize(): Promise<void> {
  await loadTrips()
  if (!selectedThreadId.value && generatedTrips.value.length > 0) {
    await selectTrip(generatedTrips.value[0])
  }
}

async function loadTrips(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    sessions.value = (await fetchPlanningSessions(1, 50)) ?? []
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程列表加载失败'
  } finally {
    loading.value = false
  }
}

async function selectTrip(session: PlanningSession): Promise<void> {
  selectedThreadId.value = session.threadId
  await loadItinerary(session)
}

async function loadItinerary(session: PlanningSession): Promise<void> {
  const requestSeq = ++detailRequestSeq
  detailLoading.value = true
  detailError.value = ''
  itinerary.value = null

  try {
    if (!session.latestRunId) {
      throw new Error('这条会话还没有生成可查看的行程成稿。')
    }

    const result = await fetchItinerary(session.tripId, session.latestRunId)
    if (requestSeq !== detailRequestSeq) return

    itinerary.value = result.itinerary
    if (!result.itinerary) {
      detailError.value = result.error || '行程成稿暂未生成，或对应的 Agent 运行记录已过期。'
    }
  } catch (reason: unknown) {
    if (requestSeq !== detailRequestSeq) return
    detailError.value = reason instanceof Error ? reason.message : '行程详情加载失败'
  } finally {
    if (requestSeq === detailRequestSeq) {
      detailLoading.value = false
    }
  }
}

function createTrip(): void {
  void router.push({ name: 'planner' })
}

function formatTime(value?: string | null): string {
  if (!value) return '时间未知'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  }).format(date)
}
</script>

<template>
  <section class="my-trips-page" :style="{ '--page-bg': `url(${plannerTravelBg})` }">
    <header class="page-head">
      <div>
        <p class="eyebrow">MY TRIPS</p>
        <h1>我的行程</h1>
        <p>左侧选择生成过的旅行方案，右侧直接查看完整日程与预算。</p>
      </div>
      <div class="head-actions">
        <div class="head-stat">
          <strong>{{ stats.total }}</strong>
          <span>份行程</span>
        </div>
        <button type="button" class="primary" @click="createTrip">生成新行程</button>
        <button type="button" class="ghost" :disabled="loading" @click="loadTrips">
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </header>

    <p v-if="error" class="page-error" role="alert">{{ error }}</p>

    <div v-if="loading && sessions.length === 0" class="initial-state">
      正在整理你的行程…
    </div>

    <div v-else-if="!error && generatedTrips.length === 0" class="initial-state empty">
      <div class="empty-art" aria-hidden="true">🧳</div>
      <h2>还没有生成的行程</h2>
      <p>在智能规划里告诉小风目的地、天数和偏好，生成的方案会自动出现在这里。</p>
      <button type="button" class="primary" @click="createTrip">去生成第一份行程</button>
    </div>

    <div v-else class="workspace">
      <aside class="trip-sidebar">
        <div class="sidebar-search">
          <span class="search-icon" aria-hidden="true">⌕</span>
          <input
            v-model="keyword"
            type="search"
            placeholder="搜索行程标题或摘要"
            aria-label="搜索我的行程"
          />
        </div>

        <div class="list-meta">
          <span>行程列表</span>
          <span>{{ filteredTrips.length }} 份</span>
        </div>

        <div class="trip-list-scroll">
          <div v-if="filteredTrips.length === 0" class="list-empty">
            没有匹配的行程，换个关键词试试。
          </div>

          <ul v-else class="trip-list">
            <li v-for="trip in filteredTrips" :key="trip.threadId">
              <button
                type="button"
                class="trip-item"
                :class="{ active: trip.threadId === selectedThreadId }"
                @click="selectTrip(trip)"
              >
                <span class="item-top">
                  <span class="item-title">{{ trip.title }}</span>
                  <time>{{ formatTime(trip.lastMessageTime) }}</time>
                </span>
                <span class="item-preview">{{ trip.lastMessagePreview || '暂无需求摘要' }}</span>
                <span class="item-footer">
                  <span>{{ trip.messageCount }} 条对话</span>
                  <span class="item-open">查看日程 →</span>
                </span>
              </button>
            </li>
          </ul>
        </div>
      </aside>

      <main class="detail-column">
        <TripItineraryDetail
          :session="selectedSession"
          :loading="detailLoading"
          :error="detailError"
          :itinerary="itinerary"
        />
      </main>
    </div>
  </section>
</template>

<style scoped>
.my-trips-page {
  min-height: calc(100vh - 76px);
  padding: 28px clamp(18px, 3.4vw, 48px) 44px;
  background:
    linear-gradient(180deg, rgb(239 248 255 / 84%), rgb(248 250 252 / 74%)),
    var(--page-bg) center / cover fixed;
}

.page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  max-width: 1440px;
  margin: 0 auto 22px;
}

.eyebrow {
  margin: 0 0 7px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.16em;
}

.page-head h1 {
  margin: 0;
  color: #0f172a;
  font-size: clamp(28px, 3.4vw, 42px);
  line-height: 1.12;
  letter-spacing: -0.03em;
}

.page-head p {
  margin: 10px 0 0;
  color: #64748b;
  font-size: 14px;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: 0 0 auto;
}

.head-stat {
  display: grid;
  place-items: center;
  min-width: 82px;
  padding: 10px 14px;
  border: 1px solid #bfdbfe;
  border-radius: 16px;
  background: rgb(255 255 255 / 72%);
}

.head-stat strong {
  color: #1d4ed8;
  font-size: 22px;
  line-height: 1;
}

.head-stat span {
  margin-top: 4px;
  color: #64748b;
  font-size: 12px;
}

button {
  min-height: 42px;
  padding: 0 18px;
  border: 1px solid #bfdbfe;
  border-radius: 14px;
  background: #ffffff;
  color: #1d4ed8;
  font: inherit;
  font-weight: 700;
  cursor: pointer;
  transition:
    transform 0.16s ease,
    border-color 0.16s ease,
    box-shadow 0.16s ease;
}

button:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: #60a5fa;
}

button.primary {
  border-color: #2563eb;
  background: linear-gradient(135deg, #3b82f6, #2563eb);
  color: #ffffff;
  box-shadow: 0 12px 26px rgb(37 99 235 / 24%);
}

button.ghost {
  background: rgb(239 246 255 / 76%);
}

button:disabled {
  cursor: not-allowed;
  opacity: 0.58;
}

.page-error,
.initial-state {
  max-width: 760px;
  margin: 28px auto;
  padding: 44px 30px;
  border: 1px dashed #93c5fd;
  border-radius: 24px;
  background: rgb(255 255 255 / 76%);
  color: #64748b;
  text-align: center;
}

.page-error {
  border-color: #fecaca;
  color: #b91c1c;
  background: rgb(254 242 242 / 84%);
}

.initial-state h2 {
  margin: 12px 0 8px;
  color: #0f172a;
}

.initial-state p {
  margin: 0 auto 20px;
  max-width: 520px;
  line-height: 1.75;
}

.empty-art {
  font-size: 46px;
}

.workspace {
  display: grid;
  grid-template-columns: minmax(330px, 390px) minmax(0, 1fr);
  gap: 22px;
  max-width: 1440px;
  margin: 0 auto;
  align-items: start;
}

.trip-sidebar {
  position: sticky;
  top: 92px;
  display: flex;
  flex-direction: column;
  max-height: calc(100vh - 116px);
  overflow: hidden;
  border: 1px solid rgb(255 255 255 / 76%);
  border-radius: 26px;
  background: rgb(255 255 255 / 80%);
  box-shadow: 0 22px 60px rgb(15 23 42 / 12%);
  backdrop-filter: blur(18px);
  -webkit-backdrop-filter: blur(18px);
}

.sidebar-search {
  display: flex;
  align-items: center;
  gap: 9px;
  margin: 16px 16px 10px;
  padding: 0 14px;
  border: 1px solid #bfdbfe;
  border-radius: 15px;
  background: #f8fbff;
}

.search-icon {
  color: #60a5fa;
  font-size: 22px;
}

.sidebar-search input {
  width: 100%;
  height: 44px;
  border: 0;
  outline: 0;
  background: transparent;
  color: #0f172a;
  font: inherit;
}

.list-meta {
  display: flex;
  justify-content: space-between;
  padding: 0 20px 10px;
  color: #94a3b8;
  font-size: 12px;
  font-weight: 700;
}

.trip-list-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 0 12px 14px;
}

.trip-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.trip-item {
  display: block;
  width: 100%;
  margin-bottom: 8px;
  padding: 15px 16px;
  border: 1px solid transparent;
  border-radius: 18px;
  background: transparent;
  color: inherit;
  text-align: left;
  box-shadow: none;
}

.trip-item:hover:not(:disabled) {
  transform: none;
  border-color: #bfdbfe;
  background: #f8fbff;
}

.trip-item.active {
  border-color: #93c5fd;
  background: linear-gradient(135deg, #eff6ff, #ffffff);
  box-shadow: 0 12px 28px rgb(37 99 235 / 12%);
}

.item-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.item-title {
  color: #0f172a;
  font-size: 15px;
  font-weight: 800;
  line-height: 1.45;
}

.item-top time {
  flex: 0 0 auto;
  color: #94a3b8;
  font-size: 11px;
  white-space: nowrap;
}

.item-preview {
  display: -webkit-box;
  margin-top: 7px;
  overflow: hidden;
  color: #64748b;
  font-size: 13px;
  line-height: 1.55;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.item-footer {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  margin-top: 11px;
  color: #94a3b8;
  font-size: 12px;
}

.item-open {
  color: #2563eb;
  font-weight: 800;
}

.list-empty {
  padding: 34px 18px;
  color: #64748b;
  font-size: 13px;
  text-align: center;
}

.detail-column {
  min-width: 0;
}

@media (max-width: 980px) {
  .workspace {
    grid-template-columns: 1fr;
  }

  .trip-sidebar {
    position: static;
    max-height: 380px;
  }
}

@media (max-width: 680px) {
  .my-trips-page {
    padding: 20px 14px 36px;
  }

  .page-head {
    flex-direction: column;
    align-items: stretch;
  }

  .head-actions {
    flex-wrap: wrap;
  }

  .head-stat {
    margin-right: auto;
  }
}
</style>
