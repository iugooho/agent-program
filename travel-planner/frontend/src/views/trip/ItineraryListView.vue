<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

import { adoptItinerary, deleteItinerary, fetchItineraries } from '@/api/trip'
import { fetchTripPlans } from '@/api/trips'
import type { ItinerarySummaryResponse } from '@/api/schema'

const router = useRouter()

const keyword = ref('')
const items = ref<ItinerarySummaryResponse[]>([])
const nextCursor = ref<number | null>(null)
const hasMore = ref(false)
const loading = ref(false)
const error = ref('')
const deletingId = ref<number | null>(null)
const adopting = ref(false)

onMounted(() => {
  void refresh()
})

async function refresh(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const page = await fetchItineraries({ keyword: keyword.value || undefined, size: 10 })
    items.value = page.items
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = Boolean(page.hasMore)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程列表加载失败'
  } finally {
    loading.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!hasMore.value || nextCursor.value === null) {
    return
  }
  loading.value = true
  error.value = ''
  try {
    const page = await fetchItineraries({
      keyword: keyword.value || undefined,
      cursor: nextCursor.value,
      size: 10
    })
    items.value = [...items.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = Boolean(page.hasMore)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '更多行程加载失败'
  } finally {
    loading.value = false
  }
}

async function remove(item: ItinerarySummaryResponse): Promise<void> {
  if (!window.confirm(`确认删除“${item.title}”吗？删除后不可恢复。`)) {
    return
  }
  deletingId.value = item.id
  error.value = ''
  try {
    await deleteItinerary(item.id)
    items.value = items.value.filter((row) => row.id !== item.id)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程删除失败'
  } finally {
    deletingId.value = null
  }
}

async function adoptLatest(): Promise<void> {
  adopting.value = true
  error.value = ''
  try {
    const plans = await fetchTripPlans()
    if (plans.length === 0) {
      error.value = '还没有可采纳的规划，请先去“行程规划”生成一份。'
      return
    }
    const adopted = await adoptItinerary(plans[0].id)
    await router.push({ name: 'itinerary-detail', params: { id: adopted.id } })
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '采纳规划失败'
  } finally {
    adopting.value = false
  }
}

function openDetail(item: ItinerarySummaryResponse): void {
  void router.push({ name: 'itinerary-detail', params: { id: item.id } })
}

function openShare(item: ItinerarySummaryResponse): void {
  if (!item.shareToken) {
    return
  }
  void router.push({ name: 'itinerary-share', params: { token: item.shareToken } })
}

function formatCost(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `¥${value.toFixed(0)}`
}

function formatDay(value?: string | null): string {
  return value ? value : '未定日期'
}
</script>

<template>
  <section class="list-page">
    <header class="hero">
      <p class="eyebrow">我的行程</p>
      <h1>行程列表</h1>
      <p class="intro">按最近更新倒序浏览，支持关键词检索与游标翻页。</p>
    </header>

    <div class="toolbar">
      <input
        v-model="keyword"
        type="search"
        placeholder="搜索标题或目的地"
        @keyup.enter="refresh"
      />
      <button type="button" class="primary" :disabled="loading" @click="refresh">
        {{ loading ? '查询中…' : '搜索' }}
      </button>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div v-if="!loading && items.length === 0" class="empty">
      <p>还没有行程。可以先在「行程规划」生成一份，再回来采纳；也可以直接采纳最近一次规划。</p>
      <button type="button" class="primary" :disabled="adopting" @click="adoptLatest">
        {{ adopting ? '采纳中…' : '采纳最近一次规划' }}
      </button>
    </div>

    <ul class="cards">
      <li v-for="item in items" :key="item.id" class="card">
        <div class="card-head">
          <h2>{{ item.title }}</h2>
          <span class="status">{{ item.status }}</span>
        </div>
        <p class="meta">
          {{ (item.destinations ?? []).join(' · ') }} · {{ formatDay(item.startDate) }} ·
          {{ item.totalDays }} 天 · {{ formatCost(item.totalCost) }}
        </p>
        <p class="meta sub">版本 v{{ item.version }} · 更新于 {{ item.updateTime ?? '—' }}</p>
        <div class="actions">
          <button type="button" class="primary" @click="openDetail(item)">查看详情</button>
          <button type="button" :disabled="!item.shareToken" @click="openShare(item)">
            分享页
          </button>
          <button
            type="button"
            class="danger"
            :disabled="deletingId === item.id"
            @click="remove(item)"
          >
            {{ deletingId === item.id ? '删除中…' : '删除' }}
          </button>
        </div>
      </li>
    </ul>

    <button v-if="hasMore" type="button" class="more" :disabled="loading" @click="loadMore">
      加载更多
    </button>
  </section>
</template>

<style scoped>
.list-page {
  display: grid;
  gap: 20px;
  max-width: 960px;
  margin: 0 auto;
}

.hero h1 {
  margin: 4px 0 8px;
  font-size: clamp(26px, 4vw, 40px);
}

.eyebrow {
  margin: 0;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.12em;
}

.intro {
  margin: 0;
  color: #64748b;
}

.toolbar {
  display: flex;
  gap: 12px;
}

.toolbar input {
  flex: 1;
  padding: 12px 14px;
  border: 1px solid #cbd5e1;
  border-radius: 12px;
  font: inherit;
}

button {
  padding: 10px 18px;
  border: 1px solid #cbd5e1;
  border-radius: 12px;
  background: #ffffff;
  font: inherit;
  cursor: pointer;
}

button.primary {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

button.danger {
  border-color: #fecaca;
  color: #b91c1c;
}

button:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.cards {
  display: grid;
  gap: 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.card {
  padding: 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 14px 40px rgb(15 23 42 / 6%);
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-head h2 {
  margin: 0;
  font-size: 18px;
}

.status {
  padding: 4px 10px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
}

.meta {
  margin: 8px 0 0;
  color: #334155;
}

.meta.sub {
  color: #94a3b8;
  font-size: 13px;
}

.actions {
  display: flex;
  gap: 10px;
  margin-top: 14px;
}

.error {
  color: #b91c1c;
}

.empty {
  padding: 32px;
  border: 1px dashed #cbd5e1;
  border-radius: 16px;
  color: #64748b;
  text-align: center;
}

.more {
  justify-self: center;
}
</style>
