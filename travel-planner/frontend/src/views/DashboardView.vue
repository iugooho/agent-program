<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { computed, onMounted, ref } from 'vue'

import EChartsPanel from '@/components/EChartsPanel.vue'
import { http } from '@/api/http'
import { describeError } from '@/features/planner/api'

/** 后端 /api/v1/admin/stats 的返回：口径与 agent-service 的 runs 表一致。 */
interface DailyPoint {
  date: string
  runs: number
  completed: number
}

interface AdminStats {
  total: number
  completed: number
  answered: number
  failed: number
  awaiting: number
  daily: DailyPoint[]
  avg_seconds: number
  completion_rate: number
  top_queries: Array<{ query: string; count: number }>
}

const stats = ref<AdminStats | null>(null)
const loading = ref(true)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const response = await http.get<{ data: AdminStats }>('/v1/admin/stats')
    stats.value = response.data.data
  } catch (exception) {
    // 统计挂了不能影响别的页面：这里只把原因写在卡片里
    error.value = describeError(exception)
  } finally {
    loading.value = false
  }
}

onMounted(load)

const hasDaily = computed(() => (stats.value?.daily?.length ?? 0) > 0)

/** 曲线只画真实有数据的日子，没有数据就画空轴，不拿假点凑形状。 */
const option = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: ['全部运行', '完成'], right: 10, top: 0, itemWidth: 12, itemHeight: 8 },
  grid: { left: 40, right: 20, top: 40, bottom: 30 },
  xAxis: {
    type: 'category',
    data: (stats.value?.daily ?? []).map((point) => point.date.slice(5))
  },
  yAxis: { type: 'value', minInterval: 1 },
  series: [
    {
      name: '全部运行',
      type: 'line',
      smooth: true,
      data: (stats.value?.daily ?? []).map((point) => point.runs)
    },
    {
      name: '完成',
      type: 'line',
      smooth: true,
      data: (stats.value?.daily ?? []).map((point) => point.completed)
    }
  ]
}))

function percent(value: number | undefined): string {
  return `${Math.round((value ?? 0) * 100)}%`
}

function seconds(value: number | undefined): string {
  const total = Math.round(value ?? 0)
  if (!total) return '—'
  return total >= 60 ? `${(total / 60).toFixed(1)} 分钟` : `${total} 秒`
}
</script>

<template>
  <section class="dashboard">
    <header class="dash-head">
      <div>
        <p class="eyebrow">ADMIN</p>
        <h1>运行看板</h1>
        <p class="dash-sub">数据来自行程 run 台账，没有就显示 0，不做假曲线。</p>
      </div>
      <button type="button" class="dash-refresh" :disabled="loading" @click="load">
        {{ loading ? '加载中…' : '刷新' }}
      </button>
    </header>

    <p v-if="error" class="dash-error">{{ error }}</p>

    <div class="metrics">
      <div class="metric-card">
        <span>总运行</span>
        <strong>{{ stats?.total ?? 0 }}</strong>
      </div>
      <div class="metric-card">
        <span>完成率</span>
        <strong>{{ percent(stats?.completion_rate) }}</strong>
        <em>{{ stats?.completed ?? 0 }} 条成稿</em>
      </div>
      <div class="metric-card">
        <span>平均耗时</span>
        <strong>{{ seconds(stats?.avg_seconds) }}</strong>
        <em>从受理到成稿</em>
      </div>
      <div class="metric-card">
        <span>待补参 / 失败</span>
        <strong>{{ stats?.awaiting ?? 0 }} / {{ stats?.failed ?? 0 }}</strong>
        <em>追问与报错分开看</em>
      </div>
    </div>

    <EChartsPanel v-if="hasDaily" title="最近运行量（按天）" :option="option" />
    <div v-else class="dash-empty">还没有运行记录，去「规划」页生成一版就能看到曲线。</div>

    <div class="panels">
      <section class="panel">
        <h2>热门需求</h2>
        <ul v-if="(stats?.top_queries ?? []).length > 0">
          <li v-for="row in stats?.top_queries ?? []" :key="row.query">
            <span class="q-text">{{ row.query }}</span>
            <span class="q-count">{{ row.count }} 次</span>
          </li>
        </ul>
        <p v-else class="dash-muted">还没有重复出现的需求。</p>
      </section>

      <section class="panel">
        <h2>线路库 / 产品上架</h2>
        <p class="dash-muted">
          线路库已上线：建线路 → 建为草稿 → 补齐名称、城市、天数、价格后上架，上架前会逐项校验。
          行程明细仍由智能体现算，线路库存的是"卖什么"。
        </p>
        <p class="dash-muted">话术风格也走同一页：按"键 + 风格"发布新版本，旧版停用但留痕。</p>
        <RouterLink class="dash-link" to="/admin">去运营配置 →</RouterLink>
      </section>
    </div>
  </section>
</template>

<style scoped>
.dashboard {
  display: grid;
  gap: 18px;
}

.dash-head {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: flex-end;
  justify-content: space-between;
}

.eyebrow {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 12px;
  letter-spacing: 0.08em;
}

h1 {
  margin: 0;
  font-size: 22px;
  color: #111827;
}

.dash-sub {
  margin: 6px 0 0;
  color: #6b7280;
  font-size: 13px;
}

.dash-refresh {
  padding: 7px 14px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: #374151;
  font-size: 13px;
  cursor: pointer;
}

.dash-refresh:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.dash-error {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid #fecaca;
  border-radius: 8px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 12px;
}

.metric-card {
  display: grid;
  gap: 4px;
  padding: 14px 16px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
}

.metric-card span {
  color: #6b7280;
  font-size: 12px;
}

.metric-card strong {
  color: #111827;
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}

.metric-card em {
  color: #9ca3af;
  font-size: 12px;
  font-style: normal;
}

.dash-empty {
  padding: 28px 16px;
  border: 1px dashed #d1d5db;
  border-radius: 10px;
  color: #6b7280;
  font-size: 13px;
  text-align: center;
}

.panels {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 12px;
}

.panel {
  padding: 14px 16px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
}

.panel h2 {
  margin: 0 0 10px;
  font-size: 14px;
  color: #111827;
}

.panel ul {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.panel li {
  display: flex;
  gap: 10px;
  justify-content: space-between;
  font-size: 13px;
  color: #374151;
}

.q-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.q-count {
  color: #6b7280;
  white-space: nowrap;
}

.dash-muted {
  margin: 0 0 8px;
  color: #6b7280;
  font-size: 13px;
  line-height: 1.6;
}

.dash-link {
  color: #1d4ed8;
  font-size: 13px;
  text-decoration: none;
}

.dash-link:hover {
  text-decoration: underline;
}
</style>
