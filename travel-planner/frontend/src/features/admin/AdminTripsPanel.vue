<script setup lang="ts">
/**
 * 后台行程浏览面板：按所属账号、模式筛选，点开看单个行程的完整报文。
 *
 * 列表接口只回报文字符数，整段 JSON 要单独拉一次，避免一页 20 条就把几 MB 塞进响应。
 */

import { computed, onMounted, ref } from 'vue'

import {
  fetchAdminTripDetail,
  fetchAdminTrips,
  type AdminTrip,
  type AdminTripDetail
} from '@/api/adminConsole'

const SIZE = 20

const trips = ref<AdminTrip[]>([])
const total = ref(0)
const page = ref(1)
const keyword = ref('')
const mode = ref('')
const loading = ref(false)
const errorText = ref('')

const detail = ref<AdminTripDetail | null>(null)
const detailLoading = ref(false)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

function timeText(value: string | null): string {
  return value ? value.replace('T', ' ') : '—'
}

/** 报文能解析就缩进展示，解析不了就原样给出来。 */
function pretty(payload: string): string {
  try {
    return JSON.stringify(JSON.parse(payload), null, 2)
  } catch {
    return payload
  }
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchAdminTrips({
      keyword: keyword.value.trim(),
      mode: mode.value.trim(),
      page: page.value,
      size: SIZE
    })
    trips.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '行程列表加载失败'
  } finally {
    loading.value = false
  }
}

async function open(trip: AdminTrip): Promise<void> {
  detailLoading.value = true
  errorText.value = ''
  try {
    detail.value = await fetchAdminTripDetail(trip.id)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '行程详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

function close(): void {
  detail.value = null
}

function search(): void {
  page.value = 1
  void load()
}

function turn(delta: number): void {
  const target = page.value + delta
  if (target < 1 || target > pageCount.value) {
    return
  }
  page.value = target
  void load()
}

onMounted(() => {
  void load()
})

defineExpose({ load })
</script>

<template>
  <div class="panel">
    <form class="filters" @submit.prevent="search">
      <label>
        <span>所属账号</span>
        <input v-model="keyword" type="search" placeholder="按账号过滤" />
      </label>
      <label>
        <span>生成模式</span>
        <input v-model="mode" type="search" placeholder="如 AGENT" />
      </label>
      <button type="submit" :disabled="loading">查询</button>
    </form>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在加载行程…</p>
    <p v-else-if="trips.length === 0" class="hint">没有匹配的行程。</p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th>编号</th>
            <th>所属账号</th>
            <th>模式</th>
            <th>报文字符数</th>
            <th>创建时间</th>
            <th>更新时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="trip in trips" :key="trip.id">
            <td>#{{ trip.id }}</td>
            <td>
              <strong>{{ trip.ownerName }}</strong>
            </td>
            <td>
              <code>{{ trip.mode }}</code>
            </td>
            <td>{{ trip.payloadSize.toLocaleString() }}</td>
            <td>{{ timeText(trip.createTime) }}</td>
            <td>{{ timeText(trip.updateTime) }}</td>
            <td>
              <button type="button" class="link" @click="open(trip)">查看报文</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div class="pager">
      <span>共 {{ total }} 条行程，第 {{ page }} / {{ pageCount }} 页</span>
      <div>
        <button type="button" :disabled="page <= 1 || loading" @click="turn(-1)">上一页</button>
        <button type="button" :disabled="page >= pageCount || loading" @click="turn(1)">
          下一页
        </button>
      </div>
    </div>

    <section v-if="detail" class="payload">
      <header class="payload__head">
        <div>
          <p class="payload__eyebrow">TRIP #{{ detail.id }}</p>
          <h3>{{ detail.ownerName }} 的行程</h3>
          <p class="payload__meta">
            模式 {{ detail.mode }} · 创建 {{ timeText(detail.createTime) }} · 更新
            {{ timeText(detail.updateTime) }}
          </p>
        </div>
        <button type="button" class="link" @click="close">收起</button>
      </header>
      <div class="payload__grid">
        <div>
          <p class="payload__label">原始请求</p>
          <pre>{{ pretty(detail.requestPayload) }}</pre>
        </div>
        <div>
          <p class="payload__label">行程报文</p>
          <pre>{{ pretty(detail.itineraryPayload) }}</pre>
        </div>
      </div>
    </section>

    <p v-if="detailLoading" class="hint">正在加载报文…</p>
  </div>
</template>

<style scoped>
.panel {
  display: grid;
  min-width: 0;
  gap: 16px;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 14px;
}

.filters label {
  display: grid;
  gap: 6px;
  color: #64748b;
  font-size: 12px;
}

.filters input {
  min-width: 180px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 14px;
}

.filters button,
.pager button {
  padding: 9px 18px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  cursor: pointer;
}

.pager button:disabled {
  border-color: #cbd5e1;
  background: #eef2f7;
  color: #94a3b8;
  cursor: not-allowed;
}

.alert {
  display: flex;
  gap: 10px;
  margin: 0;
  padding: 12px 16px;
  border: 1px solid #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
}

.alert__tag {
  font-weight: 700;
}

.hint {
  margin: 0;
  padding: 28px 20px;
  border: 1px dashed #cbd5e1;
  background: #f8fafc;
  color: #64748b;
  text-align: center;
}

.table {
  width: 100%;
  border-collapse: collapse;
  background: #fff;
  font-size: 14px;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.table th,
.table td {
  padding: 11px 12px;
  border-bottom: 1px solid #eef2f7;
  text-align: left;
  white-space: nowrap;
}

.table th {
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
}

.table td {
  color: #334155;
}

.table code {
  padding: 2px 8px;
  background: #eef2f7;
  color: #334155;
}

.link {
  padding: 4px 10px;
  border: 1px solid #1d4ed8;
  background: #fff;
  color: #1d4ed8;
  cursor: pointer;
}

.pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: #64748b;
  font-size: 13px;
}

.pager div {
  display: flex;
  gap: 8px;
}

.payload {
  padding: 18px;
  border: 1px solid #dbe3ef;
  background: #f8fafc;
}

.payload__head {
  display: flex;
  flex-wrap: wrap;
  align-items: start;
  justify-content: space-between;
  gap: 12px;
}

.payload__eyebrow {
  margin: 0;
  color: #1d4ed8;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.1em;
}

.payload h3 {
  margin: 4px 0 6px;
  color: #0f172a;
  font-size: 18px;
}

.payload__meta {
  margin: 0;
  color: #64748b;
  font-size: 12px;
}

.payload__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 14px;
  margin-top: 14px;
}

.payload__label {
  margin: 0 0 6px;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
}

.payload pre {
  max-height: 320px;
  margin: 0;
  padding: 12px;
  overflow: auto;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
