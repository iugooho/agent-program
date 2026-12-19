<script setup lang="ts">
import { computed } from 'vue'

import type { Itinerary, ItinerarySegment } from '@/features/planner/types'
import type { PlanningSession } from '@/features/planner/api'

const props = defineProps<{
  session: PlanningSession | null
  loading: boolean
  error: string
  itinerary: Itinerary | null
}>()

const budgetRows = computed(() => {
  const entries = Object.entries(props.itinerary?.budget_breakdown ?? {})
  const labels: Record<string, string> = {
    attractions: '景点门票',
    food: '餐饮美食',
    accommodation: '住宿',
    transport: '交通',
    shopping: '购物',
    other: '其他'
  }
  return entries
    .filter(([, value]) => typeof value === 'number' && value > 0)
    .map(([key, value]) => ({
      key,
      label: labels[key] ?? humanize(key),
      value
    }))
})

function humanize(key: string): string {
  return key.replace(/[_-]+/g, ' ').replace(/\b\w/g, (letter) => letter.toUpperCase())
}

function money(value?: number | null): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return `¥${Math.round(value).toLocaleString('zh-CN')}`
}

function segmentTime(segment: ItinerarySegment): string {
  if (!segment.start) return ''
  return segment.end ? `${segment.start} - ${segment.end}` : segment.start
}
</script>

<template>
  <div class="detail-shell">
    <div v-if="loading" class="detail-state" aria-live="polite">
      <span class="spinner" />
      <p>正在打开行程成稿…</p>
    </div>

    <div v-else-if="error" class="detail-state error" role="alert">
      <div class="state-icon">!</div>
      <h3>暂时无法展示这份行程</h3>
      <p>{{ error }}</p>
    </div>

    <div v-else-if="!itinerary" class="detail-state">
      <div class="state-icon">🧭</div>
      <h3>这份会话还没有可展示的成稿</h3>
      <p>可以在左侧选择其他已完成的行程。</p>
    </div>

    <article v-else class="itinerary-doc">
      <header class="doc-hero">
        <p class="eyebrow">ITINERARY</p>
        <h2>{{ itinerary.title || session?.title || '未命名行程' }}</h2>
        <div class="hero-meta">
          <span v-if="itinerary.destination">📍 {{ itinerary.destination }}</span>
          <span v-if="itinerary.days_count">🗓️ {{ itinerary.days_count }} 天</span>
          <span v-if="itinerary.people">👥 {{ itinerary.people }} 人</span>
          <span class="cost">
            预估总花费 <strong>{{ money(itinerary.estimated_total ?? itinerary.budget) }}</strong>
          </span>
        </div>
      </header>

      <p v-if="itinerary.narrative" class="narrative">{{ itinerary.narrative }}</p>

      <section v-if="budgetRows.length" class="budget-grid">
        <div v-for="row in budgetRows" :key="row.key" class="budget-item">
          <span>{{ row.label }}</span>
          <strong>{{ money(row.value) }}</strong>
        </div>
      </section>

      <section v-if="itinerary.days?.length" class="days">
        <div v-for="(day, dayIndex) in itinerary.days" :key="day.day ?? dayIndex" class="day-block">
          <header class="day-head">
            <span class="day-number">D{{ day.day ?? dayIndex + 1 }}</span>
            <div>
              <h3>第 {{ day.day ?? dayIndex + 1 }} 天</h3>
              <p>
                <span v-if="day.date">{{ day.date }}</span>
                <span v-if="day.city"> · {{ day.city }}</span>
              </p>
            </div>
            <span v-if="day.cost !== undefined" class="day-cost">{{ money(day.cost) }}</span>
          </header>

          <ul class="segments">
            <li
              v-for="(segment, index) in day.segments ?? []"
              :key="`${segment.name ?? 'item'}-${index}`"
            >
              <div class="segment-time">{{ segmentTime(segment) || '自由安排' }}</div>
              <div class="segment-body">
                <div class="segment-title-row">
                  <h4>{{ segment.name || segment.type_label || '安排' }}</h4>
                  <span v-if="segment.cost !== undefined" class="segment-cost">
                    {{ money(segment.cost) }}
                  </span>
                </div>
                <p v-if="segment.note" class="segment-note">{{ segment.note }}</p>
                <p v-if="segment.address" class="segment-address">📍 {{ segment.address }}</p>
              </div>
            </li>
          </ul>
        </div>
      </section>

      <section v-if="itinerary.tips?.length" class="tips">
        <h3>出行提示</h3>
        <ul>
          <li v-for="tip in itinerary.tips" :key="tip">{{ tip }}</li>
        </ul>
      </section>

      <section v-if="itinerary.data_notes?.length" class="notes">
        <h3>数据说明</h3>
        <p v-for="note in itinerary.data_notes" :key="note">{{ note }}</p>
      </section>
    </article>
  </div>
</template>

<style scoped>
.detail-shell {
  min-height: 620px;
  border: 1px solid rgb(255 255 255 / 76%);
  border-radius: 26px;
  background: rgb(255 255 255 / 86%);
  box-shadow: 0 24px 70px rgb(15 23 42 / 12%);
  backdrop-filter: blur(11px);
  -webkit-backdrop-filter: blur(11px);
  overflow: hidden;
}

.detail-state {
  display: grid;
  place-items: center;
  align-content: center;
  gap: 10px;
  min-height: 620px;
  padding: 40px;
  color: #64748b;
  text-align: center;
}

.detail-state h3 {
  margin: 0;
  color: #0f172a;
  font-size: 20px;
}

.detail-state p {
  max-width: 460px;
  margin: 0;
  line-height: 1.7;
}

.detail-state.error {
  color: #b91c1c;
}

.state-icon {
  display: grid;
  place-items: center;
  width: 58px;
  height: 58px;
  border-radius: 20px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 28px;
  font-weight: 800;
}

.spinner {
  width: 34px;
  height: 34px;
  border: 3px solid #bfdbfe;
  border-top-color: #2563eb;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.itinerary-doc {
  padding: clamp(24px, 3vw, 40px);
}

.doc-hero {
  padding-bottom: 24px;
  border-bottom: 1px solid #e2e8f0;
}

.eyebrow {
  margin: 0 0 8px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.16em;
}

.doc-hero h2 {
  margin: 0;
  color: #0f172a;
  font-size: clamp(26px, 3vw, 36px);
  line-height: 1.2;
  letter-spacing: -0.02em;
}

.hero-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 16px;
}

.hero-meta span {
  padding: 7px 12px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 13px;
}

.hero-meta .cost {
  background: #eff6ff;
  color: #1d4ed8;
}

.hero-meta strong {
  margin-left: 4px;
}

.narrative {
  margin: 22px 0 0;
  color: #334155;
  font-size: 15px;
  line-height: 1.9;
}

.budget-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 12px;
  margin-top: 24px;
}

.budget-item {
  padding: 16px;
  border: 1px solid #dbeafe;
  border-radius: 16px;
  background: linear-gradient(135deg, #f8fbff, #eff6ff);
}

.budget-item span {
  display: block;
  color: #64748b;
  font-size: 12px;
}

.budget-item strong {
  display: block;
  margin-top: 7px;
  color: #1d4ed8;
  font-size: 20px;
}

.days {
  display: grid;
  gap: 18px;
  margin-top: 28px;
}

.day-block {
  border: 1px solid #e2e8f0;
  border-radius: 20px;
  background: #ffffff;
  overflow: hidden;
}

.day-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px 20px;
  background: linear-gradient(135deg, #eff6ff, #f8fafc);
}

.day-number {
  display: grid;
  place-items: center;
  width: 46px;
  height: 46px;
  flex: 0 0 auto;
  border-radius: 15px;
  background: #2563eb;
  color: #ffffff;
  font-weight: 800;
}

.day-head h3 {
  margin: 0;
  color: #0f172a;
  font-size: 17px;
}

.day-head p {
  margin: 4px 0 0;
  color: #64748b;
  font-size: 13px;
}

.day-cost {
  margin-left: auto;
  color: #1d4ed8;
  font-weight: 800;
}

.segments {
  margin: 0;
  padding: 8px 20px 18px;
  list-style: none;
}

.segments li {
  display: grid;
  grid-template-columns: 92px minmax(0, 1fr);
  gap: 14px;
  padding: 16px 0;
  border-bottom: 1px dashed #e2e8f0;
}

.segments li:last-child {
  border-bottom: 0;
}

.segment-time {
  color: #2563eb;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.5;
}

.segment-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.segment-body h4 {
  margin: 0;
  color: #0f172a;
  font-size: 15px;
}

.segment-cost {
  flex: 0 0 auto;
  color: #0f766e;
  font-weight: 700;
}

.segment-note,
.segment-address {
  margin: 7px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.65;
}

.tips,
.notes {
  margin-top: 26px;
  padding: 20px 22px;
  border-radius: 18px;
  background: #f8fafc;
}

.tips h3,
.notes h3 {
  margin: 0 0 12px;
  color: #0f172a;
  font-size: 16px;
}

.tips ul {
  margin: 0;
  padding-left: 20px;
  color: #475569;
  line-height: 1.9;
}

.notes p {
  margin: 8px 0 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.7;
}

@media (max-width: 640px) {
  .itinerary-doc {
    padding: 22px 18px;
  }

  .segments li {
    grid-template-columns: 1fr;
    gap: 6px;
  }

  .day-head {
    padding: 16px;
  }

  .segments {
    padding-inline: 16px;
  }
}
</style>
