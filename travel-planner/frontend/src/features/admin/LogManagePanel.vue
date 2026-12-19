<script setup lang="ts">
/**
 * 日志管理面板：把四类日志收在一个入口下。
 *
 * 四个子页的分工按「谁在问什么」划分：
 * 操作日志＝谁改了后台数据（admin_audit_log），登录日志＝谁进出了系统（auth_security_event），
 * 运行日志＝Agent 与工具怎么跑的（runtime_events），错误日志＝页面报了什么（client_errors）。
 *
 * 前两个在库里是不同表、不同接口，所以子页各自保留自己的筛选与分页；
 * 懒挂载 + v-show 保活，来回切不会重复打请求。
 */

import { reactive, ref } from 'vue'

import type { RuntimeEventQuery } from '@/api/adminConsole'

import AdminAuditLogsPanel from './AdminAuditLogsPanel.vue'
import AdminErrorLogsPanel from './AdminErrorLogsPanel.vue'
import AdminLogOverviewPanel from './AdminLogOverviewPanel.vue'
import AdminLoginLogsPanel from './AdminLoginLogsPanel.vue'
import AdminRuntimeLogsPanel from './AdminRuntimeLogsPanel.vue'
import AdminSecurityAuditPanel from './AdminSecurityAuditPanel.vue'

/** 子页标识。 */
export type LogSubTab = 'overview' | 'operation' | 'login' | 'runtime' | 'error' | 'audit'

const SUBTABS: { key: LogSubTab; label: string; hint: string }[] = [
  {
    key: 'overview',
    label: '概览统计',
    hint: '四类日志的总量与今日增量、近七天趋势，先看这里判断要不要往下查'
  },
  {
    key: 'operation',
    label: '操作日志',
    hint: '后台每次写操作自动落一条，可按人和时间窗查，支持导出'
  },
  { key: 'login', label: '登录日志', hint: '登录成功与失败、人机验证、撤销会话、改密与注销' },
  {
    key: 'runtime',
    label: '运行日志',
    hint: 'Agent、工具与外部数据源的每次调用留痕，可按原因码 / runId 下钻'
  },
  { key: 'error', label: '错误日志', hint: '浏览器运行时错误，正文已截断脱敏，点行看堆栈' },
  {
    key: 'audit',
    label: '安全审计',
    hint: '按 IP 聚合登录失败，达到阈值即标记可疑来源；规则可解释、阈值可调'
  }
]

const props = defineProps<{
  /** 初始子页，来自路由（大屏下钻、调试台跳转会带过来）。 */
  initialSub?: LogSubTab
  /** 运行日志子页的初始筛选。 */
  initialRuntime?: Partial<RuntimeEventQuery>
}>()

const active = ref<LogSubTab>(props.initialSub ?? 'overview')
const visited = reactive<Record<LogSubTab, boolean>>({
  overview: active.value === 'overview',
  operation: active.value === 'operation',
  login: active.value === 'login',
  runtime: active.value === 'runtime',
  error: active.value === 'error',
  audit: active.value === 'audit'
})

function select(key: LogSubTab): void {
  active.value = key
  visited[key] = true
}

const activeHint = () => SUBTABS.find((item) => item.key === active.value)?.hint ?? ''
</script>

<template>
  <div class="manage">
    <nav class="subs">
      <button
        v-for="item in SUBTABS"
        :key="item.key"
        type="button"
        class="sub"
        :class="{ 'sub--on': active === item.key }"
        @click="select(item.key)"
      >
        {{ item.label }}
      </button>
    </nav>

    <p class="sub-hint">{{ activeHint() }}</p>

    <div class="bodies">
      <AdminLogOverviewPanel
        v-if="visited.overview"
        v-show="active === 'overview'"
        @open="select"
      />
      <AdminAuditLogsPanel v-if="visited.operation" v-show="active === 'operation'" />
      <AdminLoginLogsPanel v-if="visited.login" v-show="active === 'login'" />
      <AdminRuntimeLogsPanel
        v-if="visited.runtime"
        v-show="active === 'runtime'"
        :initial="initialRuntime"
      />
      <AdminErrorLogsPanel
        v-if="visited.error"
        v-show="active === 'error'"
        @open-runtime="select('runtime')"
      />
      <AdminSecurityAuditPanel v-if="visited.audit" v-show="active === 'audit'" />
    </div>
  </div>
</template>

<style scoped>
.manage {
  display: grid;
  gap: 14px;
}

.subs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 4px;
  border: 1px solid #dbe3ef;
  border-radius: 8px;
  background: #f8fafc;
}

.sub {
  padding: 8px 16px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #475569;
  font-size: 13px;
  cursor: pointer;
}

.sub:hover {
  color: #1d4ed8;
}

.sub--on {
  background: #fff;
  color: #1d4ed8;
  font-weight: 700;
  box-shadow: 0 1px 3px rgb(15 23 42 / 10%);
}

.sub-hint {
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
}

.bodies {
  min-height: 280px;
}
</style>
