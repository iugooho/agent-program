<script setup lang="ts">
/**
 * 安全审计面板：把技术方案里的第一条规则落成可查的页面。
 *
 * 规则只有一条——同一 IP 在窗口内失败类登录事件达到阈值即标记可疑。用规则不用模型，
 * 因为结论要能解释给被审计的人听，阈值也要能按规模调；它是第一道筛子，不是风控。
 *
 * 行可以展开，直接拉这个 IP 在窗口内的失败事件，省得再跳去登录日志重新输一遍。
 */

import { computed, onMounted, ref } from 'vue'

import {
  fetchLoginLogs,
  fetchSuspiciousLogins,
  LOGIN_EVENT_LABELS,
  type LoginLog,
  type SuspiciousIp
} from '@/api/logManage'

import { timeText } from './format'

const WINDOWS = [
  { hours: 1, label: '最近 1 小时' },
  { hours: 24, label: '最近 24 小时' },
  { hours: 168, label: '最近 7 天' }
]

const THRESHOLDS = [2, 3, 5, 10]

const hours = ref(1)
const threshold = ref(3)
const rows = ref<SuspiciousIp[]>([])
const loading = ref(false)
const errorText = ref('')

/** 展开中的 IP → 该 IP 的失败明细。 */
const expandedIp = ref<string | null>(null)
const details = ref<LoginLog[]>([])
const detailLoading = ref(false)

const windowLabel = computed(
  () => WINDOWS.find((item) => item.hours === hours.value)?.label ?? '窗口'
)

/** 时间窗下限，用于展开时拉这个 IP 的明细。 */
function sinceIso(): string {
  const since = new Date(Date.now() - hours.value * 3600 * 1000)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${since.getFullYear()}-${pad(since.getMonth() + 1)}-${pad(since.getDate())}T${pad(since.getHours())}:${pad(since.getMinutes())}:${pad(since.getSeconds())}`
}

function eventLabel(value: string): string {
  return LOGIN_EVENT_LABELS[value] ?? value
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  expandedIp.value = null
  details.value = []
  try {
    rows.value = await fetchSuspiciousLogins(hours.value, threshold.value)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '可疑登录来源加载失败'
    rows.value = []
  } finally {
    loading.value = false
  }
}

async function toggle(row: SuspiciousIp): Promise<void> {
  if (expandedIp.value === row.clientIp) {
    expandedIp.value = null
    details.value = []
    return
  }
  expandedIp.value = row.clientIp
  detailLoading.value = true
  details.value = []
  try {
    const result = await fetchLoginLogs({
      keyword: row.clientIp,
      from: sinceIso(),
      size: 20
    })
    // 关键字是模糊匹配，前端再按 IP 精确过滤一遍，避免同段 IP 混进来。
    details.value = result.items.filter((item) => item.clientIp === row.clientIp)
  } catch {
    details.value = []
  } finally {
    detailLoading.value = false
  }
}

function changeWindow(nextHours: number): void {
  hours.value = nextHours
  void load()
}

function onWindowChange(event: Event): void {
  changeWindow(Number((event.target as HTMLSelectElement).value))
}

function onThresholdChange(event: Event): void {
  threshold.value = Number((event.target as HTMLSelectElement).value)
  void load()
}

onMounted(() => {
  void load()
})

defineExpose({ load })
</script>

<template>
  <div class="audit">
    <section class="rule">
      <h3>登录爆破筛查</h3>
      <p>
        同一 IP 在
        <select :value="hours" @change="onWindowChange">
          <option v-for="item in WINDOWS" :key="item.hours" :value="item.hours">
            {{ item.label }}
          </option>
        </select>
        内出现
        <select :value="threshold" @change="onThresholdChange">
          <option v-for="item in THRESHOLDS" :key="item" :value="item">{{ item }} 次</option>
        </select>
        及以上失败（登录失败、人机验证失败），即标记为可疑来源。
      </p>
      <p class="rule__limits">
        局限：攻击者更换 IP 即可绕过，规则也不区分正常用户连续输错密码。定位是低成本的第一道筛子，
        结论仅作提示，不触发任何自动处置。
      </p>
      <button type="button" :disabled="loading" @click="load">重新筛查</button>
    </section>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在按 IP 聚合失败事件…</p>
    <p v-else-if="rows.length === 0" class="hint">
      {{ windowLabel }}没有达到阈值的来源。想验证规则可以连续输错几次密码再回来刷新。
    </p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th class="col-ip">来源 IP</th>
            <th class="col-count">失败次数</th>
            <th class="col-time">首次</th>
            <th class="col-time">最近</th>
            <th>被尝试的账号</th>
          </tr>
        </thead>
        <tbody>
          <template v-for="row in rows" :key="row.clientIp">
            <tr class="row" @click="toggle(row)">
              <td class="mono">
                <span class="caret">{{ expandedIp === row.clientIp ? '▾' : '▸' }}</span>
                {{ row.clientIp }}
              </td>
              <td>
                <span class="badge">{{ row.failureCount }}</span>
              </td>
              <td class="nowrap">{{ timeText(row.firstTime) }}</td>
              <td class="nowrap">{{ timeText(row.lastTime) }}</td>
              <td class="wrap">{{ row.accounts || '未知账号' }}</td>
            </tr>
            <tr v-if="expandedIp === row.clientIp" class="detail">
              <td colspan="5">
                <p v-if="detailLoading" class="hint hint--tight">正在拉取该 IP 的失败明细…</p>
                <p v-else-if="details.length === 0" class="hint hint--tight">
                  这个窗口内没取到明细（可能已被留存策略清理）。
                </p>
                <ul v-else class="events">
                  <li v-for="item in details" :key="item.id">
                    <span class="nowrap">{{ timeText(item.createTime) }}</span>
                    <span class="tag">{{ eventLabel(item.eventType) }}</span>
                    <strong>{{ item.username || '未知账号' }}</strong>
                    <span class="events__desc">{{ item.description || '—' }}</span>
                  </li>
                </ul>
              </td>
            </tr>
          </template>
        </tbody>
      </table>
    </div>
  </div>
</template>

<style scoped>
.audit {
  display: grid;
  gap: 16px;
}

.rule {
  display: grid;
  gap: 8px;
  padding: 16px 18px;
  border: 1px solid #fde68a;
  border-radius: 10px;
  background: #fffbeb;
}

.rule h3 {
  margin: 0;
  color: #92400e;
  font-size: 14px;
}

.rule p {
  margin: 0;
  color: #334155;
  font-size: 13px;
  line-height: 1.8;
}

.rule__limits {
  color: #78716c !important;
  font-size: 12px !important;
}

.rule select {
  padding: 2px 6px;
  border: 1px solid #e7d8a8;
  border-radius: 4px;
  background: #fff;
  color: #92400e;
  font-size: 13px;
}

.rule button {
  justify-self: start;
  padding: 7px 14px;
  border: 0;
  border-radius: 6px;
  background: #b45309;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}

.rule button:disabled {
  opacity: 0.6;
  cursor: wait;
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
  padding: 24px 16px;
  border: 1px dashed #cbd5e1;
  background: #f8fafc;
  color: #64748b;
  font-size: 13px;
  text-align: center;
}

.hint--tight {
  padding: 12px;
}

.table {
  width: 100%;
  border-collapse: collapse;
  background: #fff;
  font-size: 13px;
  table-layout: fixed;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.table-scroll .table {
  min-width: 900px;
}

.table th,
.table td {
  padding: 10px 12px;
  border-bottom: 1px solid #eef2f7;
  text-align: left;
  vertical-align: top;
}

.table th {
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.col-ip {
  width: 180px;
}

.col-count {
  width: 100px;
}

.col-time {
  width: 200px;
}

.row {
  cursor: pointer;
}

.row:hover {
  background: #f8fafc;
}

.caret {
  margin-right: 6px;
  color: #94a3b8;
}

.badge {
  padding: 2px 8px;
  border-radius: 999px;
  background: #fee2e2;
  color: #b91c1c;
  font-weight: 700;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.nowrap {
  white-space: nowrap;
}

.wrap {
  word-break: break-all;
}

.detail td {
  background: #f8fafc;
}

.events {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 6px;
}

.events li {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px;
  font-size: 12px;
  color: #334155;
}

.tag {
  padding: 1px 6px;
  border-radius: 4px;
  background: #fee2e2;
  color: #b91c1c;
  font-size: 11px;
}

.events__desc {
  color: #64748b;
}
</style>
