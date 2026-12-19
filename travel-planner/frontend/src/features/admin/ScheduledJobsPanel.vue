<script setup lang="ts">
/**
 * 定时任务面板：展示容器里真实注册的 @Scheduled 任务，并允许手动补跑一次。
 *
 * 后端对手动触发做了运行中互斥，这里也按 key 置灰，避免同一个任务被连点。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchScheduledJobs, runScheduledJob, type ScheduledJob } from '@/api/adminConsole'

import { durationText, minuteText } from './format'

const jobs = ref<ScheduledJob[]>([])
const loading = ref(true)
const errorText = ref('')
const notice = ref('')
const noticeTone = ref<'ok' | 'bad'>('ok')
const runningKey = ref('')

const errorCount = computed(() => jobs.value.filter((job) => job.lastStatus === 'ERROR').length)

function statusTone(value: string): string {
  return value.toLowerCase()
}

function statusLabel(value: string): string {
  if (value === 'SUCCESS') {
    return '成功'
  }
  if (value === 'ERROR') {
    return '失败'
  }
  if (value === 'STARTED') {
    return '执行中'
  }
  return '未执行'
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    jobs.value = await fetchScheduledJobs()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '定时任务加载失败'
  } finally {
    loading.value = false
  }
}

async function run(job: ScheduledJob): Promise<void> {
  runningKey.value = job.key
  errorText.value = ''
  notice.value = ''
  try {
    const result = await runScheduledJob(job.key)
    noticeTone.value = result.success ? 'ok' : 'bad'
    notice.value = `${result.key} 执行${result.success ? '成功' : '失败'}，耗时 ${durationText(result.tookMillis)}`
    await load()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '任务触发失败'
  } finally {
    runningKey.value = ''
  }
}

onMounted(() => {
  void load()
})

defineExpose({ load })
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="summary">
        <span class="label">注册任务</span>
        <strong>{{ jobs.length }}</strong>
        <span v-if="errorCount > 0" class="warn">{{ errorCount }} 个上次执行失败</span>
      </div>
      <button type="button" :disabled="loading" @click="load">
        {{ loading ? '加载中…' : '刷新状态' }}
      </button>
    </div>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>
    <p v-if="notice" class="notice" :class="`notice--${noticeTone}`">{{ notice }}</p>

    <p v-if="loading && jobs.length === 0" class="hint">正在读取任务清单…</p>
    <p v-else-if="jobs.length === 0" class="hint">容器里还没有任何 @Scheduled 任务。</p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th>任务</th>
            <th>触发规则</th>
            <th>上次状态</th>
            <th>上次执行</th>
            <th>下次执行</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="job in jobs" :key="job.key">
            <td>
              <strong>{{ job.key }}</strong>
              <div class="target">{{ job.target }}</div>
              <div v-if="job.lastError" class="error" :title="job.lastError">
                {{ job.lastError }}
              </div>
            </td>
            <td class="mono">{{ job.trigger }}</td>
            <td>
              <span class="badge" :class="`badge--${statusTone(job.lastStatus)}`">
                {{ statusLabel(job.lastStatus) }}
              </span>
            </td>
            <td>{{ minuteText(job.lastFireTime) }}</td>
            <td>{{ minuteText(job.nextFireTime) }}</td>
            <td>
              <button
                type="button"
                class="link job-run"
                :disabled="runningKey !== ''"
                @click="run(job)"
              >
                {{ runningKey === job.key ? '执行中…' : '执行一次' }}
              </button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <footer class="foot">
      手动执行走的还是 Spring 原本的调度线程池，任务本身不会跳过并发保护；
      实时推送类任务手动跑一次只多推一帧，不会影响下一帧的时间表。
    </footer>
  </div>
</template>

<style scoped>
.panel {
  display: grid;
  min-width: 0;
  gap: 16px;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 18px;
  border: 1px solid #dbe3ef;
  background: #fff;
}

.summary {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.summary strong {
  color: #1e3a8a;
  font-size: 22px;
}

.label {
  color: #64748b;
  font-size: 13px;
}

.warn {
  color: #b45309;
  font-size: 12px;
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

.notice {
  margin: 0;
  padding: 10px 16px;
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #1e40af;
}

.notice--bad {
  border-color: #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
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
  table-layout: fixed;
  border-collapse: collapse;
  background: #fff;
  font-size: 13px;
}

.table-scroll .table {
  min-width: 900px;
}

.table th:nth-child(1) {
  width: 26%;
}

.table th:nth-child(2) {
  width: 19%;
}

.table th:nth-child(3) {
  width: 10%;
}

.table th:nth-child(4),
.table th:nth-child(5) {
  width: 16%;
}

.table th:nth-child(6) {
  width: 13%;
}

.table th,
.table td {
  padding: 11px 12px;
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
  overflow-wrap: anywhere;
}

.table td:first-child strong {
  overflow-wrap: anywhere;
}

.target {
  margin-top: 3px;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.error {
  max-width: 360px;
  margin-top: 4px;
  overflow: hidden;
  color: #b91c1c;
  font-size: 12px;
  text-overflow: ellipsis;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.badge {
  padding: 2px 8px;
  font-size: 12px;
}

.badge--success {
  background: #dcfce7;
  color: #15803d;
}

.badge--error {
  background: #fee2e2;
  color: #b91c1c;
}

.badge--started {
  background: #fef3c7;
  color: #b45309;
}

.badge--none {
  background: #e2e8f0;
  color: #475569;
}

.link {
  padding: 5px 12px;
  border: 1px solid #1d4ed8;
  background: #fff;
  color: #1d4ed8;
  cursor: pointer;
}

.job-run {
  white-space: nowrap;
}

.link:disabled {
  border-color: #e2e8f0;
  color: #cbd5e1;
  cursor: not-allowed;
}

.foot {
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.7;
}
</style>
