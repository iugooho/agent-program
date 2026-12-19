<script setup lang="ts">
/**
 * 运行日志面板：统一查看 Python Agent/工具与 Java 工具调用的运行事件。
 *
 * 支持按时间、用户、行程、runId、Agent、工具、状态、来源、原因码、关键字筛选；
 * 顶部按工具/原因/Agent/来源/状态分组，点分组行直接下钻；
 * 详情抽屉里能看结构化原因、关联标识和同 run 时间线，并可跳到智能体调试台。
 *
 * 时间窗留空时后端默认只看今天，避免一次拉全量。
 */

import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

import {
  fetchRuntimeAlerts,
  fetchRuntimeEvents,
  fetchRuntimeGroups,
  fetchRuntimeTimeline,
  type RuntimeAlert,
  type RuntimeEvent,
  type RuntimeEventQuery,
  type RuntimeGroupRow
} from '@/api/adminConsole'

import { durationText, minuteText, timeText } from './format'

const SIZE = 20

const props = defineProps<{
  /** 从大屏下钻或路由 query 带进来的初始筛选。 */
  initial?: Partial<RuntimeEventQuery>
}>()

const router = useRouter()

const events = ref<RuntimeEvent[]>([])
const groups = ref<RuntimeGroupRow[]>([])
const alerts = ref<RuntimeAlert[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const groupLoading = ref(false)
const alertLoading = ref(false)
const errorText = ref('')
const selected = ref<RuntimeEvent | null>(null)
const timeline = ref<RuntimeEvent[]>([])
const timelineLoading = ref(false)

const keyword = ref(str(props.initial?.keyword))
const userId = ref<string | number>(props.initial?.userId ?? '')
const runId = ref(str(props.initial?.runId))
const tripId = ref(str(props.initial?.tripId))
const toolName = ref(str(props.initial?.toolName))
const agentName = ref(str(props.initial?.agentName))
const reasonCode = ref(str(props.initial?.reasonCode))
const status = ref(str(props.initial?.status))
const eventType = ref(str(props.initial?.eventType))
const eventSource = ref(str(props.initial?.eventSource))
const from = ref(str(props.initial?.from))
const to = ref(str(props.initial?.to))
const degradedOnly = ref(Boolean(props.initial?.degraded))
const groupBy = ref<'toolName' | 'reasonCode' | 'agentName' | 'eventSource' | 'status'>('toolName')

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

const queryParams = computed<RuntimeEventQuery>(() => ({
  keyword: keyword.value.trim(),
  userId: parseUserId(userId.value),
  runId: runId.value.trim(),
  tripId: tripId.value.trim(),
  toolName: toolName.value.trim(),
  agentName: agentName.value.trim(),
  reasonCode: reasonCode.value.trim(),
  status: status.value || undefined,
  eventType: eventType.value || undefined,
  eventSource: eventSource.value || undefined,
  degraded: degradedOnly.value ? true : undefined,
  from: toIso(from.value),
  to: toIso(to.value)
}))

function str(value: unknown): string {
  return value === null || value === undefined ? '' : String(value)
}

/** datetime-local 只给到分钟，补秒才能让后端按 DATE_TIME 解析。 */
function toIso(value: string): string | undefined {
  if (!value) {
    return undefined
  }
  return value.length === 16 ? `${value}:00` : value
}

function parseUserId(value: string | number): number | undefined {
  const parsed = typeof value === 'number' ? value : Number(value.trim())
  return Number.isFinite(parsed) && parsed > 0 ? parsed : undefined
}

function statusTone(value: string): string {
  if (value === 'ok' || value === 'success') {
    return 'ok'
  }
  if (value === 'degraded') {
    return 'warn'
  }
  if (value === 'timeout') {
    return 'timeout'
  }
  return 'bad'
}

function statusLabel(value: string): string {
  const map: Record<string, string> = {
    ok: '成功',
    success: '成功',
    degraded: '降级',
    failed: '失败',
    timeout: '超时'
  }
  return map[value] ?? value
}

function sourceLabel(value: string): string {
  return value === 'JAVA_TOOL' ? 'Java 工具' : value === 'PYTHON_AGENT' ? 'Python Agent' : value
}

function typeLabel(value: string): string {
  return value === 'TOOL_CALL' ? '工具调用' : value === 'AGENT_STEP' ? 'Agent 步骤' : value
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchRuntimeEvents({ ...queryParams.value, page: page.value, size: SIZE })
    events.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    events.value = []
    total.value = 0
    errorText.value = error instanceof Error ? error.message : '运行日志加载失败'
  } finally {
    loading.value = false
  }
}

async function loadGroups(): Promise<void> {
  groupLoading.value = true
  try {
    groups.value = await fetchRuntimeGroups({ ...queryParams.value, groupBy: groupBy.value })
  } catch {
    groups.value = []
  } finally {
    groupLoading.value = false
  }
}

async function loadAlerts(): Promise<void> {
  alertLoading.value = true
  try {
    alerts.value = await fetchRuntimeAlerts()
  } catch {
    alerts.value = []
  } finally {
    alertLoading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
  void loadGroups()
  void loadAlerts()
}

function reset(): void {
  keyword.value = ''
  userId.value = ''
  runId.value = ''
  tripId.value = ''
  toolName.value = ''
  agentName.value = ''
  reasonCode.value = ''
  status.value = ''
  eventType.value = ''
  eventSource.value = ''
  from.value = ''
  to.value = ''
  degradedOnly.value = false
  groupBy.value = 'toolName'
  search()
}

function turn(delta: number): void {
  const target = page.value + delta
  if (target < 1 || target > pageCount.value) {
    return
  }
  page.value = target
  void load()
}

/** 点分组行：把该维度的值写进对应筛选框并重新查询。 */
function drillGroup(row: RuntimeGroupRow): void {
  const key = row.groupKey ?? ''
  if (!key) {
    return
  }
  if (groupBy.value === 'toolName') {
    toolName.value = key
  } else if (groupBy.value === 'reasonCode') {
    reasonCode.value = key
  } else if (groupBy.value === 'agentName') {
    agentName.value = key
  } else if (groupBy.value === 'eventSource') {
    eventSource.value = key
  } else if (groupBy.value === 'status') {
    status.value = key
  }
  search()
}

/** 点告警：直接按工具和原因码下钻明细。 */
function drillAlert(alert: RuntimeAlert): void {
  toolName.value = alert.toolName ?? ''
  reasonCode.value = alert.reasonCode ?? ''
  status.value = ''
  search()
}

async function openDetail(event: RuntimeEvent): Promise<void> {
  selected.value = event
  timeline.value = []
  if (!event.runId) {
    return
  }
  timelineLoading.value = true
  try {
    timeline.value = await fetchRuntimeTimeline(event.runId)
  } catch {
    timeline.value = []
  } finally {
    timelineLoading.value = false
  }
}

function closeDetail(): void {
  selected.value = null
  timeline.value = []
}

function jumpToTrace(event: RuntimeEvent): void {
  void router.push({
    path: '/admin/agent-trace',
    query: {
      tripId: event.tripId ?? undefined,
      runId: event.runId ?? undefined,
      traceId: event.traceId ?? undefined
    }
  })
}

onMounted(() => {
  void load()
  void loadGroups()
  void loadAlerts()
})

defineExpose({ load })
</script>

<template>
  <div class="panel">
    <form class="filters" @submit.prevent="search">
      <label>
        <span>关键字</span>
        <input v-model="keyword" type="search" placeholder="原因 / 错误码 / 工具 / runId" />
      </label>
      <label>
        <span>用户 ID</span>
        <input v-model.number="userId" type="number" min="1" placeholder="9001" />
      </label>
      <label>
        <span>runId</span>
        <input v-model="runId" type="search" placeholder="本次运行 ID" />
      </label>
      <label>
        <span>tripId</span>
        <input v-model="tripId" type="search" placeholder="行程 ID" />
      </label>
      <label>
        <span>工具名</span>
        <input v-model="toolName" type="search" placeholder="get_city_weather" />
      </label>
      <label>
        <span>Agent</span>
        <input v-model="agentName" type="search" placeholder="research / planner" />
      </label>
      <label>
        <span>原因码</span>
        <input v-model="reasonCode" type="search" placeholder="TIMEOUT / EMPTY_RESULT" />
      </label>
      <label>
        <span>状态</span>
        <select v-model="status">
          <option value="">全部状态</option>
          <option value="ok">成功</option>
          <option value="degraded">降级</option>
          <option value="failed">失败</option>
          <option value="timeout">超时</option>
        </select>
      </label>
      <label>
        <span>类型</span>
        <select v-model="eventType">
          <option value="">全部类型</option>
          <option value="TOOL_CALL">工具调用</option>
          <option value="AGENT_STEP">Agent 步骤</option>
        </select>
      </label>
      <label>
        <span>来源</span>
        <select v-model="eventSource">
          <option value="">全部来源</option>
          <option value="PYTHON_AGENT">Python Agent</option>
          <option value="JAVA_TOOL">Java 工具</option>
        </select>
      </label>
      <label>
        <span>开始</span>
        <input v-model="from" type="datetime-local" />
      </label>
      <label>
        <span>结束</span>
        <input v-model="to" type="datetime-local" />
      </label>
      <label class="check">
        <input v-model="degradedOnly" type="checkbox" />
        <span>只看降级</span>
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" class="ghost" @click="reset">重置</button>
    </form>

    <section v-if="alerts.length || alertLoading" class="groups alerts" aria-label="运行告警">
      <div class="groups__head">
        <span>运行告警</span>
        <span class="groups__hint">15 分钟内同一工具、同一原因重复异常至少 3 次</span>
        <span v-if="alertLoading" class="groups__hint">检查中…</span>
      </div>
      <div v-if="alerts.length" class="chips">
        <button
          v-for="alert in alerts"
          :key="`${alert.toolName ?? ''}:${alert.reasonCode ?? ''}`"
          type="button"
          class="chip"
          @click="drillAlert(alert)"
        >
          <strong>{{ alert.toolName || '未知工具' }}</strong>
          <span>{{ alert.reasonCode || 'UNKNOWN' }}</span>
          <span class="chip__count">{{ alert.abnormalCount }} 次</span>
          <span class="chip__deg">降级 {{ alert.degradedCount }}</span>
          <span class="chip__fail">失败 {{ alert.failedCount }}</span>
          <span class="chip__avg">{{ minuteText(alert.lastTime) }}</span>
        </button>
      </div>
    </section>

    <section class="groups" aria-label="分组统计">
      <div class="groups__head">
        <span>分组统计</span>
        <select v-model="groupBy" :disabled="groupLoading" @change="loadGroups">
          <option value="toolName">按工具</option>
          <option value="reasonCode">按原因码</option>
          <option value="agentName">按 Agent</option>
          <option value="eventSource">按来源</option>
          <option value="status">按状态</option>
        </select>
        <span v-if="groupLoading" class="groups__hint">统计中…</span>
        <span class="groups__hint">点任意一行可下钻到明细</span>
      </div>
      <div v-if="groups.length" class="chips">
        <button
          v-for="row in groups"
          :key="row.groupKey ?? 'empty'"
          type="button"
          class="chip"
          @click="drillGroup(row)"
        >
          <strong>{{ row.groupKey || '（空）' }}</strong>
          <span class="chip__count">{{ row.totalCount }}</span>
          <span v-if="row.degradedCount > 0" class="chip__deg">降级 {{ row.degradedCount }}</span>
          <span v-if="row.failedCount > 0" class="chip__fail">失败 {{ row.failedCount }}</span>
          <span v-if="row.avgDurationMs !== null" class="chip__avg">
            均耗 {{ row.avgDurationMs }}ms
          </span>
        </button>
      </div>
      <p v-else class="groups__empty">当前筛选下没有可分组的事件。</p>
    </section>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在加载运行事件…</p>
    <p v-else-if="events.length === 0" class="hint">
      没有匹配的运行事件。留空时间窗默认只看今天；Agent 与工具的每次调用都会落一条。
    </p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th>时间</th>
            <th>来源</th>
            <th>类型</th>
            <th>状态</th>
            <th>对象</th>
            <th>runId / tripId</th>
            <th>原因</th>
            <th>耗时</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="event in events" :key="event.id">
            <td class="nowrap">{{ minuteText(event.createTime) }}</td>
            <td>{{ sourceLabel(event.eventSource) }}</td>
            <td>{{ typeLabel(event.eventType) }}</td>
            <td>
              <span class="badge" :class="`badge--${statusTone(event.status)}`">
                {{ statusLabel(event.status) }}
              </span>
            </td>
            <td>
              <strong>{{ event.toolName || event.agentName || '—' }}</strong>
              <span v-if="event.round !== null" class="sub">第 {{ event.round }} 轮</span>
            </td>
            <td class="mono ids">
              <div>{{ event.runId || '—' }}</div>
              <div class="muted">{{ event.tripId || '—' }}</div>
            </td>
            <td class="reason-cell">
              <span v-if="event.reasonCode" class="reason-code">{{ event.reasonCode }}</span>
              <span v-if="event.reasonText" class="reason-text" :title="event.reasonText">
                {{ event.reasonText }}
              </span>
              <span v-else>—</span>
            </td>
            <td class="nowrap">
              {{ event.durationMs !== null ? durationText(event.durationMs) : '—' }}
            </td>
            <td>
              <button type="button" class="link" @click="openDetail(event)">详情</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div class="pager">
      <span>共 {{ total }} 条，第 {{ page }} / {{ pageCount }} 页</span>
      <div>
        <button type="button" :disabled="page <= 1 || loading" @click="turn(-1)">上一页</button>
        <button type="button" :disabled="page >= pageCount || loading" @click="turn(1)">
          下一页
        </button>
      </div>
    </div>

    <div v-if="selected" class="drawer-mask" @click.self="closeDetail">
      <aside class="drawer" aria-label="运行事件详情">
        <header class="drawer__header">
          <h2>运行事件详情</h2>
          <button type="button" class="ghost" @click="closeDetail">关闭</button>
        </header>

        <div class="drawer__actions">
          <button type="button" class="link" @click="jumpToTrace(selected)">
            跳到智能体调试台
          </button>
        </div>

        <dl class="detail-grid">
          <dt>事件 ID</dt>
          <dd class="mono">{{ selected.eventId || '—' }}</dd>
          <dt>发生时间</dt>
          <dd>{{ timeText(selected.createTime) }}</dd>
          <dt>来源 / 类型</dt>
          <dd>{{ sourceLabel(selected.eventSource) }} · {{ typeLabel(selected.eventType) }}</dd>
          <dt>状态</dt>
          <dd>
            <span class="badge" :class="`badge--${statusTone(selected.status)}`">
              {{ statusLabel(selected.status) }}
            </span>
          </dd>
          <dt>对象</dt>
          <dd>{{ selected.toolName || selected.agentName || '—' }}</dd>
          <dt>runId</dt>
          <dd class="mono">{{ selected.runId || '—' }}</dd>
          <dt>tripId</dt>
          <dd class="mono">{{ selected.tripId || '—' }}</dd>
          <dt>用户 ID</dt>
          <dd>{{ selected.userId ?? '—' }}</dd>
          <dt>traceId</dt>
          <dd class="mono">{{ selected.traceId ?? '—' }}</dd>
          <dt>toolCallId</dt>
          <dd class="mono">{{ selected.toolCallId ?? '—' }}</dd>
          <dt>requestId</dt>
          <dd class="mono">{{ selected.requestId || '—' }}</dd>
          <dt>seq / attempt</dt>
          <dd class="mono">{{ selected.seq ?? '—' }} / {{ selected.attempt ?? '—' }}</dd>
          <dt>原因码</dt>
          <dd class="mono">{{ selected.reasonCode || '—' }}</dd>
          <dt>原因说明</dt>
          <dd>{{ selected.reasonText || '—' }}</dd>
          <dt>错误码</dt>
          <dd class="mono">{{ selected.errorCode || '—' }}</dd>
          <dt>来源 / 兜底</dt>
          <dd>{{ selected.sourceName || '—' }} / {{ selected.fallbackAction || '—' }}</dd>
          <dt>城市 / adcode</dt>
          <dd>{{ selected.city || '—' }} / {{ selected.adcode || '—' }}</dd>
          <dt>耗时</dt>
          <dd>{{ selected.durationMs !== null ? durationText(selected.durationMs) : '—' }}</dd>
          <dt>明细</dt>
          <dd class="detail-text">{{ selected.detail || '—' }}</dd>
        </dl>

        <h3 class="timeline-title">同 run 时间线</h3>
        <p v-if="timelineLoading" class="hint">正在加载时间线…</p>
        <p v-else-if="timeline.length === 0" class="hint">
          该事件没有 runId，或同 run 暂无其它事件。
        </p>
        <ol v-else class="timeline">
          <li
            v-for="item in timeline"
            :key="item.id"
            :class="{ active: item.id === selected.id }"
            @click="openDetail(item)"
          >
            <span class="badge" :class="`badge--${statusTone(item.status)}`">
              {{ statusLabel(item.status) }}
            </span>
            <span class="timeline__name">{{ item.toolName || item.agentName || '—' }}</span>
            <span class="timeline__meta"
              >{{ minuteText(item.createTime) }} · {{ item.durationMs ?? 0 }}ms</span
            >
          </li>
        </ol>
      </aside>
    </div>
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

.filters input,
.filters select {
  min-width: 150px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 14px;
}

.filters label.check {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 6px;
  padding-bottom: 9px;
}

.filters label.check input {
  min-width: 0;
}

button {
  padding: 9px 18px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  cursor: pointer;
}

button:disabled {
  cursor: wait;
  opacity: 0.6;
}

.ghost {
  border-color: #cbd5e1;
  background: #fff;
  color: #334155;
}

.groups {
  display: grid;
  gap: 10px;
  padding: 14px 16px;
  border: 1px solid #dbe3ef;
  background: #f8fafc;
}

.alerts {
  border-color: #fecaca;
  background: #fff7f7;
}

.alerts .chip__count {
  background: #b91c1c;
}

.groups__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  color: #334155;
  font-size: 13px;
  font-weight: 700;
}

.groups__head select {
  padding: 6px 10px;
  border: 1px solid #cbd5e1;
  background: #fff;
  font-size: 13px;
}

.groups__hint {
  color: #94a3b8;
  font-size: 12px;
  font-weight: 400;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border: 1px solid #cbd5e1;
  background: #fff;
  color: #334155;
  font-size: 12px;
}

.chip:hover {
  border-color: #1d4ed8;
  color: #1d4ed8;
}

.chip__count {
  padding: 1px 7px;
  border-radius: 999px;
  background: #1d4ed8;
  color: #fff;
}

.chip__deg {
  color: #b45309;
}

.chip__fail {
  color: #b91c1c;
}

.chip__avg {
  color: #94a3b8;
}

.groups__empty {
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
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
  font-size: 13px;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.table-scroll .table {
  min-width: 1080px;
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

.table td {
  color: #334155;
}

.nowrap {
  white-space: nowrap;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.ids div + div {
  margin-top: 2px;
}

.muted {
  color: #94a3b8;
}

.sub {
  display: block;
  margin-top: 2px;
  color: #94a3b8;
  font-size: 11px;
}

.reason-cell {
  max-width: 260px;
}

.reason-code {
  display: inline-block;
  margin-right: 6px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #fef3c7;
  color: #b45309;
  font-family: Consolas, Monaco, monospace;
  font-size: 11px;
}

.reason-text {
  display: block;
  margin-top: 2px;
  color: #64748b;
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
  white-space: normal;
}

.badge {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  white-space: nowrap;
}

.badge--ok {
  background: #dcfce7;
  color: #15803d;
}

.badge--warn {
  background: #fef3c7;
  color: #b45309;
}

.badge--timeout {
  background: #ffedd5;
  color: #c2410c;
}

.badge--bad {
  background: #fee2e2;
  color: #b91c1c;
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

.pager button:disabled {
  border-color: #cbd5e1;
  background: #eef2f7;
  color: #94a3b8;
  cursor: not-allowed;
}

.drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 30;
  display: flex;
  justify-content: flex-end;
  background: rgb(15 23 42 / 35%);
}

.drawer {
  width: min(520px, 92vw);
  height: 100%;
  padding: 20px;
  overflow-y: auto;
  background: #fff;
  box-shadow: -12px 0 32px rgb(15 23 42 / 18%);
}

.drawer__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}

.drawer__header h2 {
  margin: 0;
  color: #0f172a;
  font-size: 18px;
}

.drawer__actions {
  margin-bottom: 14px;
}

.detail-grid {
  display: grid;
  grid-template-columns: 110px 1fr;
  gap: 12px 14px;
  margin: 0;
}

.detail-grid dt {
  color: #64748b;
  font-size: 13px;
}

.detail-grid dd {
  margin: 0;
  color: #334155;
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-all;
}

.detail-text {
  max-height: 160px;
  overflow: auto;
  padding: 8px;
  border: 1px solid #eef2f7;
  background: #f8fafc;
}

.timeline-title {
  margin: 22px 0 10px;
  color: #0f172a;
  font-size: 15px;
}

.timeline {
  margin: 0;
  padding: 0;
  list-style: none;
}

.timeline li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-bottom: 1px dashed #e5e7eb;
  cursor: pointer;
}

.timeline li:hover,
.timeline li.active {
  background: #f1f5f9;
}

.timeline__name {
  flex: 1;
  color: #334155;
  font-size: 13px;
}

.timeline__meta {
  color: #94a3b8;
  font-size: 12px;
  white-space: nowrap;
}
</style>
