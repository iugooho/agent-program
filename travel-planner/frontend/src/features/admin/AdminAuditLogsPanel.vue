<script setup lang="ts">
/**
 * 操作日志面板：按操作人、动作、时间窗过滤后台写操作，一眼看出谁在什么时候改了什么。
 *
 * 时间窗用 datetime-local，提交前补上秒，后端按 ISO.DATE_TIME 解析。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchAdminAuditLogs, type AdminAuditLog } from '@/api/adminConsole'

import { timeText } from './format'

const SIZE = 20

const logs = ref<AdminAuditLog[]>([])
const total = ref(0)
const page = ref(1)
const actor = ref('')
const action = ref('')
const from = ref('')
const to = ref('')
const loading = ref(false)
const errorText = ref('')

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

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
    const result = await fetchAdminAuditLogs({
      actor: actor.value.trim(),
      action: action.value.trim(),
      from: toIso(from.value),
      to: toIso(to.value),
      page: page.value,
      size: SIZE
    })
    logs.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '操作日志加载失败'
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function reset(): void {
  actor.value = ''
  action.value = ''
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

onMounted(() => {
  void load()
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
        <span>开始</span>
        <input v-model="from" type="datetime-local" />
      </label>
      <label>
        <span>结束</span>
        <input v-model="to" type="datetime-local" />
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" class="ghost" @click="reset">重置</button>
    </form>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在加载操作日志…</p>
    <p v-else-if="logs.length === 0" class="hint">
      没有匹配的操作日志。后台每次写操作都会自动落一条。
    </p>

    <table v-else class="table">
      <thead>
        <tr>
          <th>时间</th>
          <th>操作人</th>
          <th>动作</th>
          <th>请求</th>
          <th>状态</th>
          <th>目标</th>
          <th>来源 IP</th>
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
        </tr>
      </tbody>
    </table>

    <div class="pager">
      <span>共 {{ total }} 条，第 {{ page }} / {{ pageCount }} 页</span>
      <div>
        <button type="button" :disabled="page <= 1 || loading" @click="turn(-1)">上一页</button>
        <button type="button" :disabled="page >= pageCount || loading" @click="turn(1)">
          下一页
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.panel {
  display: grid;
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
</style>
