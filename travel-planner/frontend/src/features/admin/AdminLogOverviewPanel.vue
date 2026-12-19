<script setup lang="ts">
/**
 * 日志概览面板：进入日志管理先看这里，四类日志的总量与今日增量一眼对上。
 *
 * 数据来自一次 `/admin/log-overview`：四张表各自的 COUNT、近七天按天计数、可疑登录来源。
 * 卡片下面的柱状图不引图表库——七天四个序列，用 flex 高度画足够，也省一个依赖。
 *
 * 每张卡片都能跳到对应子页，跳转由容器处理（emit）。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchLogOverview, type LogOverview, type TrendPoint } from '@/api/logManage'

const emit = defineEmits<{ open: [sub: 'operation' | 'login' | 'runtime' | 'error' | 'audit'] }>()

const overview = ref<LogOverview | null>(null)
const loading = ref(false)
const errorText = ref('')

const CARDS = [
  { key: 'audit', label: '操作日志', sub: 'operation', note: '后台写操作留痕' },
  { key: 'login', label: '登录日志', sub: 'login', note: '登录与账号安全事件' },
  { key: 'runtime', label: '运行日志', sub: 'runtime', note: 'Agent / 工具 / 数据源' },
  { key: 'error', label: '错误日志', sub: 'error', note: '浏览器运行时错误' }
] as const

/** 趋势柱的最大值，用来算每根柱子的高度百分比。 */
const trendMax = computed(() => {
  const points = overview.value?.trend ?? []
  const values = points.flatMap((point) => [point.audit, point.login, point.runtime, point.error])
  return Math.max(1, ...values)
})

const trendRows = computed<TrendPoint[]>(() => overview.value?.trend ?? [])

function statOf(key: (typeof CARDS)[number]['key']) {
  return overview.value?.[key] ?? { total: 0, today: 0, todayIssues: 0 }
}

function barHeight(value: number): string {
  return `${Math.round((value / trendMax.value) * 100)}%`
}

function shortDay(day: string): string {
  return day.slice(5)
}

/** 只显示到分钟：可疑列表里日期不重要、时分秒才重要。 */
function shortTime(value: string): string {
  return value ? value.replace('T', ' ').slice(11, 16) : '—'
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    overview.value = await fetchLogOverview()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '日志概览加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
})

defineExpose({ load })
</script>

<template>
  <div class="overview">
    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading && !overview" class="hint">正在汇总四类日志…</p>

    <template v-else>
      <div class="cards">
        <button
          v-for="card in CARDS"
          :key="card.key"
          type="button"
          class="card"
          @click="emit('open', card.sub)"
        >
          <span class="card__label">{{ card.label }}</span>
          <strong class="card__total">{{ statOf(card.key).total }}</strong>
          <span class="card__today">
            今日 +{{ statOf(card.key).today }}
            <span v-if="statOf(card.key).todayIssues > 0" class="card__issue">
              异常 {{ statOf(card.key).todayIssues }}
            </span>
          </span>
          <span class="card__note">{{ card.note }}</span>
        </button>
      </div>

      <section class="block">
        <header class="block__head">
          <h3>近七天趋势</h3>
          <span class="legend">
            <i class="dot dot--audit" />操作 <i class="dot dot--login" />登录
            <i class="dot dot--runtime" />运行 <i class="dot dot--error" />错误
          </span>
        </header>

        <div v-if="trendRows.length === 0" class="hint">还没有可统计的日志。</div>
        <div v-else class="trend">
          <div v-for="point in trendRows" :key="point.day" class="trend__col">
            <div
              class="trend__bars"
              :title="`操作 ${point.audit}｜登录 ${point.login}｜运行 ${point.runtime}｜错误 ${point.error}`"
            >
              <i class="bar bar--audit" :style="{ height: barHeight(point.audit) }" />
              <i class="bar bar--login" :style="{ height: barHeight(point.login) }" />
              <i class="bar bar--runtime" :style="{ height: barHeight(point.runtime) }" />
              <i class="bar bar--error" :style="{ height: barHeight(point.error) }" />
            </div>
            <span class="trend__day">{{ shortDay(point.day) }}</span>
          </div>
        </div>
      </section>

      <section class="block">
        <header class="block__head">
          <h3>可疑登录来源</h3>
          <span class="legend">同一 IP 一小时内失败 ≥3 次即标记，规则是筛子不是风控</span>
        </header>

        <p v-if="(overview?.suspiciousIps?.length ?? 0) === 0" class="hint hint--tight">
          最近一小时没有达到阈值的来源，正常。
        </p>
        <ul v-else class="suspects">
          <li v-for="item in overview?.suspiciousIps" :key="item.clientIp">
            <code>{{ item.clientIp }}</code>
            <span class="suspects__count">{{ item.failureCount }} 次失败</span>
            <span class="suspects__time">{{ shortTime(item.lastTime) }}</span>
            <span class="suspects__who">{{ item.accounts || '未知账号' }}</span>
          </li>
        </ul>
        <button type="button" class="ghost" @click="emit('open', 'audit')">
          进安全审计看细节 →
        </button>
      </section>
    </template>
  </div>
</template>

<style scoped>
.overview {
  display: grid;
  gap: 18px;
}

.cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 12px;
}

.card {
  display: grid;
  gap: 6px;
  padding: 16px 18px;
  border: 1px solid #dbe3ef;
  border-radius: 10px;
  background: #fff;
  text-align: left;
  cursor: pointer;
}

.card:hover {
  border-color: #93c5fd;
  box-shadow: 0 4px 14px rgb(29 78 216 / 8%);
}

.card__label {
  color: #64748b;
  font-size: 12px;
}

.card__total {
  color: #0f172a;
  font-size: 26px;
  font-weight: 700;
  line-height: 1;
}

.card__today {
  color: #475569;
  font-size: 12px;
}

.card__issue {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  background: #fee2e2;
  color: #b91c1c;
}

.card__note {
  color: #94a3b8;
  font-size: 11px;
}

.block {
  display: grid;
  gap: 10px;
  padding: 14px 16px;
  border: 1px solid #e6ecf5;
  border-radius: 10px;
  background: #fff;
}

.block__head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}

.block__head h3 {
  margin: 0;
  color: #1e293b;
  font-size: 14px;
}

.legend {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #94a3b8;
  font-size: 12px;
}

.dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-left: 8px;
  border-radius: 50%;
}

.dot--audit,
.bar--audit {
  background: #6366f1;
}

.dot--login,
.bar--login {
  background: #0ea5e9;
}

.dot--runtime,
.bar--runtime {
  background: #10b981;
}

.dot--error,
.bar--error {
  background: #ef4444;
}

.trend {
  display: flex;
  align-items: end;
  gap: 10px;
  height: 140px;
  padding: 6px 2px 0;
}

.trend__col {
  display: grid;
  gap: 6px;
  flex: 1;
  justify-items: center;
}

.trend__bars {
  display: flex;
  align-items: end;
  justify-content: center;
  gap: 2px;
  width: 100%;
  height: 110px;
}

.bar {
  width: 6px;
  min-height: 2px;
  border-radius: 3px 3px 0 0;
}

.trend__day {
  color: #94a3b8;
  font-size: 11px;
}

.suspects {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 6px;
}

.suspects li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #fff7ed;
  font-size: 13px;
}

.suspects code {
  color: #b45309;
  font-family: Consolas, Monaco, monospace;
}

.suspects__count {
  color: #b91c1c;
  font-weight: 700;
}

.suspects__time,
.suspects__who {
  color: #78716c;
  font-size: 12px;
}

.hint {
  margin: 0;
  padding: 24px 16px;
  border: 1px dashed #cbd5e1;
  background: #f8fafc;
  color: #64748b;
  font-size: 13px;
  text-align: center;
}

.hint--tight {
  padding: 14px 16px;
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

.ghost {
  justify-self: start;
  padding: 8px 16px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #fff;
  color: #334155;
  font-size: 13px;
  cursor: pointer;
}
</style>
