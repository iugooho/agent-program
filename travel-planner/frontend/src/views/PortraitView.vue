<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { useRouter } from 'vue-router'

import type { EventView, TagView } from '@/api/schema'
import { usePortraitStore } from '@/stores/portrait'
import { flush, trackDwell, trackPageView } from '@/telemetry/track'
import { favorites } from '@/utils/favorites'

const portrait = usePortraitStore()
const router = useRouter()

const DEMO_TARGET = { targetType: 'ATTRACTION', targetId: '1024', targetName: '西湖' }
const PAGE_TARGET = { targetType: 'PAGE', targetId: 'portrait', targetName: '我的画像' }

let mountedAt = Date.now()

/**
 * 对象类型 → 展示元信息。
 *
 * <p>颜色是这套页面的主线索：兴趣排行、类别占比、行为时间轴都用同一套色，
 * 用户扫一眼就知道自己「偏吃还是偏玩」。</p>
 */
const TYPE_META: Record<string, { label: string; color: string; icon: string }> = {
  ATTRACTION: { label: '景点', color: '#2563eb', icon: '⛰' },
  RESTAURANT: { label: '餐厅', color: '#ea580c', icon: '🍜' },
  HOTEL: { label: '酒店', color: '#0d9488', icon: '🏨' },
  ITINERARY: { label: '行程', color: '#7c3aed', icon: '🧭' },
  KEYWORD: { label: '关键词', color: '#db2777', icon: '🔍' },
  PAGE: { label: '页面', color: '#64748b', icon: '📄' }
}

/** 行为类型 → 图标，时间轴上一眼分辨是「看」还是「藏」。 */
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

/**
 * 收藏条目里存的是检索页的类别（attraction / restaurant / hotel），
 * 画像这套用的是 targetType（ATTRACTION / ...），两边对一下才能共用配色。
 */
function categoryType(category?: string): string {
  const map: Record<string, string> = {
    attraction: 'ATTRACTION',
    restaurant: 'RESTAURANT',
    hotel: 'HOTEL'
  }
  return map[category ?? ''] ?? 'ATTRACTION'
}

/* ---------------- 派生数据 ---------------- */

/** 累计行为与近期活跃的「最近一次」文本。 */
const lastActiveText = computed(() => {
  const raw = portrait.profile?.lastEventAt
  if (!raw) {
    return '还没有行为'
  }
  const date = new Date(raw)
  if (Number.isNaN(date.getTime())) {
    return '还没有行为'
  }
  return relativeTime(date)
})

/**
 * 按对象类型汇总兴趣得分。
 *
 * <p>只统计后端返回的前 N 个标签，因此这里算的是「已上榜兴趣」的构成比例，
 * 用来回答「我更常看吃的还是玩的」，不是全量行为的精确占比。</p>
 */
const categoryStats = computed(() => {
  const totals = new Map<string, { score: number; count: number }>()
  for (const tag of portrait.tags) {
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

/** 一句话摘要：让人不用看图表也知道画像说了什么。 */
const summaryText = computed(() => {
  if (portrait.tags.length === 0) {
    return '还没有足够的行为。去检索页点几个景点、餐厅或酒店，这里会立刻长出你的偏好。'
  }
  const top = portrait.tags[0]
  const topMeta = metaOf(top.targetType)
  const runnerUp = portrait.tags[1]
  const categoryLine = categoryStats.value[0]
  const parts = [
    `最感兴趣的是「${top.name}」（${topMeta.label}）`,
    runnerUp ? `其次是「${runnerUp.name}」` : '',
    categoryLine && categoryLine.percent >= 50
      ? `从品类看，你的注意力有 ${categoryLine.percent}% 落在${categoryLine.label}上`
      : ''
  ].filter(Boolean)
  return `${parts.join('，')}。`
})

/** 兴趣排行的横条宽度：以第一名作为 100%，看相对差距。 */
function tagWidth(tag: TagView): number {
  const max = portrait.tags[0]?.score ?? 0
  if (max <= 0) {
    return 0
  }
  return Math.max(4, Math.round(((tag.score ?? 0) * 100) / max))
}

/**
 * 最近行为按天分组。
 *
 * <p>流水一股脑列 20 条看不出节奏，按「今天 / 昨天 / 日期」分开，
 * 才能看出「今天集中看餐厅」这种模式。</p>
 */
const groupedEvents = computed(() => {
  const groups: Array<{ label: string; items: EventView[] }> = []
  for (const event of portrait.events) {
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

/** 收藏夹只放最近 6 条，多了这一块会盖过画像本身。 */
const recentFavorites = computed(() => favorites.value.slice(0, 6))

/* ---------------- 工具函数 ---------------- */

function dayLabel(value?: string): string {
  const date = parseDate(value)
  if (!date) {
    return '更早'
  }
  const today = new Date()
  const startOfToday = new Date(today.getFullYear(), today.getMonth(), today.getDate()).getTime()
  const diffDays = Math.floor((startOfToday - new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime()) / 86_400_000)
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

/** 停留时长写成「2 分 30 秒」比百分比更好懂。 */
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
  mountedAt = Date.now()
  trackPageView('portrait', '我的画像')
  await portrait.load()
})

onBeforeUnmount(() => {
  trackDwell(PAGE_TARGET, Date.now() - mountedAt)
  void flush()
})
</script>

<template>
  <section class="portrait-page">
    <header class="page-head">
      <p class="eyebrow">BEHAVIOR PROFILE</p>
      <div class="head-row">
        <div>
          <h1>我的画像</h1>
          <p class="subtitle">
            点击、搜索、点赞、收藏、分享与停留时长会实时累加成兴趣特征，旧行为按 14 天半衰期衰减。
          </p>
        </div>
        <button type="button" class="refresh" :disabled="portrait.loading" @click="portrait.load">
          {{ portrait.loading ? '刷新中…' : '刷新画像' }}
        </button>
      </div>
    </header>

    <div v-if="portrait.error" class="alert" role="alert">
      <span>{{ portrait.error }}</span>
      <button type="button" @click="portrait.dismissError">知道了</button>
    </div>

    <!-- 摘要：先给结论，再给图表。不让人自己去读横条 -->
    <section class="hero">
      <div class="hero-main">
        <span class="hero-label">画像摘要</span>
        <p class="hero-text">{{ summaryText }}</p>
      </div>
      <dl class="hero-stats">
        <div>
          <dt>累计行为</dt>
          <dd>{{ portrait.totalEvents }}</dd>
        </div>
        <div>
          <dt>近 7 天</dt>
          <dd>{{ portrait.recent7dEvents }}</dd>
        </div>
        <div>
          <dt>最近活跃</dt>
          <dd class="hero-small">{{ lastActiveText }}</dd>
        </div>
      </dl>
    </section>

    <!-- 类别构成：一条堆叠条 + 图例，比四个并排的百分数好读 -->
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
      <!-- 兴趣排行：类别色点 + 相对条 + 分数 -->
      <section class="card">
        <header class="card-head">
          <h2>兴趣排行</h2>
          <span class="hint">按衰减得分排序</span>
        </header>
        <p v-if="portrait.tags.length === 0" class="empty">
          还没有足够的行为数据，去检索页点几个地方试试。
        </p>
        <ul v-else class="tag-list">
          <li v-for="(tag, index) in portrait.tags" :key="`${tag.targetType}-${tag.name}`" class="tag-row">
            <span class="rank" :class="{ top: index === 0 }">{{ index + 1 }}</span>
            <span class="tag-main">
              <span class="tag-title">
                <span class="tag-name">{{ tag.name }}</span>
                <span class="chip" :style="{ color: metaOf(tag.targetType).color, background: `${metaOf(tag.targetType).color}14` }">
                  {{ metaOf(tag.targetType).label }}
                </span>
              </span>
              <span class="tag-bar">
                <span
                  class="tag-fill"
                  :style="{ width: `${tagWidth(tag)}%`, background: metaOf(tag.targetType).color }"
                />
              </span>
            </span>
            <span class="tag-score">{{ tag.score?.toFixed(1) }}</span>
          </li>
        </ul>
      </section>

      <!-- 行为分布：保留六类行为的绝对次数 -->
      <section class="card">
        <header class="card-head">
          <h2>行为分布</h2>
          <span class="hint">累计次数</span>
        </header>
        <p v-if="portrait.behaviors.length === 0" class="empty">暂无行为记录。</p>
        <ul v-else class="behavior-list">
          <li v-for="item in portrait.behaviors" :key="item.type" class="behavior-row">
            <span class="behavior-icon">{{ EVENT_ICON[item.type ?? ''] ?? '·' }}</span>
            <span class="behavior-label">{{ item.label }}</span>
            <span class="behavior-bar">
              <span
                class="behavior-fill"
                :style="{ width: `${Math.round(((item.count ?? 0) * 100) / portrait.maxBehavior)}%` }"
              />
            </span>
            <span class="behavior-count">{{ item.count }}</span>
          </li>
        </ul>
      </section>
    </div>

    <!-- 收藏夹：与检索页共享同一份本地收藏 -->
    <section class="card">
      <header class="card-head">
        <h2>我的收藏</h2>
        <span class="hint">收藏权重 5，是点击的 5 倍</span>
      </header>
      <p v-if="recentFavorites.length === 0" class="empty">
        还没有收藏。在检索页点卡片右上角的心形就能收进来。
      </p>
      <template v-else>
        <ul class="fav-grid">
          <li v-for="item in recentFavorites" :key="item.id" class="fav-item">
            <span class="fav-bar" :style="{ background: metaOf(categoryType(item.category)).color }" />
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
        <button type="button" class="link-btn" @click="goSearch">去检索页看看</button>
      </template>
    </section>

    <!-- 最近行为：按天分组的时间轴 -->
    <section class="card">
      <header class="card-head">
        <h2>最近行为</h2>
        <span class="hint">最多 20 条</span>
      </header>
      <p v-if="portrait.events.length === 0" class="empty">还没有上过报的行为。</p>
      <div v-else class="timeline">
        <div v-for="group in groupedEvents" :key="group.label" class="day-group">
          <span class="day-label">{{ group.label }}</span>
          <ul class="event-list">
            <li v-for="(event, index) in group.items" :key="`${event.createTime}-${index}`">
              <span class="event-icon">{{ EVENT_ICON[event.type ?? ''] ?? '·' }}</span>
              <span class="event-type">{{ event.label }}</span>
              <span class="event-target">{{ eventTargetName(event) }}</span>
              <span class="event-meta">
                <span v-if="dwellText(event.dwellMs)" class="event-dwell">{{ dwellText(event.dwellMs) }}</span>
                <time>{{ formatTime(event.createTime) }}</time>
              </span>
            </li>
          </ul>
        </div>
      </div>
    </section>

    <!-- 演示面板收进折叠区：答辩要演示，日常看画像不需要它占版面 -->
    <details class="card demo">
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
  </section>
</template>

<script lang="ts">
export default {
  name: 'PortraitView'
}
</script>

<style scoped>
.portrait-page {
  max-width: 1100px;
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
  max-width: 620px;
  line-height: 1.7;
}

.refresh {
  flex-shrink: 0;
  padding: 8px 16px;
  border-radius: 999px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  cursor: pointer;
  font-size: 13px;
  transition: border-color 0.15s ease, color 0.15s ease;
}

.refresh:hover:not(:disabled) {
  border-color: #2563eb;
  color: #1d4ed8;
}

.refresh:disabled {
  cursor: progress;
  color: #94a3b8;
}

/* 摘要：深色底让页面第一屏就有重心，和下面的白卡形成层级 */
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
  grid-template-columns: repeat(auto-fit, minmax(340px, 1fr));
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

/* 偏好构成：一条满宽堆叠条 */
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

/* 兴趣排行 */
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

/* 行为分布 */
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

/* 收藏 */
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

/* 时间轴 */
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

/* 停留时长和时刻一起靠右，没有停留时也不会空出一列 */
.event-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  color: #64748b;
  font-size: 12px;
  white-space: nowrap;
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

.event-dwell,
.event-list time {
  color: #64748b;
  font-size: 12px;
  white-space: nowrap;
}

/* 演示折叠区 */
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