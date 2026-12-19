<script setup lang="ts">
/**
 * 企业后台管理台：把用户、审核、行程、日志管理、定时任务面板收在一个页面里。
 *
 * 面板懒挂载：第一次点开才发请求，之后用 v-show 保活，来回切不会重复拉数据。
 * 日志管理把操作/登录/运行/错误四类收在一个入口下，受 runtime.log.read 权限控制；
 * 支持 /admin/console?tab=logmanage&sub=runtime 这类深链接，旧的 tab=runtime、
 * tab=logs 也仍然能落到对应子页（大屏降级卡片、调试台的跳转都走这里）。
 */

import { computed, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'

import type { RuntimeEventQuery } from '@/api/adminConsole'
import AdminReviewsPanel from '@/features/admin/AdminReviewsPanel.vue'
import AdminTripsPanel from '@/features/admin/AdminTripsPanel.vue'
import AdminUsersPanel from '@/features/admin/AdminUsersPanel.vue'
import LogManagePanel, { type LogSubTab } from '@/features/admin/LogManagePanel.vue'
import ScheduledJobsPanel from '@/features/admin/ScheduledJobsPanel.vue'
import { useAuthStore } from '@/stores/auth'

type TabKey = 'users' | 'reviews' | 'trips' | 'logmanage' | 'jobs'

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
  {
    key: 'logmanage',
    label: '日志管理',
    hint: '操作、登录、运行、错误四类日志收在一个入口：是谁改了数据、谁进出了系统、Agent 怎么跑的、页面报了什么',
    permission: 'runtime.log.read'
  },
  { key: 'jobs', label: '定时任务', hint: '查看调度状态，需要时手动补跑一次' }
]

const visibleTabs = computed(() =>
  TABS.filter((item) => !item.permission || auth.can(item.permission))
)

/** 旧深链接的 tab 值映射到新的日志管理子页，避免收藏夹与大屏下钻失效。 */
const LEGACY_LOG_TABS: Record<string, LogSubTab> = { logs: 'operation', runtime: 'runtime' }

/** 日志管理支持的子页，顺序与 LogManagePanel 的 SUBTABS 一致。 */
const LOG_SUBS: LogSubTab[] = ['overview', 'operation', 'login', 'runtime', 'error', 'audit']

function initialTab(): TabKey {
  const wanted = String(route.query.tab ?? '')
  if (wanted in LEGACY_LOG_TABS) {
    return 'logmanage'
  }
  if (visibleTabs.value.some((item) => item.key === wanted)) {
    return wanted as TabKey
  }
  return 'users'
}

/** 日志管理的初始子页：tab=runtime / tab=logs 落对应子页，其余看 sub 参数，默认概览。 */
const logInitialSub = computed<LogSubTab>(() => {
  const wanted = String(route.query.tab ?? '')
  if (wanted in LEGACY_LOG_TABS) {
    return LEGACY_LOG_TABS[wanted]
  }
  const sub = String(route.query.sub ?? '')
  if (LOG_SUBS.includes(sub as LogSubTab)) {
    return sub as LogSubTab
  }
  return 'overview'
})

const tab = ref<TabKey>(initialTab())
const visited = reactive<Record<TabKey, boolean>>({
  users: tab.value === 'users',
  reviews: tab.value === 'reviews',
  trips: tab.value === 'trips',
  logmanage: tab.value === 'logmanage',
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
        用户、审核、行程、日志管理、调度共用一套权限点：进页面要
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
      <LogManagePanel
        v-if="visited.logmanage"
        v-show="tab === 'logmanage'"
        :initial-sub="logInitialSub"
        :initial-runtime="runtimeInitial"
      />
      <ScheduledJobsPanel v-if="visited.jobs" v-show="tab === 'jobs'" />
    </div>
  </section>
</template>

<style scoped>
.console {
  display: grid;
  width: 100%;
  min-width: 0;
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
  min-width: 0;
  min-height: 320px;
}

.panels > * {
  min-width: 0;
}
</style>
