<script setup lang="ts">
/**
 * 登录日志面板：账号安全事件的时间线。
 *
 * 数据来自 auth_security_event 表（登录成功、登录失败、人机验证失败、撤销会话、改密、注销），
 * 不是日志文件——所以这里能按账号筛，也能看到每条事件的来源 IP 与客户端。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchLoginLogs, LOGIN_EVENT_LABELS, type LoginLog } from '@/api/logManage'

import { timeText } from './format'

const SIZE = 20

const logs = ref<LoginLog[]>([])
const total = ref(0)
const page = ref(1)
const eventType = ref('')
const keyword = ref('')
const from = ref('')
const to = ref('')
const loading = ref(false)
const errorText = ref('')

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

const queryParams = computed(() => ({
  eventType: eventType.value || undefined,
  keyword: keyword.value.trim() || undefined,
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

function eventLabel(value: string): string {
  return LOGIN_EVENT_LABELS[value] ?? value
}

/** 失败类事件高亮：登录失败、验证失败最需要被看见。 */
function eventTone(value: string): string {
  if (value === 'LOGIN_FAILED' || value === 'CAPTCHA_FAILED') {
    return 'bad'
  }
  if (value === 'ACCOUNT_DELETED' || value === 'SESSION_REVOKED') {
    return 'warn'
  }
  return 'ok'
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchLoginLogs({ ...queryParams.value, page: page.value, size: SIZE })
    logs.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '登录日志加载失败'
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function reset(): void {
  eventType.value = ''
  keyword.value = ''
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
        <span>事件类型</span>
        <select v-model="eventType" @change="search">
          <option value="">全部事件</option>
          <option v-for="(label, key) in LOGIN_EVENT_LABELS" :key="key" :value="key">
            {{ label }}
          </option>
        </select>
      </label>
      <label>
        <span>关键字</span>
        <input v-model="keyword" type="search" placeholder="账号 / IP / 描述" />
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

    <p v-if="loading" class="hint">正在加载登录日志…</p>
    <p v-else-if="logs.length === 0" class="hint">
      当前条件下没有登录事件。登录成功、失败与账号安全操作都会自动记一条。
    </p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th class="col-time">时间</th>
            <th class="col-user">账号</th>
            <th class="col-event">事件</th>
            <th>描述</th>
            <th class="col-ip">来源 IP</th>
            <th class="col-ua">客户端</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="log in logs" :key="log.id">
            <td class="col-time nowrap">{{ timeText(log.createTime) }}</td>
            <td>
              <strong>{{ log.username || '—' }}</strong>
              <span v-if="log.userId" class="uid">#{{ log.userId }}</span>
            </td>
            <td>
              <span class="event" :class="`event--${eventTone(log.eventType)}`">
                {{ eventLabel(log.eventType) }}
              </span>
            </td>
            <td class="wrap">{{ log.description || '—' }}</td>
            <td class="mono">{{ log.clientIp || '—' }}</td>
            <td class="mono wrap" :title="log.userAgent ?? ''">{{ log.userAgent || '—' }}</td>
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

.filters input,
.filters select {
  min-width: 160px;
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
  table-layout: fixed;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.table-scroll .table {
  min-width: 940px;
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

.col-time {
  width: 200px;
}

.col-user {
  width: 130px;
}

.col-event {
  width: 120px;
}

.col-ip {
  width: 130px;
}

.col-ua {
  width: 180px;
}

.nowrap {
  white-space: nowrap;
}

.wrap {
  word-break: break-all;
}

.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.uid {
  margin-left: 6px;
  color: #94a3b8;
  font-size: 11px;
}

.event {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  white-space: nowrap;
}

.event--ok {
  background: #dcfce7;
  color: #15803d;
}

.event--warn {
  background: #fef3c7;
  color: #b45309;
}

.event--bad {
  background: #fee2e2;
  color: #b91c1c;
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
