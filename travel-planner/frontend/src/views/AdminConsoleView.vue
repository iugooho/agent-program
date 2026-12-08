<script setup lang="ts">
/**
 * 企业后台管理台：把用户、审核、行程、操作日志、运行日志、定时任务面板收在一个页面里。
 *
 * 面板懒挂载：第一次点开才发请求，之后用 v-show 保活，来回切不会重复拉数据。
 * 运行日志 Tab 受 runtime.log.read 权限控制；支持
 * /admin/console?tab=runtime&status=degraded 从大屏降级卡片等入口带筛选跳入。
 */

import { computed, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'

import type { RuntimeEventQuery } from '@/api/adminConsole'
import AdminAuditLogsPanel from '@/features/admin/AdminAuditLogsPanel.vue'
import AdminReviewsPanel from '@/features/admin/AdminReviewsPanel.vue'
import AdminRuntimeLogsPanel from '@/features/admin/AdminRuntimeLogsPanel.vue'
import AdminTripsPanel from '@/features/admin/AdminTripsPanel.vue'
import AdminUsersPanel from '@/features/admin/AdminUsersPanel.vue'
import ScheduledJobsPanel from '@/features/admin/ScheduledJobsPanel.vue'
import { useAuthStore } from '@/stores/auth'

type TabKey = 'users' | 'reviews' | 'trips' | 'logs' | 'runtime' | 'jobs'

interface Tab {
  key: TabKey
  label: string
  hint: string
  permission?: string
}

const route = useRoute()
const auth = useAuthStore()

const TABS: Tab[] = [
  { key: 'users', label: '用户管理', hint: '查账号、启停账号，禁用后该账号立刻无法登录' },
  { key: 'reviews', label: '审核中心', hint: '处理待审方案，通过或驳回都会留审核人' },
  {
    key: 'trips',
    label: '行程浏览',
    hint: '全站行程按账号和模式查，列表只给报文字符数，点开才加载整段 JSON'
  },
  { key: 'logs', label: '操作日志', hint: '后台每次写操作自动落一条，可按人和时间窗查' },
  {
    key: 'runtime',
    label: '运行日志',
    hint: 'Agent、工具与外部数据源的每次调用统一留痕，可按原因码 / runId 下钻',
    permission: 'runtime.log.read'
  },
  { key: 'jobs', label: '定时任务', hint: '查看调度状态，需要时手动补跑一次' }
]

const visibleTabs = computed(() =>
  TABS.filter((item) => !item.permission || auth.can(item.permission))
)

function initialTab(): TabKey {
  const wanted = String(route.query.tab ?? '') as TabKey
  if (visibleTabs.value.some((item) => item.key === wanted)) {
    return wanted
  }
  return 'users'
}

const tab = ref<TabKey>(initialTab())
const visited = reactive<Record<TabKey, boolean>>({
  users: tab.value === 'users',
  reviews: tab.value === 'reviews',
  trips: tab.value === 'trips',
  logs: tab.value === 'logs',
  runtime: tab.value === 'runtime',
  jobs: tab.value === 'jobs'
})

/** 从路由 query 解析运行日志初始筛选（大屏下钻、调试台跳转共用）。 */
const runtimeInitial = computed<Partial<RuntimeEventQuery>>(() => {
  const query = route.query
  const pick = (key: string): string | undefined => {
    const value = query[key]
    return typeof value === 'string' && value ? value : undefined
  }
  const rawUserId = pick('userId')
  const parsedUserId = rawUserId ? Number(rawUserId) : NaN
  return {
    userId: Number.isFinite(parsedUserId) && parsedUserId > 0 ? parsedUserId : undefined,
    status: pick('status'),
    runId: pick('runId'),
    tripId: pick('tripId'),
    toolName: pick('toolName'),
    agentName: pick('agentName'),
    reasonCode: pick('reasonCode'),
    eventType: pick('eventType'),
    eventSource: pick('eventSource'),
    keyword: pick('keyword'),
    from: pick('from'),
    to: pick('to'),
    degraded: query.degraded === 'true'
  }
})

function select(key: TabKey): void {
  tab.value = key
  visited[key] = true
}
</script>

<template>
  <section class="console">
    <header class="intro">
      <p class="eyebrow">ADMIN CONSOLE</p>
      <h1>企业后台管理台</h1>
      <p>
        用户、审核、行程、操作日志、运行日志、调度共用一套权限点：进页面要
        <code>admin.console.access</code>，具体操作再按 <code>admin.user.manage</code>、
        <code>admin.review.manage</code>、<code>runtime.log.read</code> 之类细粒度校验。
      </p>
    </header>

    <nav class="tabs">
      <button
        v-for="item in visibleTabs"
        :key="item.key"
        type="button"
        class="tab"
        :class="{ 'tab--on': tab === item.key }"
        @click="select(item.key)"
      >
        {{ item.label }}
      </button>
    </nav>

    <p class="tab-hint">{{ visibleTabs.find((item) => item.key === tab)?.hint }}</p>

    <div class="panels">
      <AdminUsersPanel v-if="visited.users" v-show="tab === 'users'" />
      <AdminReviewsPanel v-if="visited.reviews" v-show="tab === 'reviews'" />
      <AdminTripsPanel v-if="visited.trips" v-show="tab === 'trips'" />
      <AdminAuditLogsPanel v-if="visited.logs" v-show="tab === 'logs'" />
      <AdminRuntimeLogsPanel
        v-if="visited.runtime"
        v-show="tab === 'runtime'"
        :initial="runtimeInitial"
      />
      <ScheduledJobsPanel v-if="visited.jobs" v-show="tab === 'jobs'" />
    </div>
  </section>
</template>

<style scoped>
.console {
  display: grid;
  gap: 18px;
  max-width: 1180px;
  margin: 0 auto;
  padding: 8px 0 40px;
}

.intro {
  max-width: 820px;
}

.eyebrow {
  margin: 0 0 8px;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.14em;
}

h1 {
  margin: 0;
  color: #0f172a;
  font-size: 28px;
}

.intro > p:last-child {
  margin: 10px 0 0;
  color: #64748b;
  line-height: 1.75;
}

.intro code {
  padding: 1px 6px;
  background: #eef2f7;
  color: #334155;
  font-size: 13px;
}

.tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  border-bottom: 1px solid #dbe3ef;
}

.tab {
  padding: 11px 20px;
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: #64748b;
  font-size: 14px;
  cursor: pointer;
}

.tab:hover {
  color: #1d4ed8;
}

.tab--on {
  border-bottom-color: #1d4ed8;
  color: #1d4ed8;
  font-weight: 700;
}

.tab-hint {
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
}

.panels {
  min-height: 320px;
}
</style>
