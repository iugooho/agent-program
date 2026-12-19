<script setup lang="ts">
/**
 * 错误日志面板：浏览器运行时错误。
 *
 * 数据来自 client_errors 表（前端上报，正文已截断脱敏）。这里只覆盖「页面自己报错」；
 * Agent 与工具执行失败属于运行事件，点右上角的入口切到运行日志按状态 FAILED 查。
 *
 * 表格一行一条，点行展开堆栈——堆栈很长，放在详情行里比塞进单元格更可读。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchClientErrors, type ClientErrorLog } from '@/api/logManage'

import { timeText } from './format'

const SIZE = 20

const emit = defineEmits<{ openRuntime: [] }>()

const logs = ref<ClientErrorLog[]>([])
const total = ref(0)
const page = ref(1)
const kind = ref('')
const keyword = ref('')
const from = ref('')
const to = ref('')
const loading = ref(false)
const errorText = ref('')
const expanded = ref<number | null>(null)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

const queryParams = computed(() => ({
  kind: kind.value || undefined,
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

/** 摘要可能带换行，表格里压成一行。 */
function oneLine(text: string): string {
  return text.replace(/\s+/g, ' ').trim()
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchClientErrors({ ...queryParams.value, page: page.value, size: SIZE })
    logs.value = result.items
    total.value = result.total
    expanded.value = null
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '错误日志加载失败'
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function reset(): void {
  kind.value = ''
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

function toggle(index: number): void {
  expanded.value = expanded.value === index ? null : index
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
        <span>错误类型</span>
        <select v-model="kind" @change="search">
          <option value="">全部类型</option>
          <option value="runtime">runtime（运行时错误）</option>
          <option value="unhandledrejection">unhandledrejection（未处理的 Promise）</option>
        </select>
      </label>
      <label class="wide">
        <span>关键字</span>
        <input v-model="keyword" type="search" placeholder="错误摘要 / 路由 / 脚本地址" />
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
      <button type="button" class="ghost" @click="emit('openRuntime')">看运行失败事件 →</button>
    </form>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在加载错误日志…</p>
    <p v-else-if="logs.length === 0" class="hint">
      当前条件下没有前端错误。只收登录之后页面里产生的运行时错误，登录页的报错不上报。
    </p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th class="col-time">时间</th>
            <th class="col-user">账号</th>
            <th class="col-kind">类型</th>
            <th>摘要</th>
            <th class="col-route">路由</th>
          </tr>
        </thead>
        <tbody>
          <template v-for="(log, index) in logs" :key="log.id">
            <tr class="row" :class="{ 'row--open': expanded === index }" @click="toggle(index)">
              <td class="nowrap">{{ timeText(log.createTime) }}</td>
              <td>{{ log.username || '未登录' }}</td>
              <td>
                <span class="kind">{{ log.kind }}</span>
              </td>
              <td class="wrap">
                {{ oneLine(log.message) }}
                <span v-if="log.stack" class="more">点击看堆栈</span>
              </td>
              <td class="mono wrap" :title="log.route ?? ''">{{ log.route || '—' }}</td>
            </tr>
            <tr v-if="expanded === index" class="detail">
              <td colspan="5">
                <dl class="detail-grid">
                  <dt>服务端收到</dt>
                  <dd>{{ timeText(log.createTime) }}</dd>
                  <dt>浏览器时间</dt>
                  <dd>{{ log.clientTime || '—' }}</dd>
                  <dt>脚本地址</dt>
                  <dd class="mono break">{{ log.source || '—' }}</dd>
                  <dt>路由</dt>
                  <dd class="mono break">{{ log.route || '—' }}</dd>
                  <dt>客户端</dt>
                  <dd class="mono break">{{ log.userId ? `#${log.userId}` : '未登录' }}</dd>
                  <dt>堆栈</dt>
                  <dd>
                    <pre v-if="log.stack">{{ log.stack }}</pre>
                    <span v-else>—</span>
                  </dd>
                </dl>
              </td>
            </tr>
          </template>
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
  min-width: 150px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 14px;
}

.filters label.wide input {
  min-width: 250px;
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

.table td {
  color: #334155;
}

.col-time {
  width: 200px;
}

.col-user {
  width: 110px;
}

.col-kind {
  width: 150px;
}

.col-route {
  width: 190px;
}

.row {
  cursor: pointer;
}

.row:hover {
  background: #f8fafc;
}

.row--open {
  background: #eef4ff;
}

.nowrap {
  white-space: nowrap;
}

.wrap {
  word-break: break-all;
}

.break {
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

.kind {
  padding: 2px 8px;
  border-radius: 999px;
  background: #fee2e2;
  color: #b91c1c;
  font-size: 11px;
}

.more {
  margin-left: 6px;
  color: #1d4ed8;
  font-size: 11px;
}

.detail td {
  background: #f8fafc;
}

.detail-grid {
  display: grid;
  grid-template-columns: 92px 1fr;
  gap: 8px 14px;
  margin: 0;
  font-size: 12px;
}

.detail-grid dt {
  color: #64748b;
}

.detail-grid dd {
  margin: 0;
  color: #334155;
  word-break: break-all;
}

.detail-grid pre {
  margin: 0;
  max-height: 320px;
  overflow: auto;
  padding: 10px;
  border: 1px solid #e2e8f0;
  background: #fff;
  color: #1e293b;
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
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
