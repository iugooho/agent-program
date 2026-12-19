<script setup lang="ts">
/**
 * 操作日志面板：筛选后台写操作、查看详情、看概览并导出 CSV。
 *
 * 时间窗用 datetime-local，提交前补上秒，后端按 ISO.DATE_TIME 解析。
 */

import { computed, onMounted, ref } from 'vue'

import { http } from '@/api/http'
import {
  auditLogExportUrl,
  fetchAdminAuditLogs,
  fetchAdminAuditOverview,
  type AdminAuditLog,
  type AdminAuditOverview
} from '@/api/adminConsole'

import { timeText } from './format'

const SIZE = 20

const logs = ref<AdminAuditLog[]>([])
const overview = ref<AdminAuditOverview | null>(null)
const total = ref(0)
const page = ref(1)
const actor = ref('')
const action = ref('')
const path = ref('')
const targetType = ref('')
const statusCode = ref('')
const from = ref('')
const to = ref('')
const loading = ref(false)
const overviewLoading = ref(false)
const errorText = ref('')
const selected = ref<AdminAuditLog | null>(null)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

const queryParams = computed(() => ({
  actor: actor.value.trim(),
  action: action.value.trim(),
  path: path.value.trim(),
  targetType: targetType.value.trim(),
  statusCode: statusCode.value === '' ? undefined : Number(statusCode.value),
  from: toIso(from.value),
  to: toIso(to.value)
}))

/** datetime-local 只给到分钟，补秒才能让后端按 DATE_TIME 解析。 */
function toIso(value: string): string | undefined {
  if (!value) {
    return undefined
  }
  return value.length === 16 ? `${value}:00` : value
}

function codeTone(code: number | null): string {
  if (code === null) {
    return 'unknown'
  }
  if (code >= 500) {
    return 'server'
  }
  if (code >= 400) {
    return 'client'
  }
  return 'ok'
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchAdminAuditLogs({ ...queryParams.value, page: page.value, size: SIZE })
    logs.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '操作日志加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOverview(): Promise<void> {
  overviewLoading.value = true
  try {
    overview.value = await fetchAdminAuditOverview(queryParams.value)
  } catch {
    overview.value = null
  } finally {
    overviewLoading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
  void loadOverview()
}

function reset(): void {
  actor.value = ''
  action.value = ''
  path.value = ''
  targetType.value = ''
  statusCode.value = ''
  from.value = ''
  to.value = ''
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

function openDetail(log: AdminAuditLog): void {
  selected.value = log
}

function closeDetail(): void {
  selected.value = null
}

async function exportCsv(): Promise<void> {
  errorText.value = ''
  try {
    const response = await http.get(auditLogExportUrl(queryParams.value), { responseType: 'blob' })
    const blob = new Blob([response.data], { type: 'text/csv;charset=utf-8' })
    const downloadUrl = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = downloadUrl
    link.download = `audit-logs-${Date.now()}.csv`
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(downloadUrl)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '审计报表导出失败'
  }
}

onMounted(() => {
  void load()
  void loadOverview()
})

defineExpose({ load })
</script>

<template>
  <div class="panel">
    <form class="filters" @submit.prevent="search">
      <label>
        <span>操作人</span>
        <input v-model="actor" type="search" placeholder="账号关键字" />
      </label>
      <label>
        <span>动作</span>
        <input v-model="action" type="search" placeholder="PUT / 审核 / 登录" />
      </label>
      <label>
        <span>路径</span>
        <input v-model="path" type="search" placeholder="/admin/users" />
      </label>
      <label>
        <span>目标类型</span>
        <input v-model="targetType" type="search" placeholder="USER / REVIEW" />
      </label>
      <label>
        <span>状态码</span>
        <input v-model="statusCode" type="number" min="100" max="599" placeholder="200" />
      </label>
      <label>
        <span>开始</span>
        <input v-model="from" type="datetime-local" />
      </label>
      <label>
        <span>结束</span>
        <input v-model="to" type="datetime-local" />
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" class="ghost" @click="reset">重置</button>
      <button type="button" class="ghost" :disabled="loading" @click="exportCsv">导出 CSV</button>
    </form>

    <section v-if="overview" class="overview" aria-label="审计概览">
      <div class="metric">
        <span class="metric__label">日志总数</span>
        <strong>{{ overview.total }}</strong>
      </div>
      <div class="metric">
        <span class="metric__label">成功 2xx</span>
        <strong class="text-ok">{{ overview.successCount }}</strong>
      </div>
      <div class="metric">
        <span class="metric__label">客户端 4xx</span>
        <strong class="text-client">{{ overview.clientErrorCount }}</strong>
      </div>
      <div class="metric">
        <span class="metric__label">服务端 5xx</span>
        <strong class="text-server">{{ overview.serverErrorCount }}</strong>
      </div>
      <div class="metric">
        <span class="metric__label">操作人数</span>
        <strong>{{ overview.distinctActors }}</strong>
      </div>
      <span v-if="overviewLoading" class="metric__hint">统计刷新中…</span>
    </section>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在加载操作日志…</p>
    <p v-else-if="logs.length === 0" class="hint">
      没有匹配的操作日志。后台每次写操作都会自动落一条。
    </p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th>时间</th>
            <th>操作人</th>
            <th>动作</th>
            <th>请求</th>
            <th>状态</th>
            <th>目标</th>
            <th>来源 IP</th>
            <th>详情</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="log in logs" :key="log.id">
            <td>{{ timeText(log.createTime) }}</td>
            <td>
              <strong>{{ log.actorName || '—' }}</strong>
              <span v-if="log.actorRole" class="role">{{ log.actorRole }}</span>
            </td>
            <td>{{ log.action }}</td>
            <td class="mono">{{ log.httpMethod }} {{ log.path }}</td>
            <td>
              <span class="code" :class="`code--${codeTone(log.statusCode)}`">
                {{ log.statusCode ?? '—' }}
              </span>
            </td>
            <td>
              <span v-if="log.targetType">{{ log.targetType }} / {{ log.targetId || '—' }}</span>
              <span v-else>—</span>
              <div v-if="log.detail" class="detail" :title="log.detail">{{ log.detail }}</div>
            </td>
            <td class="mono">{{ log.clientIp || '—' }}</td>
            <td>
              <button type="button" class="link" @click="openDetail(log)">查看</button>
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
      <aside class="drawer" aria-label="日志详情">
        <header class="drawer__header">
          <h2>操作日志详情</h2>
          <button type="button" class="ghost" @click="closeDetail">关闭</button>
        </header>
        <dl class="detail-grid">
          <dt>日志编号</dt>
          <dd>{{ selected.id }}</dd>
          <dt>发生时间</dt>
          <dd>{{ timeText(selected.createTime) }}</dd>
          <dt>操作人</dt>
          <dd>{{ selected.actorName || '—' }}（{{ selected.actorRole || '—' }}）</dd>
          <dt>动作</dt>
          <dd>{{ selected.action }}</dd>
          <dt>请求</dt>
          <dd class="mono">{{ selected.httpMethod }} {{ selected.path }}</dd>
          <dt>状态码</dt>
          <dd>
            <span class="code" :class="`code--${codeTone(selected.statusCode)}`">
              {{ selected.statusCode ?? '—' }}
            </span>
          </dd>
          <dt>目标</dt>
          <dd>
            <span v-if="selected.targetType"
              >{{ selected.targetType }} / {{ selected.targetId || '—' }}</span
            >
            <span v-else>—</span>
          </dd>
          <dt>来源 IP</dt>
          <dd class="mono">{{ selected.clientIp || '—' }}</dd>
          <dt>变更细节</dt>
          <dd>{{ selected.detail || '—' }}</dd>
        </dl>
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

.filters input {
  min-width: 170px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 14px;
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

.overview {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 18px;
  padding: 14px 16px;
  border: 1px solid #dbe3ef;
  background: #f8fafc;
}

.metric {
  display: grid;
  gap: 4px;
}

.metric__label {
  color: #64748b;
  font-size: 12px;
}

.metric strong {
  color: #0f172a;
  font-size: 20px;
}

.metric__hint {
  color: #94a3b8;
  font-size: 12px;
}

.text-ok {
  color: #15803d;
}

.text-client {
  color: #b45309;
}

.text-server {
  color: #b91c1c;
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
  white-space: nowrap;
}

.role {
  margin-left: 6px;
  padding: 1px 6px;
  background: #eef2f7;
  color: #64748b;
  font-size: 11px;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.code {
  padding: 2px 8px;
  font-size: 12px;
}

.code--ok {
  background: #dcfce7;
  color: #15803d;
}

.code--client {
  background: #fef3c7;
  color: #b45309;
}

.code--server {
  background: #fee2e2;
  color: #b91c1c;
}

.code--unknown {
  background: #e2e8f0;
  color: #475569;
}

.detail {
  max-width: 360px;
  margin-top: 4px;
  overflow: hidden;
  color: #94a3b8;
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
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
  width: min(420px, 90vw);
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
  margin-bottom: 18px;
}

.drawer__header h2 {
  margin: 0;
  color: #0f172a;
  font-size: 18px;
}

.detail-grid {
  display: grid;
  grid-template-columns: 96px 1fr;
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
}
</style>
