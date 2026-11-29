<script setup lang="ts">
import { RouterLink } from 'vue-router'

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
</style>
