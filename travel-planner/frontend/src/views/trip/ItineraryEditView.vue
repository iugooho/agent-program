<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { fetchItinerary, optimizeItinerary, patchItinerary } from '@/api/trip'
import type {
  ItineraryDetailResponse,
  PatchOperationRequest,
  TripItineraryItemResponse
} from '@/api/schema'

interface OperationOption {
  value: string
  label: string
  needDay: boolean
  needTarget: boolean
  needPosition: boolean
  needAmount: boolean
  hint: string
}

const route = useRoute()
const router = useRouter()
const itineraryId = Number(route.params.id)

const detail = ref<ItineraryDetailResponse | null>(null)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const message = ref('')

const operationOptions: OperationOption[] = [
  {
    value: 'ADD_ATTRACTION',
    label: '新增景点',
    needDay: true,
    needTarget: true,
    needPosition: false,
    needAmount: false,
    hint: '填写要加入的景点名称，仅重排当天。'
  },
  {
    value: 'REMOVE_ATTRACTION',
    label: '删除景点',
    needDay: true,
    needTarget: true,
    needPosition: false,
    needAmount: false,
    hint: '填写要移除的景点名称。'
  },
  {
    value: 'REPLACE_HOTEL',
    label: '更换酒店',
    needDay: true,
    needTarget: true,
    needPosition: false,
    needAmount: false,
    hint: '填写新酒店名称，未命中候选库时按原名原价替换。'
  },
  {
    value: 'CHANGE_DAYS',
    label: '调整天数',
    needDay: false,
    needTarget: false,
    needPosition: false,
    needAmount: false,
    hint: '在下方填写新的总天数（1–30）。'
  },
  {
    value: 'CHANGE_BUDGET',
    label: '调整预算',
    needDay: false,
    needTarget: false,
    needPosition: false,
    needAmount: true,
    hint: '填写新的预算上限，超支时会给出可替换建议。'
  },
  {
    value: 'REORDER_ITEMS',
    label: '调整顺序',
    needDay: true,
    needTarget: true,
    needPosition: true,
    needAmount: false,
    hint: '填写要移动的景点名称与目标位置（从 1 开始）。'
  }
]

const operation = ref<string>('ADD_ATTRACTION')
const dayNo = ref<number>(1)
const target = ref('')
const targetPosition = ref<number>(1)
const amount = ref<number | undefined>(undefined)
const daysValue = ref<number | undefined>(undefined)
const pending = ref<PatchOperationRequest[]>([])
const notes = ref('')

const current = computed(() => operationOptions.find((item) => item.value === operation.value))

const dayItems = computed<TripItineraryItemResponse[]>(() => {
  const day = (detail.value?.days ?? []).find((row) => row.dayNo === dayNo.value)
  return day?.items ?? []
})

onMounted(() => {
  void load()
})

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    detail.value = await fetchItinerary(itineraryId)
    dayNo.value = detail.value.days?.[0]?.dayNo ?? 1
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程加载失败'
  } finally {
    loading.value = false
  }
}

function addOperation(): void {
  error.value = ''
  message.value = ''
  const selected = current.value
  if (!selected) {
    return
  }
  const patch: PatchOperationRequest = { operation: selected.value }
  if (selected.needDay) {
    patch.dayNo = dayNo.value
  }
  if (selected.needTarget) {
    if (!target.value.trim()) {
      error.value = '请填写目标名称'
      return
    }
    patch.target = target.value.trim()
  }
  if (selected.needPosition) {
    patch.targetPosition = targetPosition.value
  }
  if (selected.value === 'CHANGE_DAYS') {
    if (!daysValue.value || daysValue.value < 1 || daysValue.value > 30) {
      error.value = '天数需在 1–30 之间'
      return
    }
    patch.payload = { days: daysValue.value }
  }
  if (selected.value === 'CHANGE_BUDGET') {
    if (!amount.value || amount.value <= 0) {
      error.value = '预算需大于 0'
      return
    }
    patch.payload = { amount: amount.value }
  }
  pending.value = [...pending.value, patch]
  target.value = ''
  message.value = '已加入待提交列表'
}

function dropOperation(index: number): void {
  pending.value = pending.value.filter((_, position) => position !== index)
}

function describe(patch: PatchOperationRequest): string {
  const parts = [patch.operation]
  if (patch.dayNo) {
    parts.push(`第 ${patch.dayNo} 天`)
  }
  if (patch.target) {
    parts.push(patch.target)
  }
  if (patch.targetPosition) {
    parts.push(`移动到 ${patch.targetPosition}`)
  }
  if (patch.payload?.days) {
    parts.push(`${patch.payload.days} 天`)
  }
  if (patch.payload?.amount) {
    parts.push(`预算 ${patch.payload.amount}`)
  }
  return parts.join(' · ')
}

async function submit(): Promise<void> {
  if (!detail.value) {
    return
  }
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    const updated = await patchItinerary(itineraryId, {
      expectedVersion: detail.value.version,
      operations: pending.value,
      notes: notes.value || undefined
    })
    pending.value = []
    detail.value = updated
    message.value = `已保存为版本 v${updated.version}`
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '行程保存失败'
  } finally {
    saving.value = false
  }
}

async function repairTimeline(): Promise<void> {
  if (!detail.value) {
    return
  }
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    const updated = await optimizeItinerary(itineraryId, { expectedVersion: detail.value.version })
    detail.value = updated
    message.value = `时间轴已重排，版本 v${updated.version}`
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '重算失败'
  } finally {
    saving.value = false
  }
}

function backToDetail(): void {
  void router.push({ name: 'itinerary-detail', params: { id: itineraryId } })
}
</script>

<template>
  <section class="edit-page">
    <header class="hero">
      <div>
        <p class="eyebrow">编辑行程</p>
        <h1>{{ detail?.title ?? '加载中…' }}</h1>
        <p class="intro">
          当前版本 v{{ detail?.version ?? '—' }} · 提交后生成新版本，历史版本保留可回看
        </p>
      </div>
      <div class="hero-actions">
        <button type="button" :disabled="saving" @click="repairTimeline">重排时间轴</button>
        <button type="button" @click="backToDetail">返回详情</button>
      </div>
    </header>

    <p v-if="loading" class="hint">加载中…</p>
    <p v-if="error" class="error">{{ error }}</p>
    <p v-if="message" class="ok">{{ message }}</p>

    <section class="panel">
      <h2>新增一次调整</h2>
      <div class="field">
        <label>操作类型</label>
        <select v-model="operation">
          <option v-for="option in operationOptions" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>
      </div>

      <div v-if="current?.needDay" class="field">
        <label>日期</label>
        <select v-model.number="dayNo">
          <option v-for="day in detail?.days ?? []" :key="day.dayNo" :value="day.dayNo">
            Day {{ day.dayNo }} · {{ day.date ?? '待定' }} · {{ day.city ?? '' }}
          </option>
        </select>
      </div>

      <div v-if="current?.needTarget" class="field">
        <label>目标名称</label>
        <input v-model="target" type="text" :placeholder="current?.hint" />
        <p v-if="dayItems.length > 0" class="hint">
          当天已有：{{ dayItems.map((item) => item.title).join('、') }}
        </p>
      </div>

      <div v-if="current?.needPosition" class="field">
        <label>目标位置</label>
        <input v-model.number="targetPosition" type="number" min="1" />
      </div>

      <div v-if="operation === 'CHANGE_DAYS'" class="field">
        <label>总天数</label>
        <input v-model.number="daysValue" type="number" min="1" max="30" />
      </div>

      <div v-if="operation === 'CHANGE_BUDGET'" class="field">
        <label>预算上限</label>
        <input v-model.number="amount" type="number" min="1" step="100" />
      </div>

      <p class="hint">{{ current?.hint }}</p>
      <button type="button" class="primary" @click="addOperation">加入待提交</button>
    </section>

    <section class="panel">
      <h2>待提交（{{ pending.length }}）</h2>
      <p v-if="pending.length === 0" class="hint">还没有调整，先在上面加一条。</p>
      <ul v-else class="pending">
        <li v-for="(patch, index) in pending" :key="`${patch.operation}-${index}`">
          <span>{{ describe(patch) }}</span>
          <button type="button" @click="dropOperation(index)">移除</button>
        </li>
      </ul>
      <div class="field">
        <label>备注</label>
        <input v-model="notes" type="text" placeholder="例如：把第二天改成博物馆为主" />
      </div>
      <button
        type="button"
        class="primary"
        :disabled="saving || pending.length === 0"
        @click="submit"
      >
        {{ saving ? '提交中…' : '提交并生成新版本' }}
      </button>
    </section>

    <section class="panel">
      <h2>当前排期</h2>
      <div v-for="day in detail?.days ?? []" :key="day.dayNo" class="day">
        <h3>Day {{ day.dayNo }} · {{ day.date ?? '待定' }} · {{ day.city ?? '' }}</h3>
        <ul>
          <li v-for="item in day.items ?? []" :key="`${item.seq}-${item.title}`">
            <span class="time">{{ item.startTime }}–{{ item.endTime }}</span>
            {{ item.title }}
          </li>
        </ul>
        <p v-if="day.hotel" class="hint">住宿：{{ day.hotel.name }}</p>
      </div>
    </section>
  </section>
</template>

<style scoped>
.edit-page {
  display: grid;
  gap: 18px;
  max-width: 900px;
  margin: 0 auto;
}

.hero {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: flex-end;
  justify-content: space-between;
}

.hero h1 {
  margin: 4px 0 6px;
  font-size: clamp(22px, 4vw, 32px);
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

.hero-actions {
  display: flex;
  gap: 10px;
}

button {
  padding: 9px 16px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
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

.panel {
  display: grid;
  gap: 12px;
  padding: 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 14px 40px rgb(15 23 42 / 6%);
}

.panel h2 {
  margin: 0;
  font-size: 16px;
}

.field {
  display: grid;
  gap: 6px;
}

.field label {
  font-weight: 700;
  font-size: 14px;
}

.field input,
.field select {
  padding: 10px 12px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  font: inherit;
}

.pending {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.pending li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
}

.day h3 {
  margin: 8px 0 6px;
  font-size: 15px;
}

.day ul {
  display: grid;
  gap: 4px;
  margin: 0;
  padding-left: 18px;
}

.time {
  margin-right: 8px;
  color: #1d4ed8;
  font-variant-numeric: tabular-nums;
}

.hint {
  margin: 0;
  color: #64748b;
  font-size: 13px;
}

.error {
  margin: 0;
  color: #b91c1c;
}

.ok {
  margin: 0;
  color: #15803d;
}
</style>
