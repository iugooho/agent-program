<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import {
  downloadUrlOf,
  fetchExportTask,
  fetchItinerary,
  requestExport,
  shareItinerary,
  type ExportType
} from '@/api/trip'
import type { ExportTaskResponse, ItineraryDetailResponse } from '@/api/schema'

const route = useRoute()
const router = useRouter()

const itineraryId = Number(route.params.id)
const detail = ref<ItineraryDetailResponse | null>(null)
const loading = ref(false)
const error = ref('')

const exportVisible = ref(false)
const exportType = ref<ExportType>('word')
const exportTask = ref<ExportTaskResponse | null>(null)
const exporting = ref(false)
const exportError = ref('')
let pollTimer: number | undefined

const exportOptions: Array<{ value: ExportType; label: string; hint: string }> = [
  { value: 'word', label: 'Word 行程单', hint: '可继续编辑的 docx' },
  { value: 'pdf', label: 'PDF 行程单', hint: '适合打印与转发' },
  { value: 'image', label: '长图', hint: '发朋友圈用' },
  { value: 'longtext', label: '微信长文', hint: 'Markdown 文本' }
]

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

onUnmounted(() => {
  stopPolling()
})

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    detail.value = await fetchItinerary(itineraryId)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程详情加载失败'
  } finally {
    loading.value = false
  }
}

function openExportDialog(): void {
  exportVisible.value = true
  exportType.value = 'word'
  exportTask.value = null
  exportError.value = ''
}

function closeExportDialog(): void {
  stopPolling()
  exportVisible.value = false
}

async function submitExport(): Promise<void> {
  exporting.value = true
  exportError.value = ''
  exportTask.value = null
  try {
    const submit = await requestExport(itineraryId, exportType.value)
    await pollExport(submit.taskId)
  } catch (reason: unknown) {
    exportError.value = reason instanceof Error ? reason.message : '导出任务提交失败'
  } finally {
    exporting.value = false
  }
}

async function pollExport(taskId: string): Promise<void> {
  stopPolling()
  const tick = async (): Promise<void> => {
    try {
      const task = await fetchExportTask(taskId)
      exportTask.value = task
      if (task.status === 'SUCCEEDED' || task.status === 'FAILED') {
        stopPolling()
      }
    } catch (reason: unknown) {
      exportError.value = reason instanceof Error ? reason.message : '导出进度查询失败'
      stopPolling()
    }
  }
  await tick()
  pollTimer = window.setInterval(() => {
    void tick()
  }, 1500)
}

function stopPolling(): void {
  if (pollTimer !== undefined) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
}

const exportDownload = computed(() => downloadUrlOf(exportTask.value?.file?.downloadUrl))

async function createShare(): Promise<void> {
  try {
    const share = await shareItinerary(itineraryId)
    if (share.shareToken) {
      void router.push({ name: 'itinerary-share', params: { token: share.shareToken } })
    }
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '分享链接生成失败'
  }
}

function openEdit(): void {
  void router.push({ name: 'itinerary-edit', params: { id: itineraryId } })
}

function money(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `¥${value.toFixed(2)}`
}

function warningClass(level?: string | null): string {
  if (level === 'ERROR') {
    return 'warning error'
  }
  if (level === 'WARN') {
    return 'warning warn'
  }
  return 'warning info'
}
</script>

<template>
  <section class="detail-page">
    <p v-if="loading" class="hint">加载中…</p>
    <p v-if="error" class="error">{{ error }}</p>

    <template v-if="detail">
      <header class="hero">
        <div>
          <p class="eyebrow">行程详情</p>
          <h1>{{ detail.title }}</h1>
          <p class="intro">
            {{ (detail.destinations ?? []).join(' · ') }} · {{ detail.startDate ?? '未定日期' }} ·
            {{ detail.totalDays }} 天 · {{ detail.travelers }} 人 · 版本 v{{ detail.version }} ·
            <span class="status">{{ detail.status }}</span>
          </p>
        </div>
        <div class="hero-actions">
          <button type="button" class="primary" @click="openEdit">编辑行程</button>
          <button type="button" @click="openExportDialog">导出</button>
          <button type="button" @click="createShare">分享</button>
        </div>
      </header>

      <section class="budget">
        <h2>预算</h2>
        <div class="budget-grid">
          <div v-for="row in budgetRows" :key="row.label" class="budget-cell">
            <span>{{ row.label }}</span>
            <strong>{{ money(row.value) }}</strong>
          </div>
          <div class="budget-cell total">
            <span>合计</span>
            <strong>{{ money(detail.budget?.total) }}</strong>
          </div>
          <div class="budget-cell">
            <span>人均</span>
            <strong>{{ money(detail.budget?.perPerson) }}</strong>
          </div>
        </div>
        <p v-if="detail.budget?.overBudget" class="over">
          超出预算上限 {{ money(detail.budget?.budgetLimit) }}，建议：
        </p>
        <ul v-if="(detail.budget?.suggestions ?? []).length > 0" class="suggestions">
          <li v-for="tip in detail.budget?.suggestions ?? []" :key="tip">{{ tip }}</li>
        </ul>
      </section>

      <section v-if="(detail.warnings ?? []).length > 0" class="warnings">
        <h2>行程提醒</h2>
        <ul>
          <li
            v-for="warn in detail.warnings ?? []"
            :key="`${warn.code}-${warn.dayNo}-${warn.message}`"
            :class="warningClass(warn.level)"
          >
            <span class="tag">{{ warn.level }}</span>
            <span v-if="warn.dayNo">第 {{ warn.dayNo }} 天</span>
            {{ warn.message }}
          </li>
        </ul>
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
          <li v-for="item in day.items ?? []" :key="`${day.dayNo}-${item.seq}-${item.title}`">
            <span class="time">{{ item.startTime }}–{{ item.endTime }}</span>
            <span class="type">{{ item.type }}</span>
            <span class="title">{{ item.title }}</span>
            <span v-if="item.location" class="location">{{ item.location }}</span>
            <span class="cost">{{ money(item.cost) }}</span>
          </li>
        </ul>
        <p v-if="day.hotel" class="hotel">
          当晚住宿：{{ day.hotel.name }}（{{ money(day.hotel.nightlyCost) }}/晚）
        </p>
        <p v-if="day.dayTips" class="tips">{{ day.dayTips }}</p>
      </section>

      <section v-if="(detail.evidences ?? []).length > 0" class="evidences">
        <h2>数据来源</h2>
        <ul>
          <li
            v-for="evidence in detail.evidences ?? []"
            :key="`${evidence.source}-${evidence.fetchedAt}`"
          >
            {{ evidence.source }} · {{ evidence.description }} · {{ evidence.fetchedAt }}
          </li>
        </ul>
      </section>
    </template>

    <div v-if="exportVisible" class="dialog-backdrop" @click.self="closeExportDialog">
      <div class="dialog">
        <h2>导出行程</h2>
        <p class="hint">选择格式后后台异步生成，完成后可直接下载。</p>
        <div class="type-grid">
          <label v-for="option in exportOptions" :key="option.value" class="type-cell">
            <input v-model="exportType" type="radio" :value="option.value" />
            <span class="type-label">{{ option.label }}</span>
            <span class="type-hint">{{ option.hint }}</span>
          </label>
        </div>

        <p v-if="exportError" class="error">{{ exportError }}</p>

        <div v-if="exportTask" class="progress">
          <p>状态：{{ exportTask.status }} · {{ exportTask.step }} · {{ exportTask.progress }}%</p>
          <div class="bar"><span :style="{ width: `${exportTask.progress ?? 0}%` }"></span></div>
          <p v-if="exportTask.failureReason" class="error">{{ exportTask.failureReason }}</p>
          <a
            v-if="exportDownload"
            class="download"
            :href="exportDownload"
            target="_blank"
            rel="noopener"
          >
            下载 {{ exportTask.file?.fileName }}
          </a>
        </div>

        <div class="dialog-actions">
          <button type="button" :disabled="exporting" @click="submitExport">
            {{ exporting ? '提交中…' : '开始导出' }}
          </button>
          <button type="button" @click="closeExportDialog">关闭</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.detail-page {
  display: grid;
  gap: 20px;
  max-width: 960px;
  margin: 0 auto;
}

.hero {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  align-items: flex-end;
  justify-content: space-between;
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

.status {
  padding: 2px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
}

.hero-actions {
  display: flex;
  gap: 10px;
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

button:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.budget,
.warnings,
.day-card,
.evidences {
  padding: 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 14px 40px rgb(15 23 42 / 6%);
}

.budget h2,
.warnings h2,
.evidences h2 {
  margin: 0 0 12px;
  font-size: 16px;
}

.budget-grid {
  display: grid;
  gap: 10px;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
}

.budget-cell {
  display: grid;
  gap: 4px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
}

.budget-cell span {
  color: #64748b;
  font-size: 13px;
}

.budget-cell.total strong {
  color: #2563eb;
}

.over {
  margin: 12px 0 6px;
  color: #b45309;
}

.suggestions {
  margin: 0;
  padding-left: 20px;
  color: #475569;
}

.warnings ul,
.evidences ul {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.warning {
  display: flex;
  gap: 8px;
  align-items: baseline;
  padding: 10px 12px;
  border-radius: 12px;
  background: #f8fafc;
}

.warning.error {
  background: #fef2f2;
  color: #b91c1c;
}

.warning.warn {
  background: #fffbeb;
  color: #b45309;
}

.tag {
  padding: 1px 6px;
  border-radius: 6px;
  background: rgb(15 23 42 / 8%);
  font-size: 11px;
  font-weight: 700;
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
  flex-wrap: wrap;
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

.type {
  padding: 1px 6px;
  border-radius: 6px;
  background: #f1f5f9;
  color: #475569;
  font-size: 11px;
}

.title {
  font-weight: 600;
}

.location {
  color: #94a3b8;
  font-size: 13px;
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

.tips {
  color: #64748b;
}

.dialog-backdrop {
  position: fixed;
  inset: 0;
  display: grid;
  place-items: center;
  background: rgb(15 23 42 / 45%);
}

.dialog {
  width: min(520px, 92vw);
  padding: 24px;
  border-radius: 18px;
  background: #ffffff;
}

.dialog h2 {
  margin: 0 0 6px;
}

.type-grid {
  display: grid;
  gap: 10px;
  margin: 14px 0;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
}

.type-cell {
  display: grid;
  gap: 4px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  cursor: pointer;
}

.type-label {
  font-weight: 700;
}

.type-hint {
  color: #94a3b8;
  font-size: 12px;
}

.progress {
  display: grid;
  gap: 8px;
  margin: 8px 0;
}

.bar {
  height: 8px;
  border-radius: 999px;
  background: #e2e8f0;
  overflow: hidden;
}

.bar span {
  display: block;
  height: 100%;
  background: #2563eb;
  transition: width 0.3s ease;
}

.download {
  color: #1d4ed8;
  font-weight: 700;
}

.dialog-actions {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
  margin-top: 16px;
}

.hint {
  color: #64748b;
  font-size: 14px;
}

.error {
  color: #b91c1c;
}
</style>
