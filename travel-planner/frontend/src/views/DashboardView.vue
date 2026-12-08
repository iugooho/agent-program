<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import type { CallbackDataParams } from 'echarts/types/dist/shared'
import { registerMap } from 'echarts/core'
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'

import {
  fetchAgentPerf,
  fetchMqStatus,
  fetchStatsOverview,
  fetchStatsTop,
  fetchStatsTrend,
  replayMqDeadLetters,
  triggerStatsAggregate,
  type StatsMqStatus,
  type StatsOverview,
  type StatsRankItem,
  type StatsStepPerf,
  type StatsTrendPoint
} from '@/api/stats'
import EChartsPanel from '@/components/EChartsPanel.vue'
import { createStatsRealtimeClient, type RealtimeFrame } from '@/realtime/statsRealtime'
import { useAuthStore } from '@/stores/auth'
import type { Client } from '@stomp/stompjs'

const overview = ref<StatsOverview | null>(null)
const trendPoints = ref<StatsTrendPoint[]>([])
const topCities = ref<StatsRankItem[]>([])
/** 有数据的全部城市：地图散点用，比榜单多得多，城市才能铺满。 */
const cityPointsAll = ref<StatsRankItem[]>([])
/** 地图最多点亮多少个城市，和后端 rank-limit 对齐。 */
const MAP_CITY_LIMIT = 60
/** 榜单面板显示几条。 */
const TOP_CITY_COUNT = 8
// 城市榜和地图默认看「近 7 天」：今日只有几十条，地图上会稀稀拉拉只亮几个点
const cityDays = ref<1 | 7>(7)
const exportDays = ref<1 | 7>(7)
const exportForms = ref<StatsRankItem[]>([])
const agentPerf = ref<StatsStepPerf[]>([])
const loading = ref(true)
const refreshing = ref(false)
const errorText = ref('')
const updatedAt = ref('')
const liveConnected = ref(false)
const mqStatus = ref<StatsMqStatus | null>(null)
const mapReady = ref(false)

let timer: ReturnType<typeof setInterval> | undefined
let mqTimer: ReturnType<typeof setInterval> | undefined
let socket: Client | null = null

/**
 * 演示模式：答辩投屏时不用手动点「今日 / 近 7 天」。
 *
 * <p>打开后每 8 秒把城市榜和导出分布的口径一起对调一次，两块图同步变，
 * 讲的时候正好一句“这是今日”，“切到近 7 天看一下累计”。</p>
 */
const demoMode = ref(false)
let demoTimer: ReturnType<typeof setInterval> | undefined

/** 链路节点状态：正常 / 提醒 / 故障 / 未启用。 */
type Tone = 'ok' | 'warn' | 'bad' | 'off'

/**
 * 城市坐标与省份：来自 /geo/city-point.json（由 scripts/build-city-point.mjs 生成）。
 *
 * 以前这里是约 110 个城市的手写坐标表，用户手输的生僻地名就会出现「榜单里有、地图上没点」。
 * 现在换成资源文件（667 个城市 + 5500 多个区县，每条都带省级归属），匹配顺序是：
 * 全名 → 去掉「市 / 地区 / 自治州」后缀 → 子串包含 → 省份兜底，四层都兜不住才进「未定位」清单。
 */
type CityGeoEntry = {
  lng: number
  lat: number
  province: string
  full?: string
  city?: string
}

type CityGeoIndex = {
  provinceCenters: Record<string, [number, number]>
  cities: Record<string, CityGeoEntry>
  areas: Record<string, CityGeoEntry>
}

/** 解析结果：坐标 + 所属省份 + 命中层级（城市 / 区县 / 省会位置的省份兜底）。 */
type ResolvedCity = {
  lng: number
  lat: number
  province: string
  level: 'city' | 'area' | 'province'
}

// 30 万字符的索引不要放进 ref：深层响应式会给每个键套 Proxy，2 秒一次的实时帧会明显卡。
const cityGeo = shallowRef<CityGeoIndex | null>(null)
const cityGeoFailed = ref(false)
/** 解析结果按城市名缓存，避免每帧都做几千次字符串匹配。 */
const cityResolveCache = new Map<string, ResolvedCity | null>()

const CITY_SUFFIX =
  /(特别行政区|维吾尔自治区|壮族自治区|回族自治区|自治区|自治州|地区|新区|林区|盟|市|县|区|旗)$/u

/** 去掉行政级别后缀：「哈尔滨市」→「哈尔滨」。 */
function normalizeCityName(raw: string): string {
  return raw.trim().replace(CITY_SUFFIX, '')
}

/** 省级全名 → 简称：「内蒙古自治区」→「内蒙古」，用于在用户输入里认出省份。 */
function provinceShortName(full: string): string {
  return normalizeCityName(full)
}

/**
 * 把一个榜单里的地名解析成地图坐标。
 *
 * @param rawName 榜单里的地名（可能是城市、区县，也可能是用户随手写的地名）
 * @returns 解析结果，完全认不出来时返回 null
 */
function resolveCity(rawName: string): ResolvedCity | null {
  const name = rawName?.trim()
  if (!name) {
    return null
  }
  if (cityResolveCache.has(name)) {
    return cityResolveCache.get(name) ?? null
  }
  const geo = cityGeo.value
  if (!geo) {
    // 资源还没加载好：不写缓存，等加载完再解析
    return null
  }
  const hit = (
    entry: CityGeoEntry | undefined,
    level: ResolvedCity['level']
  ): ResolvedCity | null =>
    entry ? { lng: entry.lng, lat: entry.lat, province: entry.province, level } : null

  // 1) 全名精确命中：城市优先，其次区县（「婺源县」「敦煌市」在城市表里没有，落在区县表）
  let resolved = hit(geo.cities[name], 'city') ?? hit(geo.areas[name], 'area')

  // 2) 去掉后缀再命中一次：「哈尔滨市」「甘孜藏族自治州」
  if (!resolved) {
    const short = normalizeCityName(name)
    resolved = hit(geo.cities[short], 'city') ?? hit(geo.areas[short], 'area')
  }

  // 3) 子串包含：用户写「稻城亚丁」「香格里拉市区」时，用最长的命中键收敛
  if (!resolved) {
    let bestCity = ''
    for (const key of Object.keys(geo.cities)) {
      if (key.length >= 2 && name.includes(key) && key.length > bestCity.length) {
        bestCity = key
      }
    }
    resolved = hit(geo.cities[bestCity], 'city')
  }
  if (!resolved) {
    let bestArea = ''
    for (const key of Object.keys(geo.areas)) {
      if (key.length >= 2 && name.includes(key) && key.length > bestArea.length) {
        bestArea = key
      }
    }
    resolved = hit(geo.areas[bestArea], 'area')
  }

  // 4) 省份兜底：认不出具体城市，但能认出省份（或地名里带省名）就点亮省会
  if (!resolved) {
    for (const [full, center] of Object.entries(geo.provinceCenters)) {
      const short = provinceShortName(full)
      if (full === name || short === name || (short.length >= 2 && name.includes(short))) {
        resolved = { lng: center[0], lat: center[1], province: full, level: 'province' }
        break
      }
    }
  }

  cityResolveCache.set(name, resolved)
  return resolved
}

/** 加载城市坐标资源；失败只影响地图打点，不影响其它面板。 */
async function ensureCityGeo() {
  if (cityGeo.value) {
    return
  }
  try {
    const response = await fetch('/geo/city-point.json')
    if (!response.ok) {
      throw new Error(`HTTP ${response.status}`)
    }
    cityGeo.value = (await response.json()) as CityGeoIndex
    cityResolveCache.clear()
    cityGeoFailed.value = false
  } catch {
    cityGeo.value = null
    cityGeoFailed.value = true
  }
}

/** 队列状态一句话：开着就报积压和消费者，关着就说直连落库。 */
const mqText = computed(() => {
  const value = mqStatus.value
  if (!value) {
    return ''
  }
  if (!value.enabled) {
    return '埋点直连落库'
  }
  const parts = [`待消费 ${value.ready}`, `消费者 ${value.consumers}`]
  if (value.deadLetterCount > 0) {
    parts.push(`死信 ${value.deadLetterCount}`)
  }
  return `埋点队列 · ${parts.join(' · ')}`
})

/** 胶囊外观：正常=青、有死信=琥珀、断了或熔断=红。 */
const mqTone = computed(() => {
  const value = mqStatus.value
  if (!value || !value.enabled) {
    return 'off'
  }
  if (!value.connected || value.breakerOpen) {
    return 'bad'
  }
  return value.deadLetterCount > 0 ? 'warn' : 'ok'
})

/** 悬停看明细，不用把三个数字都塞进胶囊。 */
const mqTitle = computed(() => {
  const value = mqStatus.value
  if (!value) {
    return ''
  }
  if (!value.enabled) {
    return '消息队列未开启，埋点直接写数据库'
  }
  return `投递 ${value.published} · 落库 ${value.consumed} · 兜底 ${value.fallbackToDb} · 失败 ${value.failed}`
})

const mqReplaying = ref(false)

/**
 * 落库率。
 *
 * <p>投递和落库都是「本次进程启动后」的计数：队列里可能还留着上个进程没消费完的消息，
 * 所以落库数有可能比投递数还大，这时候不显示百分比，免得出现「113%」这种数字。</p>
 */
const deliveryRatio = computed(() => {
  const value = mqStatus.value
  if (!value || value.published === 0) {
    return null
  }
  return Math.round((value.consumed / value.published) * 100)
})

const deliveryHint = computed(() => {
  const value = mqStatus.value
  if (!value) {
    return ''
  }
  const base = `投递 ${value.published} → 落库 ${value.consumed}`
  return value.consumed > value.published ? `${base}（含上次进程残留消息）` : base
})

/** 死信搬回主队列，数据库恢复后一键补数据。 */
async function replayDeadLetters() {
  if (mqReplaying.value) {
    return
  }
  mqReplaying.value = true
  try {
    await replayMqDeadLetters()
    await loadMqStatus()
  } catch {
    // 重放失败只是这次没搬动，状态胶囊下一轮会刷新，不弹窗打扰
  } finally {
    mqReplaying.value = false
  }
}

const successRateText = computed(() => {
  const value = overview.value
  if (!value) {
    return '--'
  }
  // 一次工具调用都没有时，分母是 0，后端算出来也是 0；直接显示 0.00% 会让人误读成「全部失败」
  return value.toolSuccessRate === 0 && value.degradedCnt === 0
    ? '--'
    : `${value.toolSuccessRate.toFixed(2)}%`
})

/** 10 个 KPI，全部来自 /overview 的真实字段。 */
const kpis = computed(() => {
  const value = overview.value
  // 「没有行程」时后端返回的规划平均耗时是 0，直接显示会把「没数据」和「耗时 0 毫秒」混为一谈
  const avgMsText =
    !value || value.tripCnt === 0 || value.avgGenerateMs === 0 ? '--' : value.avgGenerateMs
  return [
    {
      key: 'online',
      label: '当前在线',
      value: value?.onlineUsers ?? '--',
      sub: '2 分钟内有请求',
      tone: 'cyan'
    },
    {
      key: 'new',
      label: '新增用户',
      value: value?.newUserCnt ?? '--',
      sub: '按注册时间计入当天',
      tone: 'blue'
    },
    {
      key: 'session',
      label: '今日会话',
      value: value?.conversationCnt ?? '--',
      sub: '一次行程规划算一次会话',
      tone: 'violet'
    },
    {
      key: 'trip',
      label: '生成行程',
      value: value?.tripCnt ?? '--',
      sub: '规划成功落地的次数',
      tone: 'cyan'
    },
    {
      key: 'conv',
      label: '会话转化率',
      value: value && value.conversationCnt > 0 ? `${value.conversionRate.toFixed(2)}%` : '--',
      sub: '生成行程 ÷ 会话',
      tone: 'violet'
    },
    {
      key: 'export',
      label: '导出次数',
      value: value?.exportCnt ?? '--',
      sub: 'Markdown / TXT / PDF / 图片',
      tone: 'blue'
    },
    {
      key: 'login',
      label: '今日登录人数',
      value: value?.uv ?? '--',
      sub: '按登录事件去重计人',
      tone: 'blue'
    },
    {
      key: 'ms',
      label: '规划平均耗时',
      value: avgMsText,
      sub: '毫秒 / 次，无行程时为 --',
      tone: 'amber'
    },
    {
      key: 'rate',
      label: '工具成功率',
      value: successRateText.value,
      sub: `降级 ${value?.degradedCnt ?? '--'} 次`,
      tone: 'cyan'
    },
    {
      key: 'deg',
      label: '降级次数',
      value: value?.degradedCnt ?? '--',
      sub: '规则链路兜底',
      tone: 'amber'
    }
  ]
})

const router = useRouter()
const auth = useAuthStore()
/** 只有具备运行日志查看权限的管理员，KPI 卡才允许下钻。 */
const canViewRuntime = computed(() => auth.can('runtime.log.read'))
const RUNTIME_DRILL_KEYS = new Set(['deg', 'rate'])

/** 大屏 KPI 下钻到后台运行日志：降级卡默认只看 degraded，成功率卡看全部运行事件。 */
function openRuntimeLogs(key: string): void {
  if (!canViewRuntime.value || !RUNTIME_DRILL_KEYS.has(key)) {
    return
  }
  if (key === 'deg') {
    void router.push({ path: '/admin/console', query: { tab: 'runtime', status: 'degraded' } })
  } else {
    void router.push({ path: '/admin/console', query: { tab: 'runtime' } })
  }
}

const axisStyle = {
  axisLine: { lineStyle: { color: 'rgba(94, 231, 255, 0.26)' } },
  axisTick: { show: false },
  axisLabel: { color: '#82b4d8', fontSize: 11 },
  splitLine: { lineStyle: { color: 'rgba(94, 231, 255, 0.09)' } }
}

/** UV 统计口径切换日：这天起活跃用户按 LOGIN 事件去重，之前是「最后登录时间」。 */
const UV_SWITCH_LABEL = '11-23'

/** 转化率右轴上限：正常封顶 100%，历史行口径混用时可能超过 100%，别被削平。 */
const conversionAxisMax = computed(() => {
  const max = trendPoints.value.reduce(
    (peak, point) => (point.conversationCnt > 0 ? Math.max(peak, point.conversionRate) : peak),
    0
  )
  return Math.max(100, Math.ceil(max / 10) * 10)
})

/* ---------------------------------- 趋势 ---------------------------------- */

const trendOption = computed<EChartsOption>(() => ({
  tooltip: {
    trigger: 'axis',
    backgroundColor: 'rgba(6, 20, 40, 0.92)',
    borderColor: 'rgba(94, 231, 255, 0.4)',
    textStyle: { color: '#d8f2ff', fontSize: 12 }
  },
  legend: {
    data: ['行程（折线）', '登录人数（折线）', '会话（柱）', '转化率（右轴）'],
    textStyle: { color: '#8fc4e6', fontSize: 11 },
    itemWidth: 10,
    itemHeight: 6,
    top: 0,
    left: 0
  },
  grid: { left: 34, right: 36, top: 30, bottom: 22 },
  xAxis: {
    type: 'category',
    boundaryGap: true,
    data: trendPoints.value.map((point) => point.statDate.slice(5)),
    ...axisStyle
  },
  yAxis: [
    {
      type: 'value',
      name: '次数',
      nameTextStyle: { color: '#6f9ab8', fontSize: 10 },
      ...axisStyle
    },
    {
      type: 'value',
      name: '转化率',
      nameTextStyle: { color: '#6f9ab8', fontSize: 10 },
      axisLabel: { color: '#82b4d8', fontSize: 11, formatter: '{value}%' },
      splitLine: { show: false },
      min: 0,
      max: conversionAxisMax.value
    }
  ],
  series: [
    {
      name: '会话（柱）',
      type: 'bar',
      barWidth: 8,
      data: trendPoints.value.map((point) => point.conversationCnt),
      itemStyle: {
        color: {
          type: 'linear',
          x: 0,
          y: 0,
          x2: 0,
          y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(157, 123, 255, 0.85)' },
            { offset: 1, color: 'rgba(157, 123, 255, 0.18)' }
          ]
        },
        borderRadius: [3, 3, 0, 0]
      },
      z: 1
    },
    {
      name: '行程（折线）',
      type: 'line',
      smooth: true,
      symbol: 'circle',
      symbolSize: 5,
      data: trendPoints.value.map((point) => point.tripCnt),
      lineStyle: { width: 2, color: '#5ee7ff', shadowColor: 'rgba(94,231,255,.7)', shadowBlur: 10 },
      itemStyle: { color: '#5ee7ff' },
      areaStyle: {
        color: {
          type: 'linear',
          x: 0,
          y: 0,
          x2: 0,
          y2: 1,
          colorStops: [
            { offset: 0, color: 'rgba(94, 231, 255, 0.32)' },
            { offset: 1, color: 'rgba(94, 231, 255, 0)' }
          ]
        }
      },
      z: 3
    },
    {
      name: '登录人数（折线）',
      type: 'line',
      smooth: true,
      symbol: 'circle',
      symbolSize: 5,
      data: trendPoints.value.map((point) => point.uv),
      lineStyle: { width: 2, color: '#4d8dff' },
      itemStyle: { color: '#4d8dff' },
      z: 3
    },
    {
      name: '转化率（右轴）',
      type: 'line',
      yAxisIndex: 1,
      smooth: true,
      symbol: 'diamond',
      symbolSize: 4,
      data: trendPoints.value.map((point) =>
        point.conversationCnt > 0 ? point.conversionRate : null
      ),
      lineStyle: { width: 1.5, color: '#ffc861', type: 'dashed' },
      itemStyle: { color: '#ffc861' },
      // 集中口径的切换点标出来，避免被读成「用户突然掉光了」
      markLine: trendPoints.value.some((point) => point.statDate.slice(5) === UV_SWITCH_LABEL)
        ? {
            silent: true,
            symbol: 'none',
            lineStyle: { color: 'rgba(255, 200, 97, 0.4)', type: 'dashed', width: 1 },
            label: {
              formatter: 'UV 口径切换',
              color: '#ffc861',
              fontSize: 10,
              position: 'insideEndTop'
            },
            data: [{ xAxis: UV_SWITCH_LABEL }]
          }
        : undefined,
      // 没有会话的那天不连线，避免把「无数据」画成 0%
      connectNulls: false,
      z: 4
    }
  ]
}))

/* -------------------------------- 导出格式 -------------------------------- */

const exportOption = computed<EChartsOption>(() => {
  const items = exportForms.value
  const total = items.reduce((sum, item) => sum + item.value, 0)
  const palette = ['#5ee7ff', '#8b9dff', '#ffc861', '#9d7bff']

  if (total === 0) {
    return {
      series: [
        {
          type: 'pie',
          radius: ['54%', '70%'],
          center: ['32%', '52%'],
          silent: true,
          itemStyle: { color: 'rgba(94, 231, 255, .14)' },
          label: {
            show: true,
            position: 'center',
            formatter: `0\n${exportDays.value === 1 ? '今日导出' : '近 7 天导出'}`,
            color: '#e7f7ff',
            fontSize: 12,
            fontWeight: 600,
            lineHeight: 16
          },
          labelLine: { show: false },
          data: [{ name: '暂无', value: 1 }]
        }
      ],
      graphic: [
        {
          type: 'text',
          left: '58%',
          top: '52%',
          style: {
            text: '暂无导出记录\n生成行程后再导出',
            fill: '#6f9ab8',
            font: '11px Bahnschrift, sans-serif',
            lineHeight: 19,
            textAlign: 'left',
            textVerticalAlign: 'middle'
          }
        }
      ]
    }
  }

  return {
    tooltip: {
      trigger: 'item',
      backgroundColor: 'rgba(6, 20, 40, 0.92)',
      borderColor: 'rgba(94, 231, 255, 0.4)',
      textStyle: { color: '#d8f2ff', fontSize: 12 },
      formatter: '{b}<br/>{c} 次 · {d}%'
    },
    legend: {
      orient: 'vertical',
      right: 8,
      top: 'middle',
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 9,
      selectedMode: false,
      textStyle: { color: '#8fc4e6', fontSize: 11 },
      formatter: (name: string) => {
        const item = items.find((entry) => entry.name === name)
        const percent = item ? Math.round((item.value / total) * 100) : 0
        return `${name}  ${percent}%`
      }
    },
    series: [
      {
        type: 'pie',
        radius: ['54%', '70%'],
        center: ['32%', '52%'],
        avoidLabelOverlap: true,
        itemStyle: { borderColor: 'rgba(3, 9, 24, 0.9)', borderWidth: 2 },
        label: {
          show: true,
          position: 'center',
          formatter: `${total}\n${exportDays.value === 1 ? '今日导出' : '近 7 天导出'}`,
          color: '#e7f7ff',
          fontSize: 12,
          fontWeight: 600,
          lineHeight: 16
        },
        labelLine: { show: false },
        data: items.map((item, index) => ({
          name: item.name,
          value: item.value,
          itemStyle: { color: palette[index % palette.length] }
        }))
      }
    ],
    graphic: []
  }
})

/** 环形图标题下的一句话：各格式占比直接写出来，不用观众自己算。 */
const exportNoteText = computed(() => {
  const items = exportForms.value
  const total = items.reduce((sum, item) => sum + item.value, 0)
  if (total === 0) {
    return '这个区间还没有导出记录'
  }
  const parts = items.map((item) => `${item.name} ${Math.round((item.value / total) * 100)}%`)
  return `${exportDays.value === 1 ? '今日' : '近 7 天'} ${total} 次：${parts.join(' · ')}`
})

/* -------------------------------- 转化漏斗 -------------------------------- */

/** 漏斗三步：会话 → 行程 → 导出，另外单独标注会话转化率。 */
const funnelOption = computed<EChartsOption>(() => {
  const value = overview.value
  const conversations = value?.conversationCnt ?? 0
  const trips = value?.tripCnt ?? 0
  const exports = value?.exportCnt ?? 0
  const rate = conversations > 0 ? (trips / conversations) * 100 : 0

  if (conversations === 0) {
    // 会话为 0 但行程不为 0（历史数据没有会话埋点）时也走空态：不然漏斗会画出「0 会话 → 74 行程」的倒挂
    return {
      graphic: [
        {
          type: 'text',
          left: 'center',
          top: 'middle',
          silent: true,
          style: {
            text:
              trips > 0
                ? '这一天没有会话记录\n（会话埋点 11-23 才上线，历史行只有行程数）'
                : '今天还没有会话\n发起一次「智能规划」这里就会出现\n会话 → 行程 → 导出 的转化链路',
            fill: '#6d9cbd',
            font: '11px sans-serif',
            lineHeight: 18,
            textAlign: 'center'
          }
        }
      ]
    }
  }

  const steps = [
    { name: '会话', value: conversations, color: '#9d7bff' },
    { name: '生成行程', value: trips, color: '#5ee7ff' },
    { name: '导出', value: exports, color: '#ffc861' }
  ]

  return {
    tooltip: {
      trigger: 'item',
      backgroundColor: 'rgba(6, 20, 40, 0.92)',
      borderColor: 'rgba(94, 231, 255, 0.4)',
      textStyle: { color: '#d8f2ff', fontSize: 12 },
      formatter: (params: unknown) => {
        const point = params as { name?: string; value?: number }
        const num = Number(point.value ?? 0)
        const share = conversations > 0 ? ((num / conversations) * 100).toFixed(0) : '0'
        return `${point.name}<br/>${num} 次 · 占会话 ${share}%`
      }
    },
    graphic: [
      {
        type: 'text',
        right: 8,
        bottom: 2,
        silent: true,
        style: {
          text: `会话转化率 ${rate.toFixed(1)}%`,
          fill: '#8fc4e6',
          font: '11px sans-serif'
        }
      }
    ],
    series: [
      {
        type: 'funnel',
        left: 8,
        right: 8,
        top: 6,
        bottom: 20,
        minSize: '26%',
        maxSize: '92%',
        sort: 'none',
        gap: 6,
        label: {
          position: 'inside',
          color: '#031024',
          fontSize: 11,
          fontWeight: 600,
          formatter: (params: CallbackDataParams) => `${params.name}  ${Number(params.value ?? 0)}`
        },
        itemStyle: { borderWidth: 0, opacity: 0.92 },
        data: steps.map((step) => ({
          name: step.name,
          value: step.value,
          itemStyle: { color: step.color }
        }))
      }
    ]
  }
})

/** 漏斗图标题下的口径说明。 */
const funnelNoteText = computed(() => {
  const value = overview.value
  if (!value) {
    return '会话 → 行程 → 导出'
  }
  const rate = value.conversationCnt > 0 ? value.conversionRate.toFixed(2) : '--'
  return `今日 会话 ${value.conversationCnt} → 行程 ${value.tripCnt} → 导出 ${value.exportCnt}，转化率 ${rate}%`
})

/* ---------------------------------- 地图 ---------------------------------- */

type CityPin = { name: string; value: [number, number, number]; level: ResolvedCity['level'] }

/** 榜单里的地名 → 地图散点。解析不到坐标的进未定位清单，榜单里照样有。 */
const cityPoints = computed<CityPin[]>(() => {
  const points: CityPin[] = []
  for (const item of cityPointsAll.value) {
    const resolved = resolveCity(item.name)
    if (!resolved) {
      continue
    }
    points.push({
      // 只认得省份的（生僻地名兜底）在点上标出来源，避免答辩时被问「这个点为什么在省会」
      name:
        resolved.level === 'province'
          ? `${item.name}·${provinceShortName(resolved.province)}`
          : item.name,
      value: [resolved.lng, resolved.lat, item.value],
      level: resolved.level
    })
  }
  return points
})

/** 坐标资源里完全没有的地名：单独列出来，不假装画上了。 */
const cityUnresolved = computed(() =>
  cityPointsAll.value.filter((item) => resolveCity(item.name) === null)
)

/** 按省级归并的行程数：地图省份底色用，也让「城市点没画出来但省份知道」的量不丢。 */
const provinceAgg = computed(() => {
  const counts = new Map<string, number>()
  for (const item of cityPointsAll.value) {
    const resolved = resolveCity(item.name)
    if (!resolved) {
      continue
    }
    counts.set(resolved.province, (counts.get(resolved.province) ?? 0) + item.value)
  }
  return counts
})

/** 省份热度渐变：0 → 深底，最大值 → 高亮青，中间线性插值。 */
function provinceHeatColor(ratio: number): string {
  const from = [10, 34, 64]
  const to = [53, 200, 255]
  const mixed = from.map((value, index) => Math.round(value + (to[index] - value) * ratio))
  return `rgba(${mixed[0]}, ${mixed[1]}, ${mixed[2]}, ${0.35 + ratio * 0.5})`
}

/** geo.regions：给有行程的省份换底色，一眼看出「哪些省是热门」。 */
const provinceRegions = computed(() => {
  const counts = provinceAgg.value
  if (counts.size === 0) {
    return []
  }
  const max = Math.max(...counts.values())
  return [...counts.entries()].map(([name, count]) => ({
    name,
    itemStyle: { areaColor: provinceHeatColor(max === 0 ? 0 : count / max) }
  }))
})

/** 地图的可读性提示：短到能塞进标题行，明细留给地图右下角的小胶囊。 */
const mapCoverageText = computed(() => {
  const total = cityPointsAll.value.length
  if (total === 0) {
    return ''
  }
  const missing = cityUnresolved.value.length
  if (missing === 0) {
    return `${total} 个地名全部落点`
  }
  return `${total - missing} / ${total} 落点，${missing} 个未定位`
})

const cityTotal = computed(() => cityPointsAll.value.reduce((sum, item) => sum + item.value, 0))

/** 地图上只给排名靠前的城市标名字，其余城市只画点，否则几十个标签会糊成一片。 */
const labelCityNames = computed(
  () => new Set(cityPointsAll.value.slice(0, 10).map((item) => item.name))
)

const cityMapOption = computed<EChartsOption>(() => {
  if (!mapReady.value) {
    return {
      graphic: [
        {
          type: 'text',
          left: 'center',
          top: 'middle',
          style: { text: '地图加载中…', fill: '#7ea8c8', font: '12px sans-serif' }
        }
      ]
    }
  }
  return {
    graphic:
      cityPoints.value.length === 0
        ? [
            {
              type: 'text',
              left: 'center',
              top: '44%',
              silent: true,
              style: {
                text: '这个区间还没有生成过行程\n跑一次「智能规划」这里就会点亮城市',
                fill: '#6d9cbd',
                font: '12px sans-serif',
                lineHeight: 20,
                textAlign: 'center'
              }
            }
          ]
        : [],
    tooltip: {
      trigger: 'item',
      backgroundColor: 'rgba(6, 20, 40, 0.92)',
      borderColor: 'rgba(94, 231, 255, 0.4)',
      textStyle: { color: '#d8f2ff', fontSize: 12 },
      formatter: (params: unknown) => {
        const point = params as { name?: string; value?: number[] }
        return point.value ? `${point.name}<br/>行程 ${point.value[2]} 次` : `${point.name}`
      }
    },
    geo: {
      map: 'china',
      roam: false,
      silent: true,
      // 省份底色按省内行程数插值：城市点没画出来的量也能在省份上看出热度
      regions: provinceRegions.value,
      layoutCenter: ['50%', '52%'],
      // 不要超过 100%：地图按容器宽高换算尺寸，放大到 120% 会把右侧省份裁到画布外面
      layoutSize: '100%',
      itemStyle: {
        areaColor: {
          type: 'radial',
          x: 0.5,
          y: 0.5,
          r: 0.85,
          colorStops: [
            { offset: 0, color: '#123a63' },
            { offset: 1, color: '#06172f' }
          ]
        },
        borderColor: 'rgba(94, 231, 255, 0.55)',
        borderWidth: 1,
        shadowColor: 'rgba(46, 150, 255, 0.55)',
        shadowBlur: 22
      },
      emphasis: {
        itemStyle: { areaColor: '#1d5f9c' },
        label: { show: false }
      },
      label: { show: false }
    },
    series: [
      {
        type: 'effectScatter',
        coordinateSystem: 'geo',
        data: cityPoints.value,
        symbolSize: (raw: unknown) => {
          const value = raw as number[] | undefined
          const cnt = Number(value?.[2] ?? 0)
          return 9 + Math.min(cnt, 12) * 1.4
        },
        rippleEffect: { scale: 3.4, brushType: 'stroke', period: 4 },
        itemStyle: {
          color: '#5ee7ff',
          shadowColor: 'rgba(94, 231, 255, 0.9)',
          shadowBlur: 14
        },
        label: {
          show: true,
          position: 'right',
          distance: 6,
          formatter: (params: CallbackDataParams) =>
            labelCityNames.value.has(String(params.name)) ? String(params.name) : '',
          color: '#bfe9ff',
          fontSize: 11,
          backgroundColor: 'rgba(3, 12, 26, 0.72)',
          padding: [1, 4],
          borderRadius: 3
        },
        zlevel: 2
      }
    ]
  }
})

/* -------------------------------- 环节耗时 -------------------------------- */

/**
 * 横轴上限：取六项里最慢的那个再加 15% 余量。
 *
 * <p>不用 ECharts 的 max 回调——回调在部分版本里拿到的 extent 不是数据极值，
 * 会让横轴比实际大一个数量级，柱子全被压成一条短线。这里自己算一个确定的值。</p>
 */
const stepMax = computed(() => {
  const slowest = agentPerf.value.reduce((max, item) => Math.max(max, Number(item.avgMs) || 0), 0)
  return Math.max(0.2, Math.round(slowest * 1.15 * 100) / 100)
})

/** 环节耗时改成 DOM 进度条：亚毫秒级数据在 ECharts 里柱长会被压成一条线，条形图反而看不出差异。 */
const perfRows = computed(() =>
  agentPerf.value.map((item) => ({
    step: item.step,
    count: item.count,
    ms: Number(item.avgMs).toFixed(1),
    width: `${Math.max(6, Math.min(100, (Number(item.avgMs) / stepMax.value) * 100))}%`
  }))
)

/* -------------------------------- 链路拓扑 -------------------------------- */

const chainOption = computed<EChartsOption>(() => {
  const mq = mqStatus.value
  const queueOff = !mq || !mq.enabled
  const queueBad = !!mq && mq.enabled && (!mq.connected || mq.breakerOpen)
  const queueTone: Tone = queueOff ? 'off' : queueBad ? 'bad' : 'ok'

  const nodes: { name: string; tone: Tone }[] = [
    { name: '浏览器', tone: 'ok' },
    { name: '接口层', tone: 'ok' },
    { name: '埋点记录', tone: 'ok' },
    { name: '消息队列', tone: queueTone },
    { name: '消费者', tone: queueTone },
    { name: '落库', tone: 'ok' },
    { name: '聚合计算', tone: 'ok' },
    { name: '实时推送', tone: liveConnected.value ? 'ok' : 'warn' }
  ]

  const palette: Record<Tone, { fill: string; stroke: string }> = {
    ok: { fill: '#0f3f68', stroke: '#5ee7ff' },
    warn: { fill: '#4a3a12', stroke: '#ffc861' },
    bad: { fill: '#4a1c1c', stroke: '#ff7d7d' },
    off: { fill: '#1a2434', stroke: '#6b7c93' }
  }

  return {
    tooltip: {
      backgroundColor: 'rgba(6, 20, 40, 0.92)',
      borderColor: 'rgba(94, 231, 255, 0.4)',
      textStyle: { color: '#d8f2ff', fontSize: 12 }
    },
    series: [
      {
        type: 'graph',
        layout: 'circular',
        circular: { rotateLabel: false },
        center: ['50%', '54%'],
        roam: false,
        symbolSize: 22,
        label: {
          show: true,
          position: 'bottom',
          distance: 4,
          color: '#a8d4ee',
          fontSize: 9
        },
        lineStyle: {
          color: 'rgba(94, 231, 255, 0.42)',
          width: 1.2,
          curveness: 0.14
        },
        edgeSymbol: ['none', 'arrow'],
        edgeSymbolSize: 5,
        data: nodes.map((node) => ({
          name: node.name,
          itemStyle: {
            color: palette[node.tone].fill,
            borderColor: palette[node.tone].stroke,
            borderWidth: 1.4
          }
        })),
        // 一条闭环：埋点进队列、出队列落库、算完再推回浏览器
        links: [
          { source: '浏览器', target: '接口层' },
          { source: '接口层', target: '埋点记录' },
          { source: '埋点记录', target: '消息队列' },
          { source: '消息队列', target: '消费者' },
          { source: '消费者', target: '落库' },
          { source: '落库', target: '聚合计算' },
          { source: '聚合计算', target: '实时推送' },
          { source: '实时推送', target: '浏览器' }
        ]
      }
    ]
  }
})

/* ------------------------------- 页面取数 ------------------------------- */

const cityBarMax = computed(() =>
  Math.max(1, ...topCities.value.slice(0, 5).map((item) => item.value))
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
      fetchStatsTop('CITY', MAP_CITY_LIMIT, cityDays.value),
      fetchStatsTop('EXPORT_TYPE', 5, exportDays.value),
      fetchAgentPerf(8)
    ])
    overview.value = overviewData
    trendPoints.value = trendData.points
    // 一次拿到「有数据的全部城市」，地图把每个城市都点亮，榜单只显示前 8
    cityPointsAll.value = cityData
    topCities.value = cityData.slice(0, TOP_CITY_COUNT)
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

async function loadCityRank() {
  try {
    const all = await fetchStatsTop('CITY', MAP_CITY_LIMIT, cityDays.value)
    cityPointsAll.value = all
    topCities.value = all.slice(0, TOP_CITY_COUNT)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '榜单加载失败'
  }
}

// 切换「今日 / 近 7 天」只重取这一张图的数据，其他面板不动
watch(cityDays, () => {
  void loadCityRank()
})

async function loadExportRank() {
  try {
    exportForms.value = await fetchStatsTop('EXPORT_TYPE', 5, exportDays.value)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '导出分布加载失败'
  }
}

watch(exportDays, () => {
  void loadExportRank()
})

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
  // 只有「今日」视图才跟着实时帧走；「近 7 天」是累计值，推送帧里没有，不能覆盖。
  // 推送帧里的榜单是总览接口的 10 条，这里按面板标题截到 8 条，避免图和标题对不上。
  if (cityDays.value === 1) {
    cityPointsAll.value = day.topCities
    topCities.value = day.topCities.slice(0, TOP_CITY_COUNT)
  }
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

async function loadMqStatus() {
  try {
    mqStatus.value = await fetchMqStatus()
  } catch {
    // 队列状态只是辅助信息，读不到就不显示，不能因此让整块大屏报错
    mqStatus.value = null
  }
}

/** 加载国内地图；失败也不影响其它面板，只是地图那块显示空。 */
async function ensureChinaMap() {
  if (mapReady.value) {
    return
  }
  try {
    const response = await fetch('/geo/china.json')
    const geoJson = (await response.json()) as Parameters<typeof registerMap>[1]
    registerMap('china', geoJson)
    mapReady.value = true
  } catch {
    mapReady.value = false
  }
}

const tickerText = computed(() => {
  const value = overview.value
  if (!value) {
    return '正在连接统计服务…'
  }
  const parts = [
    `今日会话 ${value.conversationCnt} 次`,
    `生成行程 ${value.tripCnt} 次`,
    // 没有行程时后端给的是 0，这里不要显示「平均 0 毫秒」
    value.tripCnt === 0 ? '规划平均耗时 暂无数据' : `规划平均 ${value.avgGenerateMs} ms`,
    `导出 ${value.exportCnt} 次`
  ]
  const mq = mqStatus.value
  if (!mq) {
    parts.push('队列状态读取中')
  } else if (!mq.enabled) {
    parts.push('埋点直连落库（消息队列未启用）')
  } else {
    parts.push(
      `队列${mq.connected ? '在线' : '断开'} · 待消费 ${mq.ready} · 消费者 ${mq.consumers} · 已落库 ${mq.consumed} 条`
    )
  }
  parts.push(liveConnected.value ? 'WebSocket 推送中（2 秒一帧）' : '轮询兜底 10 秒')
  return parts.join('　·　')
})

const isFullscreen = ref(false)

async function toggleFullscreen() {
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen()
    } else {
      await document.documentElement.requestFullscreen()
    }
  } catch {
    // 浏览器拒绝全屏时不弹提示，按钮照旧可用
  }
  isFullscreen.value = document.fullscreenElement !== null
}

function syncFullscreen() {
  isFullscreen.value = document.fullscreenElement !== null
}

/** 演示模式开关：开就起一个 8 秒的定时器对调口径，关就停掉。 */
function toggleDemo() {
  demoMode.value = !demoMode.value
  if (demoMode.value) {
    demoTimer = setInterval(() => {
      cityDays.value = cityDays.value === 1 ? 7 : 1
      exportDays.value = exportDays.value === 1 ? 7 : 1
    }, 8000)
  } else if (demoTimer) {
    clearInterval(demoTimer)
    demoTimer = undefined
  }
}

onMounted(() => {
  void load()
  void loadMqStatus()
  void ensureChinaMap()
  void ensureCityGeo()
  document.addEventListener('fullscreenchange', syncFullscreen)
  mqTimer = setInterval(() => {
    void loadMqStatus()
  }, 15000)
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
  document.removeEventListener('fullscreenchange', syncFullscreen)
  if (timer) {
    clearInterval(timer)
  }
  if (mqTimer) {
    clearInterval(mqTimer)
  }
  if (demoTimer) {
    clearInterval(demoTimer)
  }
  void socket?.deactivate()
})
</script>

<template>
  <section class="screen">
    <div class="aurora" aria-hidden="true">
      <i class="aurora__glow aurora__glow--a" />
      <i class="aurora__glow aurora__glow--b" />
      <i class="aurora__grid" />
      <i class="aurora__sweep" />
    </div>

    <header class="bar">
      <div class="bar__left">
        <router-link class="bar__back" to="/">← 控制台</router-link>
        <span class="bar__chip">预聚合 + 实时埋点</span>
        <span class="bar__meta">统计日 {{ overview?.statDate ?? '--' }}</span>
      </div>

      <div class="bar__center">
        <h1 class="bar__title">行程智能体深度监控中心</h1>
        <p class="bar__sub">TRAVEL PLANNER · REALTIME OPS BOARD</p>
      </div>

      <div class="bar__right">
        <span v-if="mqText" class="chip" :class="`chip--${mqTone}`" :title="mqTitle">
          <i class="chip__dot" />
          <span class="chip__label">{{ mqText }}</span>
          <button
            v-if="mqStatus && mqStatus.deadLetterCount > 0"
            class="chip__act"
            type="button"
            :disabled="mqReplaying"
            @click="replayDeadLetters"
          >
            {{ mqReplaying ? '重放中' : `重放 ${mqStatus.deadLetterCount}` }}
          </button>
        </span>
        <span class="chip chip--live" :class="{ 'chip--live-on': liveConnected }">
          {{ liveConnected ? '实时推送中' : '轮询兜底' }}
        </span>
        <span v-if="updatedAt" class="bar__time">更新于 {{ updatedAt }}</span>
        <button class="btn" :class="{ 'btn--demo': demoMode }" type="button" @click="toggleDemo">
          {{ demoMode ? '停止轮播' : '演示模式' }}
        </button>
        <button class="btn" type="button" :disabled="refreshing" @click="aggregateToday">
          补算今天
        </button>
        <button class="btn" type="button" :disabled="refreshing" @click="load(true)">刷新</button>
        <button class="btn btn--ghost" type="button" @click="toggleFullscreen">
          {{ isFullscreen ? '退出全屏' : '全屏投放' }}
        </button>
      </div>
    </header>

    <div class="ticker">
      <span class="ticker__tag">实时动态</span>
      <span class="ticker__text">{{ tickerText }}</span>
    </div>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">数据源异常</span>
      <span class="alert__msg">{{ errorText }}</span>
      <span class="alert__hint">面板上没有变化的数字，可能还是上一次成功取到的值</span>
    </p>

    <div class="board">
      <!-- 左列：8 个 KPI + 趋势 + 导出格式 -->
      <div class="col col--left">
        <div class="kpi">
          <article
            v-for="item in kpis"
            :key="item.key"
            class="kpi__card"
            :class="[
              `kpi__card--${item.tone}`,
              { 'kpi__card--link': canViewRuntime && RUNTIME_DRILL_KEYS.has(item.key) }
            ]"
            :role="canViewRuntime && RUNTIME_DRILL_KEYS.has(item.key) ? 'button' : undefined"
            :tabindex="canViewRuntime && RUNTIME_DRILL_KEYS.has(item.key) ? 0 : undefined"
            :title="
              canViewRuntime && RUNTIME_DRILL_KEYS.has(item.key) ? '点击查看运行日志明细' : undefined
            "
            @click="openRuntimeLogs(item.key)"
            @keydown.enter="openRuntimeLogs(item.key)"
          >
            <p class="kpi__label">{{ item.label }}</p>
            <p class="kpi__value">{{ item.value }}</p>
            <p class="kpi__sub">{{ item.sub }}</p>
            <p
              v-if="canViewRuntime && RUNTIME_DRILL_KEYS.has(item.key)"
              class="kpi__more"
            >
              查看明细 →
            </p>
          </article>
        </div>

        <EChartsPanel
          title="近 7 天核心指标"
          note="折线/柱读左轴（次数），黄色虚线读右轴（转化率）"
          :option="trendOption"
        />

        <div class="shell">
          <EChartsPanel title="导出格式分布" :note="exportNoteText" :option="exportOption">
            <template #actions>
              <div class="seg">
                <button
                  class="seg__btn"
                  :class="{ 'seg__btn--on': exportDays === 1 }"
                  type="button"
                  @click="exportDays = 1"
                >
                  今日
                </button>
                <button
                  class="seg__btn"
                  :class="{ 'seg__btn--on': exportDays === 7 }"
                  type="button"
                  @click="exportDays = 7"
                >
                  近 7 天
                </button>
              </div>
            </template>
          </EChartsPanel>
        </div>
      </div>

      <!-- 中列：地图 + 环节耗时 -->
      <div class="col col--center">
        <div class="shell shell--map">
          <EChartsPanel title="热门目的地实时分布" :note="mapCoverageText" :option="cityMapOption">
            <template #actions>
              <div class="seg">
                <button
                  class="seg__btn"
                  :class="{ 'seg__btn--on': cityDays === 1 }"
                  type="button"
                  @click="cityDays = 1"
                >
                  今日
                </button>
                <button
                  class="seg__btn"
                  :class="{ 'seg__btn--on': cityDays === 7 }"
                  type="button"
                  @click="cityDays = 7"
                >
                  近 7 天
                </button>
              </div>
            </template>
          </EChartsPanel>

          <div class="map-stat">
            <p class="map-stat__num">{{ cityTotal }}</p>
            <p class="map-stat__unit">{{ cityPointsAll.length }} 个地名合计</p>
            <p class="map-stat__unit">{{ cityDays === 1 ? '今日' : '近 7 天' }} · 次行程</p>
          </div>

          <ul class="map-rank">
            <li v-for="(item, index) in topCities.slice(0, 5)" :key="item.name">
              <i class="map-rank__no">{{ index + 1 }}</i>
              <span class="map-rank__name">{{ item.name }}</span>
              <span class="map-rank__bar">
                <i :style="{ width: `${Math.round((item.value / cityBarMax) * 100)}%` }" />
              </span>
              <span class="map-rank__cnt">{{ item.value }}</span>
            </li>
          </ul>

          <p v-if="cityUnresolved.length > 0" class="map-note">
            未定位
            {{
              cityUnresolved
                .slice(0, 3)
                .map((item) => `${item.name} ${item.value} 次`)
                .join('、')
            }}
            <span v-if="cityUnresolved.length > 3">等 {{ cityUnresolved.length }} 个地名</span>
            · 已计入合计
          </p>
        </div>

        <div class="center-bottom">
          <section class="chart-panel">
            <header class="chart-panel__head">
              <h2 class="chart-panel__title">智能体环节平均耗时</h2>
              <span class="perf__note">本地规则计算 · 亚毫秒级，按实际耗时等比缩放</span>
            </header>
            <div class="perf">
              <p v-if="perfRows.length === 0" class="perf__empty">今天还没有跑到过任何环节</p>
              <div v-for="item in perfRows" :key="item.step" class="perf__row">
                <span class="perf__name">{{ item.step }}</span>
                <span class="perf__bar"><i :style="{ width: item.width }" /></span>
                <span class="perf__val">{{ item.ms }} ms</span>
                <span class="perf__cnt">{{ item.count }} 次</span>
              </div>
            </div>
          </section>

          <EChartsPanel title="会话转化漏斗" :note="funnelNoteText" :option="funnelOption" />
        </div>
      </div>

      <!-- 右列：中间件运维 + 队列拆控 + 链路拓扑 -->
      <div class="col col--right">
        <section class="pane">
          <header class="pane__head">
            <h2 class="pane__title">中间件运行面板</h2>
            <span class="pane__badge">{{ mqStatus?.enabled ? 'MQ 已启用' : '未启用队列' }}</span>
          </header>
          <div class="stat4">
            <div class="stat4__cell">
              <p class="stat4__label">投递总量</p>
              <p class="stat4__value">{{ mqStatus?.published ?? '--' }}</p>
            </div>
            <div class="stat4__cell">
              <p class="stat4__label">落库总量</p>
              <p class="stat4__value">{{ mqStatus?.consumed ?? '--' }}</p>
            </div>
            <div class="stat4__cell">
              <p class="stat4__label">兜底写库</p>
              <p class="stat4__value">{{ mqStatus?.fallbackToDb ?? '--' }}</p>
            </div>
            <div
              class="stat4__cell"
              :class="{ 'stat4__cell--warn': (mqStatus?.deadLetterCount ?? 0) > 0 }"
            >
              <p class="stat4__label">死信积压</p>
              <p class="stat4__value">{{ mqStatus?.deadLetterCount ?? '--' }}</p>
            </div>
          </div>
          <div class="meters">
            <span>失败 {{ mqStatus?.failed ?? 0 }}</span>
            <span>丢弃 {{ mqStatus?.dropped ?? 0 }}</span>
            <span>消费者 {{ mqStatus?.consumers ?? 0 }}</span>
            <span>连接 {{ mqStatus?.connected ? '正常' : '断开' }}</span>
          </div>
        </section>

        <section class="pane">
          <header class="pane__head">
            <h2 class="pane__title">埋点队列拆控</h2>
            <span class="pane__badge pane__badge--tiny">{{
              mqStatus?.queue ?? 'stats.events.queue'
            }}</span>
          </header>
          <div class="queue">
            <div class="queue__row">
              <span class="queue__k">主队列</span>
              <span class="queue__v">{{ mqStatus?.queue ?? '--' }}</span>
              <span
                class="queue__s"
                :class="mqTone === 'ok' ? 'is-ok' : mqTone === 'bad' ? 'is-bad' : 'is-off'"
              >
                {{ mqTone === 'ok' ? '在线' : mqTone === 'bad' ? '异常' : '未启用' }}
              </span>
            </div>
            <div class="queue__row">
              <span class="queue__k">死信队列</span>
              <span class="queue__v">{{ mqStatus?.deadLetterQueue ?? '--' }}</span>
              <span
                class="queue__s"
                :class="(mqStatus?.deadLetterCount ?? 0) > 0 ? 'is-warn' : 'is-off'"
              >
                {{
                  (mqStatus?.deadLetterCount ?? 0) > 0 ? `${mqStatus?.deadLetterCount} 条` : '空'
                }}
              </span>
            </div>
            <div class="queue__row">
              <span class="queue__k">待消费</span>
              <span class="queue__v">{{ mqStatus?.ready ?? '--' }}</span>
              <span class="queue__s is-off">ready</span>
            </div>
            <div class="queue__row">
              <span class="queue__k">消费者</span>
              <span class="queue__v">{{ mqStatus?.consumers ?? '--' }}</span>
              <span class="queue__s is-off">batch / 20</span>
            </div>
          </div>
          <div class="ratio">
            <div class="ratio__head">
              <span>落库率</span>
              <span>{{
                deliveryRatio === null ? '--' : deliveryRatio > 100 ? '—' : `${deliveryRatio}%`
              }}</span>
            </div>
            <div class="ratio__track">
              <i
                class="ratio__fill"
                :style="{ width: `${deliveryRatio === null ? 0 : Math.min(100, deliveryRatio)}%` }"
              />
            </div>
            <p class="ratio__hint">{{ deliveryHint }}</p>
          </div>
        </section>

        <EChartsPanel title="埋点处理链路" :option="chainOption" />
      </div>
    </div>

    <footer class="foot">
      口径说明：实时帧 2 秒一次经 WebSocket 推送到 /topic/stats/realtime（秒级），KPI 汇总走
      /overview 的 10 秒快照缓存（与实时帧最大差 10 秒，不是严格实时）；历史日期读 stats_daily
      预聚合表； 活跃用户按 LOGIN 事件去重统计，11-23 之前的历史日期仍是「最后登录时间」旧口径；
      埋点经 RabbitMQ 批量消费，失败退化为同步落库。
    </footer>

    <p v-if="loading" class="loading">正在加载统计数据…</p>
  </section>
</template>

<style scoped>
.screen {
  position: relative;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  min-height: 100vh;
  padding: 10px 16px 12px;
  background:
    radial-gradient(120% 70% at 50% -8%, rgba(26, 92, 172, 0.5), transparent 62%),
    radial-gradient(80% 55% at 6% 100%, rgba(24, 60, 150, 0.32), transparent 60%),
    radial-gradient(70% 50% at 96% 90%, rgba(24, 70, 150, 0.22), transparent 60%),
    linear-gradient(180deg, #030816 0%, #04122a 46%, #020712 100%);
  color: #cfe3ff;
  font-family: Bahnschrift, 'HarmonyOS Sans SC', 'Microsoft YaHei', system-ui, sans-serif;
}

.aurora {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}

.aurora__glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(60px);
}

.aurora__glow--a {
  top: -120px;
  left: 30%;
  width: 620px;
  height: 320px;
  background: rgba(46, 140, 255, 0.24);
  animation: breathe 9s ease-in-out infinite;
}

.aurora__glow--b {
  right: 6%;
  bottom: -140px;
  width: 520px;
  height: 300px;
  background: rgba(94, 231, 255, 0.14);
  animation: breathe 11s ease-in-out infinite reverse;
}

.aurora__grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(94, 231, 255, 0.055) 1px, transparent 1px),
    linear-gradient(90deg, rgba(94, 231, 255, 0.055) 1px, transparent 1px);
  background-size: 46px 46px;
  -webkit-mask-image: radial-gradient(72% 62% at 50% 42%, #000 28%, transparent 86%);
  mask-image: radial-gradient(72% 62% at 50% 42%, #000 28%, transparent 86%);
}

.aurora__sweep {
  position: absolute;
  top: -40%;
  left: 0;
  right: 0;
  height: 38%;
  background: linear-gradient(180deg, transparent, rgba(94, 231, 255, 0.06), transparent);
  animation: sweep 10s linear infinite;
}

@keyframes sweep {
  0% {
    transform: translateY(-30%);
  }

  100% {
    transform: translateY(360%);
  }
}

@keyframes breathe {
  0%,
  100% {
    opacity: 0.55;
  }

  50% {
    opacity: 1;
  }
}

/* ------------------------------- 顶部标题栏 ------------------------------- */

.bar {
  position: relative;
  z-index: 2;
  display: grid;
  flex: none;
  grid-template-columns: 1fr auto 1fr;
  gap: 12px;
  align-items: center;
  padding: 4px 2px 10px;
}

.bar::after {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(94, 231, 255, 0.55), transparent);
  content: '';
}

.bar__left {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

/* 大屏要投屏，顶部导航是隐藏的，这里留一个唯一的回退入口 */
.bar__back {
  padding: 3px 10px;
  border: 1px solid rgba(94, 231, 255, 0.22);
  border-radius: 999px;
  color: #6094b8;
  font-size: 11px;
  text-decoration: none;
  transition:
    color 0.2s ease,
    border-color 0.2s ease,
    box-shadow 0.2s ease;
}

.bar__back:hover {
  border-color: rgba(94, 231, 255, 0.75);
  color: #e6f7ff;
  box-shadow: 0 0 14px rgba(94, 231, 255, 0.35);
}

.bar__chip {
  padding: 2px 10px;
  border: 1px solid rgba(94, 231, 255, 0.4);
  background: rgba(20, 66, 118, 0.5);
  color: #9fdcff;
  font-size: 11px;
  letter-spacing: 0.08em;
}

.bar__meta {
  color: #6d92b3;
  font-size: 11px;
}

.bar__center {
  text-align: center;
}

.bar__title {
  margin: 0;
  background: linear-gradient(180deg, #ffffff 12%, #8ee2ff 88%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  font-size: 25px;
  font-weight: 600;
  letter-spacing: 0.22em;
  text-shadow: 0 0 26px rgba(94, 231, 255, 0.45);
}

.bar__sub {
  margin: 2px 0 0;
  color: #5f8fae;
  font-size: 10px;
  letter-spacing: 0.3em;
}

.bar__right {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  justify-content: flex-end;
}

.bar__time {
  color: #6d92b3;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

.chip {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  padding: 4px 10px;
  border: 1px solid rgba(94, 231, 255, 0.26);
  background: rgba(10, 30, 58, 0.6);
  color: #8fb8d6;
  font-size: 11px;
  transition:
    border-color 0.25s ease,
    color 0.25s ease,
    box-shadow 0.25s ease;
}

.chip__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #6b7c93;
  transition: background 0.25s ease;
}

.chip--ok {
  border-color: rgba(94, 231, 255, 0.6);
  background: rgba(30, 96, 150, 0.35);
  color: #d6f2ff;
}

.chip--ok .chip__dot {
  background: #5ee7ff;
  box-shadow: 0 0 8px rgba(94, 231, 255, 0.9);
  animation: pulse 2.4s ease-in-out infinite;
}

@keyframes pulse {
  0%,
  100% {
    box-shadow: 0 0 4px rgba(94, 231, 255, 0.6);
    opacity: 0.8;
  }

  50% {
    box-shadow: 0 0 12px rgba(94, 231, 255, 1);
    opacity: 1;
  }
}

.chip--warn {
  border-color: rgba(255, 200, 97, 0.55);
  color: #ffe1a8;
}

.chip--warn .chip__dot {
  background: #ffc861;
  box-shadow: 0 0 8px rgba(255, 200, 97, 0.8);
}

.chip--bad {
  border-color: rgba(255, 125, 125, 0.6);
  color: #ffd0d0;
}

.chip--bad .chip__dot {
  background: #ff7d7d;
  box-shadow: 0 0 8px rgba(255, 125, 125, 0.8);
}

.chip__act {
  padding: 1px 7px;
  border: 1px solid rgba(255, 200, 97, 0.6);
  background: rgba(255, 200, 97, 0.14);
  color: #ffe1a8;
  font-size: 10px;
  cursor: pointer;
  transition: background 0.2s ease;
}

.chip__act:hover:not(:disabled) {
  background: rgba(255, 200, 97, 0.3);
}

.chip__act:disabled {
  cursor: progress;
  opacity: 0.6;
}

.chip--live-on {
  border-color: rgba(94, 231, 255, 0.55);
  color: #c8f4ff;
}

.chip--live-on::before {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #5ee7ff;
  box-shadow: 0 0 8px rgba(94, 231, 255, 0.9);
  content: '';
}

.btn {
  padding: 5px 13px;
  border: 1px solid rgba(77, 141, 255, 0.55);
  background: linear-gradient(180deg, rgba(45, 105, 200, 0.5), rgba(18, 48, 96, 0.6));
  color: #d5e9ff;
  font-size: 11px;
  letter-spacing: 0.06em;
  cursor: pointer;
  transition:
    background 0.2s ease,
    box-shadow 0.2s ease;
}

.btn:hover:not(:disabled) {
  box-shadow: 0 0 14px rgba(94, 231, 255, 0.4);
}

.btn:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.btn--ghost {
  border-color: rgba(94, 231, 255, 0.35);
  background: rgba(10, 30, 58, 0.5);
}

.btn--demo {
  border-color: rgba(94, 231, 255, 0.85);
  background: linear-gradient(180deg, rgba(46, 160, 190, 0.55), rgba(16, 70, 96, 0.7));
  color: #d6fbff;
  box-shadow: 0 0 16px rgba(94, 231, 255, 0.45);
}

/* --------------------------------- 动态条 --------------------------------- */

.ticker {
  position: relative;
  z-index: 2;
  display: flex;
  flex: none;
  gap: 10px;
  align-items: center;
  margin: 8px 0 10px;
  padding: 5px 12px;
  border: 1px solid rgba(94, 231, 255, 0.16);
  background: linear-gradient(90deg, rgba(20, 60, 110, 0.45), rgba(6, 18, 36, 0.15));
  font-size: 11px;
}

.ticker__tag {
  flex: none;
  padding: 1px 8px;
  border: 1px solid rgba(255, 200, 97, 0.45);
  color: #ffc861;
  font-size: 10px;
  letter-spacing: 0.12em;
}

.ticker__text {
  overflow: hidden;
  color: #86b3d4;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.alert {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin: 0 0 8px;
  padding: 6px 12px;
  border: 1px solid rgba(255, 125, 125, 0.45);
  background: rgba(255, 125, 125, 0.12);
  color: #ffd0d0;
  font-size: 12px;
}

.alert__tag {
  padding: 1px 7px;
  border: 1px solid rgba(255, 125, 125, 0.6);
  color: #ffb4b4;
  font-size: 10px;
  letter-spacing: 0.08em;
}

.alert__hint {
  color: rgba(255, 190, 190, 0.72);
  font-size: 11px;
}

/* --------------------------------- 三列布局 -------------------------------- */

.board {
  position: relative;
  z-index: 2;
  display: grid;
  flex: 1 1 auto;
  grid-template-columns: 372px minmax(0, 1fr) 366px;
  gap: 12px;
  min-height: 756px;
}

.col {
  display: grid;
  gap: 12px;
  min-height: 0;
}

.col--left {
  grid-template-rows: 392px minmax(132px, 1fr) 208px;
}

.col--center {
  grid-template-rows: minmax(0, 1fr) 208px;
}

/* 中列底部一行两块：左边环节耗时（DOM 条形），右边转化漏斗（ECharts） */
.center-bottom {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 12px;
  min-height: 0;
}

.col--right {
  grid-template-rows: 172px minmax(0, 1fr) 232px;
}

.shell {
  position: relative;
  display: flex;
  min-height: 0;
}

.shell :deep(.chart-panel) {
  flex: 1 1 auto;
  width: 100%;
  height: 100%;
}

/* ---------------------------------- KPI ---------------------------------- */

.kpi {
  display: grid;
  /* 10 张卡：2 列 5 行，行高由父容器 392px 均分 */
  grid-template-rows: repeat(5, minmax(0, 1fr));
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.kpi__card {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 7px 11px;
  border: 1px solid rgba(94, 231, 255, 0.22);
  background: linear-gradient(150deg, rgba(22, 66, 120, 0.5), rgba(4, 14, 30, 0.78));
  clip-path: polygon(
    0 0,
    calc(100% - 12px) 0,
    100% 12px,
    100% 100%,
    12px 100%,
    0 calc(100% - 12px)
  );
}

.kpi__card::before {
  position: absolute;
  top: 0;
  right: 0;
  left: 0;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(94, 231, 255, 0.85), transparent);
  content: '';
}

.kpi__label {
  margin: 0;
  color: #7fb3dd;
  font-size: 11px;
  letter-spacing: 0.06em;
  line-height: 1.3;
}

.kpi__value {
  margin: 1px 0 0;
  color: #eaf8ff;
  font-size: 21px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 1.1;
  text-shadow: 0 0 16px rgba(94, 231, 255, 0.55);
}

.kpi__sub {
  overflow: hidden;
  margin: 2px 0 0;
  color: #5f88ad;
  font-size: 10px;
  line-height: 1.25;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.kpi__card--link {
  cursor: pointer;
  transition: border-color 0.15s ease, transform 0.15s ease;
}

.kpi__card--link:hover,
.kpi__card--link:focus-visible {
  border-color: rgba(94, 231, 255, 0.75);
  outline: none;
  transform: translateY(-1px);
}

.kpi__more {
  position: absolute;
  top: 6px;
  right: 12px;
  margin: 0;
  color: #5ee7ff;
  font-size: 10px;
  opacity: 0;
  transition: opacity 0.15s ease;
}

.kpi__card--link:hover .kpi__more,
.kpi__card--link:focus-visible .kpi__more {
  opacity: 1;
}

.kpi__card--blue .kpi__value {
  color: #cfe1ff;
  text-shadow: 0 0 16px rgba(77, 141, 255, 0.6);
}

.kpi__card--violet .kpi__value {
  color: #ded4ff;
  text-shadow: 0 0 16px rgba(157, 123, 255, 0.55);
}

.kpi__card--amber .kpi__value {
  color: #ffe6b0;
  text-shadow: 0 0 16px rgba(255, 200, 97, 0.5);
}

/* --------------------------------- 地图浮层 -------------------------------- */

.shell--map {
  position: relative;
}

/* 地图画布给个下限：面板里叠了统计块和榜单，一旦布局算歪，画布被压成 0 高，
   ECharts 就不会画任何东西，只剩背景网格，看起来像「地图坏了」 */
.shell--map :deep(.chart-panel__canvas) {
  min-height: 260px;
}

.map-stat {
  position: absolute;
  top: 44px;
  right: 16px;
  padding: 6px 12px;
  border: 1px solid rgba(94, 231, 255, 0.28);
  background: rgba(6, 22, 44, 0.72);
  text-align: right;
}

.map-stat__num {
  margin: 0;
  color: #eaf8ff;
  font-size: 24px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  line-height: 1.05;
  text-shadow: 0 0 18px rgba(94, 231, 255, 0.6);
}

.map-stat__unit {
  margin: 2px 0 0;
  color: #6d9cbd;
  font-size: 10px;
}

.map-rank {
  position: absolute;
  bottom: 14px;
  left: 16px;
  width: 170px;
  margin: 0;
  padding: 6px 8px;
  border: 1px solid rgba(94, 231, 255, 0.2);
  background: rgba(6, 22, 44, 0.7);
  list-style: none;
}

.map-rank li {
  display: flex;
  gap: 6px;
  align-items: center;
  padding: 2px 0;
  font-size: 11px;
}

.map-rank__no {
  flex: none;
  width: 14px;
  color: #5ee7ff;
  font-style: normal;
  font-size: 10px;
}

.map-rank__name {
  flex: none;
  width: 44px;
  overflow: hidden;
  color: #cfe3ff;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.map-rank__bar {
  position: relative;
  flex: 1;
  height: 3px;
  background: rgba(94, 231, 255, 0.15);
}

.map-rank__bar i {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  background: linear-gradient(90deg, #2f7bff, #5ee7ff);
  box-shadow: 0 0 8px rgba(94, 231, 255, 0.7);
}

.map-rank__cnt {
  flex: none;
  width: 20px;
  color: #9fd6ff;
  font-variant-numeric: tabular-nums;
  text-align: right;
}

/* 地图右下角的「未定位地名」胶囊。
   注意必须 absolute：.shell 是 flex 行容器，这行说明一旦参与布局就会把地图画布挤成 0 宽，
   地图直接消失只剩背景网格（之前就是这个坑）。 */
.map-note {
  position: absolute;
  right: 16px;
  bottom: 14px;
  max-width: 58%;
  margin: 0;
  padding: 4px 10px;
  overflow: hidden;
  border: 1px solid rgba(255, 200, 97, 0.35);
  border-radius: 3px;
  background: rgba(6, 22, 44, 0.78);
  font-size: 11px;
  line-height: 1.3;
  color: #ffc861;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ------------------------------ 环节耗时进度条 ------------------------------ */

.perf {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 7px;
  justify-content: center;
  min-height: 0;
  padding: 0 2px 2px;
}

.perf__note {
  flex: none;
  color: #5f8fae;
  font-size: 10px;
  letter-spacing: 0.02em;
}

.perf__empty {
  margin: 0;
  color: #6d92b3;
  font-size: 11px;
}

.perf__row {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr) 74px 44px;
  gap: 10px;
  align-items: center;
}

.perf__name {
  overflow: hidden;
  color: #a8d4ee;
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.perf__bar {
  position: relative;
  height: 7px;
  border-radius: 999px;
  background: rgba(94, 231, 255, 0.12);
  box-shadow: inset 0 0 0 1px rgba(94, 231, 255, 0.12);
}

.perf__bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #2f7bff, #5ee7ff);
  box-shadow: 0 0 10px rgba(94, 231, 255, 0.55);
  transition: width 0.6s ease;
}

.perf__val {
  color: #d8f2ff;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.perf__cnt {
  color: #6d92b3;
  font-size: 10px;
  font-variant-numeric: tabular-nums;
  text-align: right;
  white-space: nowrap;
}

/* ------------------------------- 右侧运维面板 ------------------------------ */

.pane {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 0 0 8px;
  border: 1px solid rgba(94, 231, 255, 0.24);
  background: linear-gradient(180deg, rgba(15, 48, 88, 0.68), rgba(5, 16, 34, 0.9));
  box-shadow:
    inset 0 0 26px rgba(28, 110, 190, 0.24),
    0 10px 30px rgba(0, 0, 0, 0.4);
}

.pane__head {
  display: flex;
  flex: none;
  gap: 8px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  padding: 7px 10px;
  border-bottom: 1px solid rgba(94, 231, 255, 0.16);
  background: linear-gradient(90deg, rgba(30, 110, 190, 0.34), rgba(10, 30, 60, 0.04) 72%);
}

.pane__title {
  margin: 0;
  color: #c8ecff;
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0.12em;
  text-shadow: 0 0 12px rgba(94, 231, 255, 0.45);
}

.pane__badge {
  padding: 1px 8px;
  border: 1px solid rgba(94, 231, 255, 0.3);
  color: #8fc4e6;
  font-size: 10px;
}

.pane__badge--tiny {
  overflow: hidden;
  max-width: 170px;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.stat4 {
  display: grid;
  flex: none;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
  padding: 0 8px;
}

.stat4__cell {
  padding: 6px 6px 5px;
  border: 1px solid rgba(94, 231, 255, 0.16);
  background: rgba(8, 26, 50, 0.6);
  text-align: center;
}

.stat4__cell--warn {
  border-color: rgba(255, 125, 125, 0.5);
  background: rgba(80, 24, 24, 0.45);
}

.stat4__label {
  margin: 0;
  color: #6d9cbd;
  font-size: 10px;
}

.stat4__value {
  margin: 2px 0 0;
  color: #eaf8ff;
  font-size: 17px;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  text-shadow: 0 0 14px rgba(94, 231, 255, 0.5);
}

.meters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding: 7px 10px 0;
  color: #5f88ad;
  font-size: 10px;
}

.queue {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  min-height: 0;
  padding: 0 10px;
  overflow: hidden;
}

.queue__row {
  display: flex;
  gap: 6px;
  align-items: center;
  padding: 5px 8px;
  border-left: 2px solid rgba(94, 231, 255, 0.4);
  background: rgba(8, 26, 50, 0.5);
  font-size: 10px;
}

.queue__k {
  flex: none;
  width: 46px;
  color: #6d9cbd;
}

.queue__v {
  flex: 1;
  overflow: hidden;
  color: #bfe0f7;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.queue__s {
  flex: none;
  color: #6b7c93;
}

.is-ok {
  color: #5ee7ff;
}

.is-warn {
  color: #ffc861;
}

.is-bad {
  color: #ff7d7d;
}

.is-off {
  color: #6b7c93;
}

.ratio {
  flex: none;
  padding: 8px 10px 0;
}

.ratio__head {
  display: flex;
  justify-content: space-between;
  color: #8fc4e6;
  font-size: 10px;
}

.ratio__track {
  position: relative;
  height: 4px;
  margin-top: 4px;
  background: rgba(94, 231, 255, 0.14);
}

.ratio__fill {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  background: linear-gradient(90deg, #2f7bff, #5ee7ff);
  box-shadow: 0 0 10px rgba(94, 231, 255, 0.8);
  transition: width 0.4s ease;
}

.ratio__hint {
  margin: 4px 0 0;
  color: #5f88ad;
  font-size: 10px;
}

/* --------------------------------- 页脚 --------------------------------- */

.foot {
  position: relative;
  z-index: 2;
  flex: none;
  margin: 8px 0 0;
  color: #4f7291;
  font-size: 10px;
  line-height: 1.5;
}

.loading {
  position: absolute;
  top: 50%;
  left: 50%;
  z-index: 3;
  padding: 8px 16px;
  border: 1px solid rgba(94, 231, 255, 0.35);
  background: rgba(6, 22, 44, 0.9);
  color: #9fdcff;
  font-size: 12px;
  transform: translate(-50%, -50%);
}

/* ------------------------------ 分段按钮 / 面板皮肤 ----------------------------- */

.seg {
  display: inline-flex;
  padding: 1px;
  border: 1px solid rgba(94, 231, 255, 0.26);
  background: rgba(6, 20, 40, 0.7);
}

.seg__btn {
  padding: 2px 9px;
  border: none;
  background: transparent;
  color: #7fa8c8;
  font-size: 10px;
  cursor: pointer;
  transition:
    color 0.18s ease,
    background 0.18s ease;
}

.seg__btn:hover {
  color: #d5efff;
}

.seg__btn--on {
  background: linear-gradient(135deg, #2f7bff, #5ee7ff);
  color: #04121f;
  font-weight: 600;
}

:deep(.chart-panel) {
  position: relative;
  overflow: hidden;
  padding: 0;
  border: 1px solid rgba(94, 231, 255, 0.26);
  border-radius: 2px;
  background: linear-gradient(180deg, rgba(15, 48, 88, 0.72) 0%, rgba(4, 14, 30, 0.92) 100%);
  box-shadow:
    inset 0 0 26px rgba(28, 110, 190, 0.28),
    0 10px 30px rgba(0, 0, 0, 0.45);
}

:deep(.chart-panel)::before {
  position: absolute;
  z-index: 3;
  inset: 0;
  background:
    linear-gradient(90deg, #5ee7ff, transparent) left top / 24px 1px,
    linear-gradient(180deg, #5ee7ff, transparent) left top / 1px 24px,
    linear-gradient(270deg, #5ee7ff, transparent) right top / 24px 1px,
    linear-gradient(180deg, #5ee7ff, transparent) right top / 1px 24px,
    linear-gradient(90deg, #5ee7ff, transparent) left bottom / 24px 1px,
    linear-gradient(0deg, #5ee7ff, transparent) left bottom / 1px 24px,
    linear-gradient(270deg, #5ee7ff, transparent) right bottom / 24px 1px,
    linear-gradient(0deg, #5ee7ff, transparent) right bottom / 1px 24px;
  background-repeat: no-repeat;
  content: '';
  opacity: 0.85;
  pointer-events: none;
}

:deep(.chart-panel__head) {
  margin-bottom: 0;
  padding: 8px 11px;
  border-bottom: 1px solid rgba(94, 231, 255, 0.16);
  background: linear-gradient(90deg, rgba(30, 110, 190, 0.34), rgba(10, 30, 60, 0.04) 72%);
}

:deep(.chart-panel__head)::before {
  flex: none;
  width: 3px;
  height: 12px;
  margin-right: -3px;
  background: linear-gradient(180deg, #8bf5ff, #2f7bff);
  box-shadow: 0 0 10px rgba(94, 231, 255, 0.9);
  content: '';
}

:deep(.chart-panel__title) {
  color: #c8ecff;
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0.12em;
  text-shadow: 0 0 12px rgba(94, 231, 255, 0.45);
}

:deep(.chart-panel__canvas) {
  padding: 4px 2px 6px;
}

/* --------------------------------- 响应式 --------------------------------- */

@media (max-width: 1560px) {
  .board {
    grid-template-columns: 330px minmax(0, 1fr) 330px;
    min-height: 714px;
  }

  .col--left {
    /* 10 张卡要 5 行，308px 时每张只剩 55px，装不下「标签+数值+副说明」会串行 */
    grid-template-rows: 372px minmax(118px, 1fr) 196px;
  }

  .col--left :deep(.chart-panel__head) {
    gap: 6px;
    padding: 6px 8px;
  }

  .col--left :deep(.chart-panel__note) {
    font-size: 9px;
  }

  .col--left .seg {
    gap: 2px;
  }

  .col--left .seg__btn {
    padding: 3px 7px;
    font-size: 10px;
  }

  .kpi__card {
    padding: 5px 9px;
  }

  .kpi__label {
    font-size: 10px;
  }

  .kpi__value {
    font-size: 18px;
  }

  .kpi__sub {
    font-size: 9px;
  }
}

@media (max-width: 1240px) {
  .bar {
    grid-template-columns: 1fr;
    justify-items: center;
    gap: 6px;
  }

  .bar__left,
  .bar__tools {
    justify-content: center;
    flex-wrap: wrap;
  }

  .board {
    display: block;
  }

  .col {
    display: block;
  }

  .col > * {
    height: 320px;
    margin-bottom: 12px;
  }

  .kpi {
    /* 单列堆叠时卡片高度由每一行自己撑开：固定 330px 会把「标签 + 数字 + 说明」三行挤到裁字 */
    height: auto;
    grid-auto-rows: 86px;
  }

  .kpi__value {
    font-size: 20px;
  }
}
</style>
