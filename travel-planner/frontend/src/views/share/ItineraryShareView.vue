<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { fetchSharedItinerary } from '@/api/trip'
import type { ItineraryDetailResponse } from '@/api/schema'

const route = useRoute()
const token = String(route.params.token ?? '')

const detail = ref<ItineraryDetailResponse | null>(null)
const loading = ref(false)
const error = ref('')

const budgetRows = computed(() => {
  const budget = detail.value?.budget
  if (!budget) {
    return []
  }
  return [
    { label: '交通', value: budget.transport },
    { label: '住宿', value: budget.accommodation },
    { label: '门票', value: budget.tickets },
    { label: '餐饮', value: budget.meals },
    { label: '其他', value: budget.others }
  ]
})

onMounted(() => {
  void load()
})

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    detail.value = await fetchSharedItinerary(token)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '分享行程加载失败'
  } finally {
    loading.value = false
  }
}

function money(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `¥${value.toFixed(2)}`
}
</script>

<template>
  <section class="share-page">
    <p v-if="loading" class="hint">加载中…</p>

    <div v-if="error" class="invalid">
      <h1>链接不可用</h1>
      <p>{{ error }}</p>
      <p class="hint">可能是链接已过期，或者分享已被取消。</p>
    </div>

    <template v-if="detail">
      <header class="hero">
        <p class="eyebrow">行程分享</p>
        <h1>{{ detail.title }}</h1>
        <p class="intro">
          {{ (detail.destinations ?? []).join(' · ') }} · {{ detail.startDate ?? '未定日期' }} ·
          {{ detail.totalDays }} 天 · {{ detail.travelers }} 人 · {{ money(detail.budget?.total) }}
        </p>
      </header>

      <section class="budget">
        <div v-for="row in budgetRows" :key="row.label" class="cell">
          <span>{{ row.label }}</span>
          <strong>{{ money(row.value) }}</strong>
        </div>
        <div class="cell total">
          <span>合计</span>
          <strong>{{ money(detail.budget?.total) }}</strong>
        </div>
      </section>

      <section v-for="day in detail.days ?? []" :key="day.dayNo" class="day-card">
        <div class="day-head">
          <h2>Day {{ day.dayNo }} · {{ day.date ?? '待定' }} · {{ day.city ?? '' }}</h2>
          <span class="intensity">{{ day.intensity }}</span>
        </div>
        <p v-if="day.transport" class="transport">
          {{ day.transport.mode }} {{ day.transport.fromCity }} → {{ day.transport.toCity }}
          {{ day.transport.departTime }}–{{ day.transport.arriveTime }}
        </p>
        <ul class="items">
          <li v-for="item in day.items ?? []" :key="`${item.seq}-${item.title}`">
            <span class="time">{{ item.startTime }}–{{ item.endTime }}</span>
            <span class="title">{{ item.title }}</span>
            <span class="cost">{{ money(item.cost) }}</span>
          </li>
        </ul>
        <p v-if="day.hotel" class="hotel">当晚住宿：{{ day.hotel.name }}</p>
        <p v-if="day.dayTips" class="tips">{{ day.dayTips }}</p>
      </section>

      <p class="footnote">由旅行规划智能体生成，信息仅供参考。</p>
    </template>
  </section>
</template>

<style scoped>
.share-page {
  display: grid;
  gap: 18px;
  max-width: 860px;
  margin: 0 auto;
}

.hero h1 {
  margin: 4px 0 8px;
  font-size: clamp(24px, 4vw, 36px);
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

.budget {
  display: grid;
  gap: 10px;
  padding: 18px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  grid-template-columns: repeat(auto-fit, minmax(110px, 1fr));
}

.cell {
  display: grid;
  gap: 4px;
}

.cell span {
  color: #64748b;
  font-size: 13px;
}

.cell.total strong {
  color: #2563eb;
}

.day-card {
  padding: 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 14px 40px rgb(15 23 42 / 6%);
}

.day-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.day-head h2 {
  margin: 0;
  font-size: 17px;
}

.intensity {
  padding: 3px 10px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 12px;
}

.transport {
  margin: 10px 0;
  padding: 8px 12px;
  border-radius: 10px;
  background: #f8fafc;
  color: #475569;
  font-size: 14px;
}

.items {
  display: grid;
  gap: 6px;
  margin: 12px 0;
  padding: 0;
  list-style: none;
}

.items li {
  display: flex;
  gap: 10px;
  align-items: baseline;
  padding: 8px 10px;
  border-bottom: 1px dashed #e2e8f0;
}

.time {
  color: #1d4ed8;
  font-variant-numeric: tabular-nums;
  font-weight: 700;
}

.cost {
  margin-left: auto;
  color: #334155;
  font-variant-numeric: tabular-nums;
}

.hotel,
.tips {
  margin: 8px 0 0;
  color: #475569;
  font-size: 14px;
}

.invalid {
  padding: 40px;
  border: 1px dashed #cbd5e1;
  border-radius: 16px;
  text-align: center;
}

.invalid h1 {
  margin: 0 0 8px;
  font-size: 22px;
}

.hint {
  color: #64748b;
  font-size: 14px;
}

.footnote {
  color: #94a3b8;
  font-size: 13px;
  text-align: center;
}
</style>
