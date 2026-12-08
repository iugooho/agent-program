<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { fetchRunTraces, fetchTraceReplay, fetchTripTraces } from '@/api/agent'
import { fetchRuntimeRecentRuns, type RuntimeRunSummary } from '@/api/adminConsole'
import type { AgentReplayView, AgentTraceView } from '@/api/schema'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const auth = useAuthStore()

/** 行程 ID：轨迹表里是 VARCHAR，页面按字符串传。 */
const tripId = ref('')
/** runId：一次运行的唯一标识，可从运行日志面板直接跳转过来。 */
const runId = ref('')
const traces = ref<AgentTraceView[]>([])
const replay = ref<AgentReplayView | null>(null)
const selectedId = ref<number | null>(null)
const loading = ref(false)
const replayLoading = ref(false)
const error = ref('')

/** 最近运行列表（需要 runtime.log.read，无权限时静默隐藏）。 */
const recentRuns = ref<RuntimeRunSummary[]>([])
const recentLoading = ref(false)

const totals = computed(() => {
  const totalMs = traces.value.reduce((sum, item) => sum + (item.durationMs ?? 0), 0)
  const abnormal = traces.value.filter((item) => (item.status ?? 'ok') !== 'ok').length
  // 工具调用单独计数：Agent 级只说明"这一步做完了"，慢在哪要看工具这一层
  const tools = traces.value.filter((item) => item.kind === 'tool')
  const toolMs = tools.reduce((sum, item) => sum + (item.durationMs ?? 0), 0)
  return { count: traces.value.length, totalMs, abnormal, tools: tools.length, toolMs }
})

const replayTimeline = computed(() => replay.value?.timeline ?? [])

/**
 * 轨迹类型标签：节点与工具在时间线上要能一眼分开。
 *
 * @param kind 轨迹类型
 */
function kindLabel(kind?: string): string {
  return kind === 'tool' ? 'TOOL' : 'AGENT'
}

/**
 * 统一的轨迹加载：清空回放后拉列表，再按路由里的 traceId 自动展开回放。
 *
 * @param fetcher 按 tripId 或 runId 取轨迹的请求
 */
async function loadTraces(fetcher: () => Promise<AgentTraceView[]>): Promise<void> {
  loading.value = true
  error.value = ''
  replay.value = null
  selectedId.value = null
  try {
    traces.value = await fetcher()
    await maybeOpenTraceFromQuery()
  } catch (cause) {
    traces.value = []
    error.value = cause instanceof Error ? cause.message : '查询轨迹失败'
  } finally {
    loading.value = false
  }
}

/** 按行程查轨迹。 */
async function searchByTrip(): Promise<void> {
  const value = tripId.value.trim()
  if (!value) {
    return
  }
  await loadTraces(() => fetchTripTraces(value))
}

/** 按 runId 查一次运行的全部轨迹。 */
async function searchByRun(): Promise<void> {
  const value = runId.value.trim()
  if (!value) {
    return
  }
  await loadTraces(() => fetchRunTraces(value))
}

/** 加载最近运行，供调试台快速选择；无 runtime.log.read 权限时不打扰。 */
async function loadRecentRuns(): Promise<void> {
  if (!auth.can('runtime.log.read')) {
    return
  }
  recentLoading.value = true
  try {
    recentRuns.value = await fetchRuntimeRecentRuns(12)
  } catch {
    recentRuns.value = []
  } finally {
    recentLoading.value = false
  }
}

/** 点最近运行：回填 runId/tripId 并按 runId 查询。 */
function pickRecentRun(run: RuntimeRunSummary): void {
  runId.value = run.runId
  tripId.value = run.tripId ?? ''
  void searchByRun()
}

/** 从运行日志跳转带过来的 traceId，列表加载完后自动打开回放。 */
async function maybeOpenTraceFromQuery(): Promise<void> {
  const raw = route.query.traceId
  const traceId = typeof raw === 'string' ? Number(raw) : Number.NaN
  if (!Number.isFinite(traceId)) {
    return
  }
  const target = traces.value.find((item) => item.id === traceId)
  if (target) {
    await openReplay(target)
  }
}

/** runId 在最近运行列表里截断显示，完整值放 title。 */
function shortRunId(value: string): string {
  return value.length > 20 ? `${value.slice(0, 20)}…` : value
}

/**
 * 回放一条轨迹：该条 + 同 run 时间线。
 *
 * @param trace 被点击的轨迹
 */
async function openReplay(trace: AgentTraceView): Promise<void> {
  if (trace.id === undefined) {
    return
  }
  selectedId.value = trace.id
  replayLoading.value = true
  error.value = ''
  try {
    replay.value = await fetchTraceReplay(trace.id)
  } catch (cause) {
    replay.value = null
    error.value = cause instanceof Error ? cause.message : '回放轨迹失败'
  } finally {
    replayLoading.value = false
  }
}

/**
 * 时间戳转本地可读文本。
 *
 * @param value 后端时间串
 */
function formatTime(value?: string): string {
  if (!value) {
    return '—'
  }
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}

/**
 * 状态样式：降级与失败要一眼区分。
 *
 * @param status 轨迹状态
 */
function statusClass(status?: string): string {
  if (status === 'ok') {
    return 'badge ok'
  }
  return status === 'degraded' ? 'badge warn' : 'badge bad'
}

onMounted(async () => {
  const query = route.query
  if (typeof query.tripId === 'string') {
    tripId.value = query.tripId
  }
  if (typeof query.runId === 'string') {
    runId.value = query.runId
  }
  await loadRecentRuns()
  if (runId.value.trim()) {
    await searchByRun()
  } else if (tripId.value.trim()) {
    await searchByTrip()
  }
})
</script>

<template>
  <section class="trace-page">
    <header class="hero">
      <p class="eyebrow">AGENT TRACE</p>
      <h1>智能体调试台</h1>
      <p class="intro">
        按行程或 runId 查看每个 Agent / 工具的耗时、状态与结构化降级原因；点开一条即可回放它所在 run
        的完整时间线，也可以从「运行日志」带 runId / traceId 直接跳过来。
      </p>
      <div class="query-grid">
        <form class="query" @submit.prevent="searchByTrip">
          <input v-model.trim="tripId" placeholder="输入行程 ID（tripId）" aria-label="行程 ID" />
          <button type="submit" :disabled="loading || !tripId">
            {{ loading ? '查询中…' : '按行程查询' }}
          </button>
        </form>
        <form class="query" @submit.prevent="searchByRun">
          <input
            v-model.trim="runId"
            placeholder="输入 runId（可从运行日志跳转）"
            aria-label="运行 ID"
          />
          <button type="submit" :disabled="loading || !runId">
            {{ loading ? '查询中…' : '按 runId 查询' }}
          </button>
        </form>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
    </header>

    <section v-if="recentRuns.length" class="recent">
      <div class="recent__head">
        <span>最近运行（按 runId 聚合）</span>
        <button
          type="button"
          class="recent__refresh"
          :disabled="recentLoading"
          @click="loadRecentRuns"
        >
          {{ recentLoading ? '加载中…' : '刷新' }}
        </button>
      </div>
      <div class="recent__list">
        <button
          v-for="run in recentRuns"
          :key="run.runId"
          type="button"
          class="recent__item"
          :title="run.runId"
          @click="pickRecentRun(run)"
        >
          <strong class="mono">{{ shortRunId(run.runId) }}</strong>
          <span class="recent__meta">
            {{ run.eventCount }} 事件 · 降级 {{ run.degradedCount }} · 失败 {{ run.failedCount }}
          </span>
          <span class="recent__trip mono">{{ run.tripId || '无 tripId' }}</span>
        </button>
      </div>
    </section>

    <section v-if="traces.length > 0" class="summary">
      <span>{{ totals.count }} 条轨迹</span>
      <span>累计 {{ totals.totalMs }} ms</span>
      <span>工具调用 {{ totals.tools }} 次（{{ totals.toolMs }} ms）</span>
      <span :class="{ abnormal: totals.abnormal > 0 }">异常 {{ totals.abnormal }} 条</span>
    </section>

    <div v-if="loading" class="hint">正在读取轨迹…</div>
    <div v-else-if="!traces.length && !error" class="hint">
      还没有查询结果：输入行程 ID 后点“查询轨迹”。
    </div>

    <div v-if="traces.length" class="layout">
      <ol class="timeline">
        <li v-for="trace in traces" :key="trace.id">
          <button
            type="button"
            class="trace-card"
            :class="{ selected: trace.id === selectedId }"
            @click="openReplay(trace)"
          >
            <span class="row">
              <span class="kind" :class="trace.kind === 'tool' ? 'tool' : 'agent'">
                {{ kindLabel(trace.kind) }}
              </span>
              <strong>{{ trace.agentName ?? '未知 Agent' }}</strong>
              <span :class="statusClass(trace.status)">{{ trace.status ?? 'ok' }}</span>
            </span>
            <span class="meta">
              {{ kindLabel(trace.kind === 'tool' ? 'tool' : 'agent') }} · 第
              {{ trace.round ?? 1 }} 轮 · {{ trace.durationMs ?? 0 }} ms ·
              {{ formatTime(trace.createTime) }}
              <template v-if="trace.seq !== null && trace.seq !== undefined">
                · #{{ trace.seq }}</template
              >
            </span>
            <span v-if="trace.reasonCode" class="reason-code">{{ trace.reasonCode }}</span>
            <span v-if="trace.errorMsg" class="reason">{{ trace.errorMsg }}</span>
          </button>
        </li>
      </ol>

      <aside class="replay">
        <div v-if="replayLoading" class="hint">正在回放…</div>
        <template v-else-if="replay">
          <header class="replay-head">
            <p class="eyebrow">REPLAY</p>
            <h2>
              {{ kindLabel(replay.trace?.kind) }} · {{ replay.trace?.agentName ?? '轨迹' }} · run
              {{ replay.runId ?? '—' }}
            </h2>
            <p class="meta">
              指纹 {{ replay.trace?.outputDigest || '—' }} · 耗时
              {{ replay.trace?.durationMs ?? 0 }} ms
            </p>
          </header>
          <p v-if="replay.trace?.errorMsg" class="reason">{{ replay.trace?.errorMsg }}</p>
          <h3>{{ replay.trace?.kind === 'tool' ? '入参 → 结果' : '这一步的输出' }}</h3>
          <pre class="output">{{ replay.trace?.outputText || '（没有记录到输出正文）' }}</pre>
          <h3>同一次运行的时间线</h3>
          <ol class="mini">
            <li v-for="item in replayTimeline" :key="item.id">
              <span class="kind" :class="item.kind === 'tool' ? 'tool' : 'agent'">
                {{ kindLabel(item.kind) }}
              </span>
              <span :class="statusClass(item.status)">{{ item.status ?? 'ok' }}</span>
              <span class="name">{{ item.agentName ?? '未知 Agent' }}</span>
              <span class="meta">{{ item.durationMs ?? 0 }} ms</span>
            </li>
          </ol>
        </template>
        <div v-else class="hint">点击左侧任意一条轨迹查看回放。</div>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.trace-page {
  max-width: 1080px;
  margin: 0 auto;
  padding: 32px 20px 64px;
}

.hero h1 {
  margin: 6px 0 8px;
  font-size: 24px;
}

.eyebrow {
  margin: 0;
  font-size: 12px;
  letter-spacing: 0.18em;
  color: #6b7280;
}

.intro {
  margin: 0 0 16px;
  color: #4b5563;
  line-height: 1.6;
}

.query-grid {
  display: grid;
  gap: 10px;
  max-width: 640px;
}

.query {
  display: flex;
  gap: 8px;
}

.query input {
  flex: 1;
  padding: 10px 12px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  font-size: 14px;
}

.query button {
  padding: 10px 18px;
  border: none;
  border-radius: 8px;
  background: #1f6feb;
  color: #fff;
  font-size: 14px;
  cursor: pointer;
}

.query button:disabled {
  background: #9ca3af;
  cursor: not-allowed;
}

.error {
  margin-top: 10px;
  color: #b91c1c;
}

.summary {
  display: flex;
  gap: 18px;
  margin: 18px 0 8px;
  font-size: 13px;
  color: #374151;
}

.summary .abnormal {
  color: #b45309;
  font-weight: 600;
}

.hint {
  margin-top: 14px;
  color: #6b7280;
  font-size: 14px;
}

.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr);
  gap: 20px;
  margin-top: 14px;
}

.timeline,
.mini {
  margin: 0;
  padding: 0;
  list-style: none;
}

.timeline li + li {
  margin-top: 10px;
}

.trace-card {
  display: block;
  width: 100%;
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
  text-align: left;
  cursor: pointer;
}

.trace-card.selected {
  border-color: #1f6feb;
  box-shadow: 0 0 0 2px rgb(31 111 235 / 12%);
}

.row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.meta {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  color: #6b7280;
}

.reason {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  color: #b45309;
}

.reason-code {
  display: inline-block;
  margin-top: 6px;
  padding: 1px 8px;
  border-radius: 4px;
  background: #fef3c7;
  color: #b45309;
  font-family: Consolas, Monaco, monospace;
  font-size: 11px;
}

.recent {
  margin: 18px 0 4px;
  padding: 14px 16px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #f8fafc;
}

.recent__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  color: #374151;
  font-size: 13px;
  font-weight: 700;
}

.recent__refresh {
  padding: 4px 12px;
  border: 1px solid #1f6feb;
  border-radius: 6px;
  background: #fff;
  color: #1f6feb;
  font-size: 12px;
  cursor: pointer;
}

.recent__list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.recent__item {
  display: grid;
  gap: 3px;
  min-width: 200px;
  padding: 8px 12px;
  border: 1px solid #dbe3ef;
  border-radius: 8px;
  background: #fff;
  text-align: left;
  cursor: pointer;
}

.recent__item:hover {
  border-color: #1f6feb;
}

.recent__item strong {
  color: #1f2937;
  font-size: 12px;
}

.recent__meta {
  color: #6b7280;
  font-size: 11px;
}

.recent__trip {
  color: #9ca3af;
  font-size: 11px;
}

.badge {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
}

.kind {
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.kind.agent {
  background: #eef2ff;
  color: #3730a3;
}

.kind.tool {
  background: #ecfeff;
  color: #0e7490;
}

.badge.ok {
  background: #ecfdf5;
  color: #047857;
}

.badge.warn {
  background: #fffbeb;
  color: #b45309;
}

.badge.bad {
  background: #fef2f2;
  color: #b91c1c;
}

.replay {
  padding: 16px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #fafafa;
}

.replay-head h2 {
  margin: 4px 0 0;
  font-size: 16px;
}

.replay h3 {
  margin: 16px 0 8px;
  font-size: 13px;
  color: #374151;
}

.output {
  max-height: 260px;
  margin: 0;
  padding: 12px;
  overflow: auto;
  border-radius: 8px;
  background: #111827;
  color: #e5e7eb;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
}

.mini li {
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 6px 0;
  font-size: 13px;
  border-bottom: 1px dashed #e5e7eb;
}

.mini .name {
  flex: 1;
}

@media (max-width: 860px) {
  .layout {
    grid-template-columns: 1fr;
  }
}
</style>
