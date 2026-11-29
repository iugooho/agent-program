<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

import {
  fetchAgentPerf,
  fetchStatsOverview,
  fetchStatsTop,
  fetchStatsTrend,
  triggerStatsAggregate,
  type StatsOverview,
  type StatsRankItem,
  type StatsStepPerf,
  type StatsTrendPoint
} from '@/api/stats'
import EChartsPanel from '@/components/EChartsPanel.vue'
import { createStatsRealtimeClient, type RealtimeFrame } from '@/realtime/statsRealtime'
import type { Client } from '@stomp/stompjs'

const overview = ref<StatsOverview | null>(null)
const trendPoints = ref<StatsTrendPoint[]>([])
const topCities = ref<StatsRankItem[]>([])
const exportForms = ref<StatsRankItem[]>([])
const agentPerf = ref<StatsStepPerf[]>([])
const loading = ref(true)
const refreshing = ref(false)
const errorText = ref('')
const updatedAt = ref('')
const liveConnected = ref(false)

let timer: ReturnType<typeof setInterval> | undefined
let socket: Client | null = null

const axisStyle = {
  axisLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.35)' } },
  axisLabel: { color: '#a9bbd4', fontSize: 12 },
  splitLine: { lineStyle: { color: 'rgba(148, 163, 184, 0.14)' } }
}

const trendOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: ['行程', '会话', '活跃用户'], textStyle: { color: '#a9bbd4' }, top: 0 },
  grid: { left: 48, right: 24, top: 48, bottom: 32 },
  xAxis: {
    type: 'category',
    data: trendPoints.value.map((point) => point.statDate.slice(5)),
    ...axisStyle
  },
  yAxis: { type: 'value', ...axisStyle },
  series: [
    {
      name: '行程',
      type: 'line',
      smooth: true,
      symbolSize: 6,
      data: trendPoints.value.map((point) => point.tripCnt),
      itemStyle: { color: '#60a5fa' },
      areaStyle: { color: 'rgba(96, 165, 250, 0.16)' }
    },
    {
      name: '会话',
      type: 'line',
      smooth: true,
      data: trendPoints.value.map((point) => point.conversationCnt),
      itemStyle: { color: '#22d3ee' },
      areaStyle: { color: 'rgba(34, 211, 238, 0.10)' }
    },
    {
      name: '活跃用户',
      type: 'line',
      smooth: true,
      data: trendPoints.value.map((point) => point.uv),
      itemStyle: { color: '#a78bfa' }
    }
  ]
}))

const cityOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
  grid: { left: 80, right: 24, top: 24, bottom: 24 },
  xAxis: { type: 'value', ...axisStyle },
  yAxis: {
    type: 'category',
    data: topCities.value.map((item) => item.name).reverse(),
    ...axisStyle
  },
  series: [
    {
      type: 'bar',
      barWidth: 14,
      data: topCities.value.map((item) => item.value).reverse(),
      itemStyle: {
        borderRadius: [0, 6, 6, 0],
        color: {
          type: 'linear',
          x: 0,
          y: 0,
          x2: 1,
          y2: 0,
          colorStops: [
            { offset: 0, color: '#1d4ed8' },
            { offset: 1, color: '#60a5fa' }
          ]
        }
      }
    }
  ]
}))

const exportOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'item' },
  legend: { bottom: 0, textStyle: { color: '#a9bbd4' } },
  series: [
    {
      type: 'pie',
      radius: ['46%', '68%'],
      center: ['50%', '44%'],
      itemStyle: { borderColor: 'rgba(11, 30, 58, 0.9)', borderWidth: 2 },
      label: { color: '#dbeafe', fontSize: 12 },
      data: exportForms.value.map((item) => ({ name: item.name, value: item.value }))
    }
  ]
}))

const stepOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
  grid: { left: 96, right: 32, top: 24, bottom: 24 },
  xAxis: { type: 'value', name: 'ms', ...axisStyle },
  yAxis: {
    type: 'category',
    data: agentPerf.value.map((item) => item.step).reverse(),
    ...axisStyle
  },
  series: [
    {
      type: 'bar',
      barWidth: 14,
      data: agentPerf.value.map((item) => item.avgMs).reverse(),
      itemStyle: { borderRadius: [0, 6, 6, 0], color: '#22d3ee' }
    }
  ]
}))

const successRateText = computed(() =>
  overview.value ? `${overview.value.toolSuccessRate.toFixed(2)}%` : '--'
)

async function load(silent = false) {
  if (!silent) {
    loading.value = true
  } else {
    refreshing.value = true
  }
  errorText.value = ''
  try {
    const [overviewData, trendData, cityData, exportData, perfData] = await Promise.all([
      fetchStatsOverview(),
      fetchStatsTrend(7),
      fetchStatsTop('CITY', 8),
      fetchStatsTop('EXPORT_TYPE', 5),
      fetchAgentPerf(8)
    ])
    overview.value = overviewData
    trendPoints.value = trendData.points
    topCities.value = cityData
    exportForms.value = exportData
    agentPerf.value = perfData
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '数据加载失败'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

async function aggregateToday() {
  refreshing.value = true
  try {
    await triggerStatsAggregate()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '聚合失败'
  } finally {
    refreshing.value = false
    await load(true)
  }
}

/** 收到推送帧：直接替换 KPI、热门目的地、环节耗时，趋势里今天那一点也跟着更新。 */
function applyFrame(frame: RealtimeFrame) {
  const day = frame.overview
  overview.value = { ...day }
  topCities.value = day.topCities
  agentPerf.value = frame.steps
  const lastIndex = trendPoints.value.length - 1
  if (lastIndex >= 0) {
    trendPoints.value[lastIndex] = {
      statDate: day.statDate,
      uv: day.uv,
      conversationCnt: day.conversationCnt,
      tripCnt: day.tripCnt,
      exportCnt: day.exportCnt,
      conversionRate: day.conversionRate
    }
  }
  updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
}

onMounted(() => {
  void load()
  // 兜底轮询：只在没连上 WebSocket 时跑，连上了就完全交给推送，不重复请求
  timer = setInterval(() => {
    if (!liveConnected.value) {
      void load(true)
    }
  }, 10000)
  socket = createStatsRealtimeClient(applyFrame, (connected) => {
    liveConnected.value = connected
  })
  socket?.activate()
})

onBeforeUnmount(() => {
  if (timer) {
    clearInterval(timer)
  }
  void socket?.deactivate()
})
</script>

<template>
  <section class="screen">
    <header class="screen__head">
      <div>
        <p class="screen__eyebrow">TRAVEL PLANNER · 运营数据大屏</p>
        <h1 class="screen__title">今日系统运行概览</h1>
      </div>
      <div class="screen__tools">
        <span class="screen__live" :class="{ 'screen__live--on': liveConnected }">
          {{ liveConnected ? '实时推送中' : '轮询兜底' }}
        </span>
        <span v-if="updatedAt" class="screen__time">更新于 {{ updatedAt }}</span>
        <button class="screen__btn" type="button" :disabled="refreshing" @click="aggregateToday">
          补算今天
        </button>
        <button class="screen__btn" type="button" :disabled="refreshing" @click="load(true)">
          刷新
        </button>
      </div>
    </header>

    <p v-if="errorText" class="screen__error">{{ errorText }}</p>
    <p v-if="loading" class="screen__hint">正在加载统计数据…</p>

    <div class="kpi">
      <article class="kpi__card">
        <p class="kpi__label">活跃用户 UV</p>
        <p class="kpi__value">{{ overview?.uv ?? '--' }}</p>
        <p class="kpi__sub">新增 {{ overview?.newUserCnt ?? '--' }} 人</p>
      </article>
      <article class="kpi__card">
        <p class="kpi__label">会话数</p>
        <p class="kpi__value">{{ overview?.conversationCnt ?? '--' }}</p>
        <p class="kpi__sub">转化率 {{ overview?.conversionRate ?? '--' }}%</p>
      </article>
      <article class="kpi__card kpi__card--strong">
        <p class="kpi__label">生成行程</p>
        <p class="kpi__value">{{ overview?.tripCnt ?? '--' }}</p>
        <p class="kpi__sub">平均耗时 {{ overview?.avgGenerateMs ?? '--' }} ms</p>
      </article>
      <article class="kpi__card">
        <p class="kpi__label">导出次数</p>
        <p class="kpi__value">{{ overview?.exportCnt ?? '--' }}</p>
        <p class="kpi__sub">统计日期 {{ overview?.statDate ?? '--' }}</p>
      </article>
      <article class="kpi__card">
        <p class="kpi__label">工具成功率</p>
        <p class="kpi__value">{{ successRateText }}</p>
        <p class="kpi__sub">降级 {{ overview?.degradedCnt ?? '--' }} 次</p>
      </article>
    </div>

    <div class="grid">
      <div class="grid__item grid__item--wide">
        <EChartsPanel title="近 7 天核心指标" :option="trendOption" height="300px" />
      </div>
      <div class="grid__item">
        <EChartsPanel title="热门目的地 Top 8" :option="cityOption" height="300px" />
      </div>
      <div class="grid__item">
        <EChartsPanel title="导出格式分布" :option="exportOption" height="300px" />
      </div>
      <div class="grid__item grid__item--wide">
        <EChartsPanel title="智能体环节平均耗时" :option="stepOption" height="300px" />
      </div>
    </div>

    <p class="screen__foot">
      今天的数字实时计算：埋点落库后 2 秒内通过 WebSocket 推到这里（连接需登录态，握手校验 JWT）；
      当天快照进 Redis 缓存 2 秒，历史日期读 stats_daily 预聚合表，趋势图一次查询出全量。
    </p>
  </section>
</template>

<style scoped>
.screen {
  min-height: 100vh;
  padding: 28px 32px 40px;
  background:
    radial-gradient(circle at 18% 12%, rgba(37, 99, 235, 0.28), transparent 46%),
    radial-gradient(circle at 82% 6%, rgba(34, 211, 238, 0.16), transparent 42%),
    linear-gradient(160deg, #0b1e3a 0%, #071630 45%, #040f22 100%);
  color: #e2ecfb;
}

.screen__head {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  align-items: flex-end;
  justify-content: space-between;
}

.screen__eyebrow {
  margin: 0 0 6px;
  font-size: 12px;
  letter-spacing: 0.18em;
  color: #7dd3fc;
}

.screen__title {
  margin: 0;
  font-size: 26px;
  font-weight: 600;
  color: #f8fbff;
}

.screen__tools {
  display: flex;
  gap: 10px;
  align-items: center;
}

.screen__time {
  font-size: 12px;
  color: #93a8c4;
}

.screen__live {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  padding: 5px 12px;
  border: 1px solid rgba(148, 163, 184, 0.4);
  border-radius: 999px;
  font-size: 12px;
  color: #a9bbd4;
}

.screen__live::before {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #64748b;
  content: '';
}

.screen__live--on {
  border-color: rgba(34, 211, 238, 0.55);
  color: #a5f3fc;
}

.screen__live--on::before {
  background: #22d3ee;
  box-shadow: 0 0 8px rgba(34, 211, 238, 0.9);
}

.screen__btn {
  padding: 8px 16px;
  border: 1px solid rgba(96, 165, 250, 0.45);
  border-radius: 999px;
  background: rgba(59, 130, 246, 0.16);
  color: #dbeafe;
  font-size: 13px;
  cursor: pointer;
  transition: background 0.2s ease;
}

.screen__btn:hover:not(:disabled) {
  background: rgba(59, 130, 246, 0.32);
}

.screen__btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.screen__error {
  margin: 16px 0 0;
  padding: 10px 14px;
  border: 1px solid rgba(248, 113, 113, 0.4);
  border-radius: 10px;
  background: rgba(248, 113, 113, 0.12);
  font-size: 13px;
  color: #fecaca;
}

.screen__hint {
  margin: 16px 0 0;
  font-size: 13px;
  color: #93a8c4;
}

.kpi {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 16px;
  margin: 22px 0 8px;
}

.kpi__card {
  padding: 18px 20px;
  border: 1px solid rgba(96, 165, 250, 0.22);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.06);
  box-shadow: 0 18px 40px rgba(4, 12, 28, 0.38);
  backdrop-filter: blur(14px);
}

.kpi__card--strong {
  border-color: rgba(96, 165, 250, 0.5);
  background: linear-gradient(150deg, rgba(37, 99, 235, 0.34), rgba(255, 255, 255, 0.05));
}

.kpi__label {
  margin: 0 0 10px;
  font-size: 13px;
  color: #a9bbd4;
}

.kpi__value {
  margin: 0;
  font-size: 30px;
  font-weight: 600;
  line-height: 1.1;
  color: #f8fbff;
}

.kpi__sub {
  margin: 10px 0 0;
  font-size: 12px;
  color: #8fa6c4;
}

.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: 16px;
}

.grid__item--wide {
  grid-column: span 2;
}

.screen__foot {
  margin: 20px 0 0;
  font-size: 12px;
  color: #8298b6;
}

/* 让通用的 EChartsPanel 融进深色大屏：只改外观，不动它的逻辑 */
:deep(.chart-panel) {
  height: 100%;
  border-color: rgba(96, 165, 250, 0.22);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.05);
  box-shadow: 0 18px 40px rgba(4, 12, 28, 0.32);
  backdrop-filter: blur(14px);
}

:deep(.chart-panel__title) {
  color: #dbeafe;
  font-size: 14px;
  font-weight: 500;
}

@media (max-width: 960px) {
  .grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .grid__item--wide {
    grid-column: span 1;
  }
}
</style>
