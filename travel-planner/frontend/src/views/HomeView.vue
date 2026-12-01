<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

/** 后台入口只对拿到 admin.console.access 的账号显示，普通用户看到的还是原首页。 */
const canConsole = computed(() => auth.can('admin.console.access'))

const adminEntries = [
  {
    to: '/dashboard',
    tag: 'SYS',
    title: '运营大屏',
    desc: '在线人数、活跃 UV、会话转化与热门目的地，两秒刷新一次。'
  },
  {
    to: '/admin/console',
    tag: 'ADM',
    title: '企业后台',
    desc: '用户启停、方案审核、操作日志、定时任务四块合一，写操作自动留痕。'
  },
  {
    to: '/admin/segments',
    tag: 'SEG',
    title: '用户画像分组',
    desc: '按最近活跃度分层，看各层人数、占比和人均事件量。'
  }
]

const highlights: string[] = [
  '需求解析 → 五路取数（景点 / 交通 / 住宿 / 餐饮 / 天气）并行',
  '主管 Agent 评审缺料并补派，排期与风险复核通过后才成稿',
  '缺城市、天数、人数、预算时先追问，用户补充后从断点续跑',
  '进度通过 SSE 实时推送，事件同时落成轨迹表'
]
</script>

<template>
  <section class="home">
    <p class="eyebrow">TRAVEL PLANNER</p>
    <h1>多 Agent 旅游规划</h1>
    <p class="lede">
      基于 LangGraph 的行程生成前端：输入一句自然语言需求，后端按图调度多个 Agent
      协作，产出带预算与每日安排的行程。
    </p>
    <RouterLink class="cta" to="/planner">进入行程规划 →</RouterLink>
    <ul class="highlights">
      <li v-for="item in highlights" :key="item" v-text="item" />
    </ul>

    <section v-if="canConsole" class="admin-entries">
      <p class="admin-entries__label">后台入口</p>
      <div class="admin-entries__grid">
        <RouterLink v-for="item in adminEntries" :key="item.to" class="admin-card" :to="item.to">
          <span class="admin-card__tag">{{ item.tag }}</span>
          <h2>{{ item.title }}</h2>
          <p>{{ item.desc }}</p>
          <span class="admin-card__more">进入 →</span>
        </RouterLink>
      </div>
    </section>
  </section>
</template>

<style scoped>
.home {
  max-width: 720px;
  margin: 0 auto;
}

.eyebrow {
  margin: 0 0 8px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.08em;
}

h1 {
  margin: 0;
  font-size: 32px;
}

.lede {
  margin: 12px 0 20px;
  color: #4b5563;
  line-height: 1.8;
}

.cta {
  display: inline-block;
  padding: 10px 18px;
  border-radius: 8px;
  background: #2563eb;
  color: #ffffff;
  font-weight: 600;
}

.highlights {
  margin: 24px 0 0;
  padding-left: 18px;
  color: #374151;
  line-height: 1.9;
}

.admin-entries {
  margin-top: 34px;
  padding-top: 22px;
  border-top: 1px solid #e5e7eb;
}

.admin-entries__label {
  margin: 0 0 12px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.08em;
}

.admin-entries__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 14px;
}

.admin-card {
  display: grid;
  gap: 6px;
  padding: 18px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #ffffff;
  color: inherit;
  text-decoration: none;
  transition:
    border-color 0.2s ease,
    box-shadow 0.2s ease,
    transform 0.2s ease;
}

.admin-card:hover {
  transform: translateY(-2px);
  border-color: rgb(37 99 235 / 45%);
  box-shadow: 0 14px 34px rgb(37 99 235 / 12%);
}

.admin-card__tag {
  color: #2563eb;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.1em;
}

.admin-card h2 {
  margin: 0;
  font-size: 17px;
}

.admin-card p {
  margin: 0;
  color: #6b7280;
  font-size: 13px;
  line-height: 1.7;
}

.admin-card__more {
  margin-top: 2px;
  color: #9ca3af;
  font-size: 12px;
}
</style>
