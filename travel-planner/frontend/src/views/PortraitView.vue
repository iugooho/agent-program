<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'

import type { EventView } from '@/api/schema'
import { usePortraitStore } from '@/stores/portrait'
import { flush, trackDwell, trackPageView } from '@/telemetry/track'

const portrait = usePortraitStore()

const DEMO_TARGET = { targetType: 'ATTRACTION', targetId: '1024', targetName: '西湖' }
const PAGE_TARGET = { targetType: 'PAGE', targetId: 'portrait', targetName: '我的画像' }

let mountedAt = Date.now()

const lastEventLabel = computed(() => {
  const latest = portrait.events[0]
  return latest
    ? `${latest.label ?? latest.type} · ${latest.targetName ?? latest.targetId}`
    : '还没有行为'
})

onMounted(async () => {
  mountedAt = Date.now()
  trackPageView('portrait', '我的画像')
  await portrait.load()
})

onBeforeUnmount(() => {
  trackDwell(PAGE_TARGET, Date.now() - mountedAt)
  void flush()
})

async function demo(type: string, dwellMs?: number): Promise<void> {
  await portrait.recordOne({
    type,
    targetType: DEMO_TARGET.targetType,
    targetId: DEMO_TARGET.targetId,
    targetName: DEMO_TARGET.targetName,
    dwellMs
  })
}

function formatTime(value?: string): string {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return ''
  }
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  }).format(date)
}

function behaviorPercent(event: EventView): number {
  return Math.max(0, Math.min(100, Math.round((event.dwellMs ?? 0) / 600)))
}
</script>

<template>
  <section class="portrait-page">
    <header class="page-head">
      <div>
        <p class="eyebrow">BEHAVIOR PROFILE</p>
        <h1>我的画像</h1>
        <p class="subtitle">
          点击、点赞、收藏、分享与停留时长会实时累加为兴趣特征，旧行为按半衰期衰减。
        </p>
      </div>
      <button type="button" class="refresh" :disabled="portrait.loading" @click="portrait.load">
        {{ portrait.loading ? '刷新中…' : '刷新画像' }}
      </button>
    </header>

    <div v-if="portrait.error" class="alert" role="alert">
      <span>{{ portrait.error }}</span>
      <button type="button" @click="portrait.dismissError">知道了</button>
    </div>

    <section class="stat-row">
      <article class="stat">
        <span class="stat-label">累计行为</span>
        <strong>{{ portrait.totalEvents }}</strong>
      </article>
      <article class="stat">
        <span class="stat-label">近 7 天</span>
        <strong>{{ portrait.recent7dEvents }}</strong>
      </article>
      <article class="stat">
        <span class="stat-label">最近行为</span>
        <strong class="stat-text">{{ lastEventLabel }}</strong>
      </article>
    </section>

    <div class="grid">
      <section class="card">
        <header class="card-head">
          <h2>兴趣标签</h2>
          <span class="hint">按衰减得分排序</span>
        </header>
        <p v-if="portrait.tags.length === 0" class="empty">
          还没有足够的行为数据，先在下面点几下试试。
        </p>
        <ul v-else class="tag-list">
          <li v-for="tag in portrait.tags" :key="`${tag.targetType}-${tag.name}`" class="tag-row">
            <span class="tag-name">{{ tag.name }}</span>
            <span class="tag-bar">
              <span class="tag-fill" :style="{ width: `${tag.percent ?? 0}%` }" />
            </span>
            <span class="tag-score">{{ tag.score?.toFixed(1) }}</span>
          </li>
        </ul>
      </section>

      <section class="card">
        <header class="card-head">
          <h2>行为分布</h2>
          <span class="hint">点、赞、藏、分享、停留</span>
        </header>
        <p v-if="portrait.behaviors.length === 0" class="empty">暂无行为记录。</p>
        <ul v-else class="behavior-list">
          <li v-for="item in portrait.behaviors" :key="item.type" class="behavior-row">
            <span class="behavior-label">{{ item.label }}</span>
            <span class="behavior-bar">
              <span
                class="behavior-fill"
                :style="{
                  width: `${Math.round(((item.count ?? 0) * 100) / portrait.maxBehavior)}%`
                }"
              />
            </span>
            <span class="behavior-count">{{ item.count }}</span>
          </li>
        </ul>
      </section>
    </div>

    <section class="card demo">
      <header class="card-head">
        <h2>埋点演示</h2>
        <span class="hint">点击即上报，画像立刻变化</span>
      </header>
      <div class="demo-actions">
        <button type="button" @click="demo('CLICK')">点击「西湖」</button>
        <button type="button" @click="demo('LIKE')">点赞</button>
        <button type="button" @click="demo('FAVORITE')">收藏</button>
        <button type="button" @click="demo('SHARE')">分享</button>
        <button type="button" @click="demo('DWELL', 60_000)">模拟停留 1 分钟</button>
      </div>
      <p class="demo-note">
        权重：点击 1、点赞 3、分享 4、收藏 5、停留每分钟 1 分（单次最多 10 分钟）。
      </p>
    </section>

    <section class="card">
      <header class="card-head">
        <h2>最近行为</h2>
        <span class="hint">最多 20 条</span>
      </header>
      <p v-if="portrait.events.length === 0" class="empty">还没有上过报的行为。</p>
      <ul v-else class="event-list">
        <li v-for="(event, index) in portrait.events" :key="`${event.createTime}-${index}`">
          <span class="event-type">{{ event.label }}</span>
          <span class="event-target">
            {{ event.targetName || `${event.targetType}·${event.targetId}` }}
          </span>
          <span v-if="event.dwellMs" class="event-dwell">{{ behaviorPercent(event) }}% 时长</span>
          <time>{{ formatTime(event.createTime) }}</time>
        </li>
      </ul>
    </section>
  </section>
</template>

<style scoped>
.portrait-page {
  max-width: 1100px;
  margin: 0 auto;
  display: grid;
  gap: 16px;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.eyebrow {
  margin: 0;
  font-size: 11px;
  letter-spacing: 0.14em;
  color: #64748b;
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
}

.refresh {
  padding: 8px 16px;
  border-radius: 999px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  cursor: pointer;
}

.stat-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 12px;
}

.stat {
  padding: 14px 16px;
  border: 1px solid #dbe3ef;
  border-radius: 14px;
  background: #ffffff;
  display: grid;
  gap: 6px;
}

.stat-label {
  font-size: 12px;
  color: #64748b;
}

.stat strong {
  font-size: 24px;
  font-variant-numeric: tabular-nums;
}

.stat-text {
  font-size: 14px !important;
  font-weight: 600;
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

.tag-row,
.behavior-row {
  display: grid;
  grid-template-columns: 96px minmax(0, 1fr) 48px;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}

.tag-name,
.behavior-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tag-bar,
.behavior-bar {
  height: 8px;
  border-radius: 999px;
  background: #eef2f7;
  overflow: hidden;
}

.tag-fill,
.behavior-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #38bdf8, #6366f1);
}

.tag-score,
.behavior-count {
  text-align: right;
  color: #475569;
  font-variant-numeric: tabular-nums;
}

.demo-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.demo-actions button {
  padding: 8px 14px;
  border-radius: 999px;
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  cursor: pointer;
}

.demo-note {
  margin: 0;
  font-size: 12px;
  color: #94a3b8;
}

.event-list li {
  display: grid;
  grid-template-columns: 56px minmax(0, 1fr) auto auto;
  gap: 10px;
  align-items: center;
  font-size: 13px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #f8fafc;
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
</style>
