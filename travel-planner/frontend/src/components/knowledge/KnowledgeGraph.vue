<script setup lang="ts">
/**
 * 知识图谱画布：一张 ECharts graph，负责"画关系"和"点亮"。
 *
 * 点亮为什么用 shadowBlur 而不是换一套图：图谱的力导向布局一旦重建就会重新炸开，
 * 而"哪些点被用到"是每次规划都会变的高频状态。所以这里先铺一次全量图，
 * 之后只改每个节点的 itemStyle / symbolSize / opacity，节点位置保持不变，
 * 视觉上就是"原地亮起来"，而不是整张图重画一遍。
 */

import { GraphChart } from 'echarts/charts'
import { LegendComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'

import type { KgEdge, KgNode } from '@/api/knowledge'
import { colorOf, LIT_COLOR } from '@/features/knowledge/colors'

echarts.use([GraphChart, LegendComponent, TooltipComponent, CanvasRenderer])

const props = withDefaults(
  defineProps<{
    nodes: KgNode[]
    edges: KgEdge[]
    /** 被本次规划点亮的节点键 */
    litNodes?: string[]
    /** 被点亮的边键 */
    litEdges?: string[]
    /** 有命中时把没被用到的部分压暗，突出"这次走了哪几条路" */
    dim?: boolean
    /** 当前选中的节点键，描一圈边 */
    selectedKey?: string
    height?: string
    /** 画布内是否画图例；右栏小图由外面自己画一行，把空间全留给节点 */
    legend?: boolean
  }>(),
  {
    litNodes: () => [],
    litEdges: () => [],
    dim: true,
    selectedKey: '',
    height: '620px',
    legend: true
  }
)

const emit = defineEmits<{
  (e: 'node-click', node: KgNode): void
  (e: 'edge-click', edge: KgEdge): void
  (e: 'blank'): void
}>()

/** 类型配色见 features/knowledge/colors，改色只改那一处。 */

const container = ref<HTMLDivElement | null>(null)
const chart = shallowRef<echarts.ECharts | null>(null)
let resizeObserver: ResizeObserver | null = null
let pulseTimers: number[] = []

function sizeOf(node: KgNode, scale = 1): number {
  return Math.min(38, Math.max(9, 7 + Math.sqrt(node.degree + 1) * 1.7)) * scale
}

function categories(): { name: string; itemStyle: { color: string } }[] {
  const seen = new Map<string, string>()
  props.nodes.forEach((node) => {
    const key = node.type || '未归类'
    if (!seen.has(key)) {
      seen.set(key, colorOf(key))
    }
  })
  return [...seen.entries()].map(([name, color]) => ({ name, itemStyle: { color } }))
}

/** 单个节点的绘制参数：命中就发光放大，压暗模式下未命中降到很淡。 */
function nodeStyle(node: KgNode, lit: Set<string>, scale: number): Record<string, unknown> {
  const isLit = lit.has(node.nodeKey)
  const isSelected = props.selectedKey === node.nodeKey
  const muted = props.dim && lit.size > 0 && !isLit
  const base = colorOf(node.type || '未归类')
  return {
    symbolSize: sizeOf(node, scale * (isLit ? 1.45 : 1) * (isSelected ? 1.15 : 1)),
    itemStyle: {
      color: base,
      opacity: muted ? 0.32 : 1,
      borderColor: isLit ? '#fff7ed' : isSelected ? '#ffe0a3' : 'rgba(225,244,237,0.66)',
      borderWidth: isLit ? 2.4 : isSelected ? 2.4 : 1,
      shadowBlur: isLit ? 26 : isSelected ? 14 : 0,
      shadowColor: isLit ? LIT_COLOR : 'rgba(0,10,14,0.55)'
    },
    label: {
      show: isLit || isSelected || node.degree >= 28,
      color: muted ? '#86a9a3' : '#eef6ef',
      fontSize: 10,
      fontWeight: isLit ? 700 : 400,
      // 小图里标签一多就互相压，交给 ECharts 自己躲：躲不开的宁可不画
      textBorderColor: 'rgba(3,20,26,0.92)',
      textBorderWidth: 2
    }
  }
}

function edgeStyle(edge: KgEdge, lit: Set<string>, litNodes: Set<string>): Record<string, unknown> {
  const isLit = lit.has(edge.edgeKey)
  const bothLit = litNodes.has(edge.sourceKey) && litNodes.has(edge.targetKey)
  // 两端都被点亮也算"走过这一段"：agent 只回传节点，边由后端按节点关系推出来
  const glow = isLit || bothLit
  const muted = props.dim && litNodes.size > 0 && !glow
  return {
    lineStyle: {
      color: glow ? LIT_COLOR : '#7fa9a2',
      width: glow ? 3 : 1,
      opacity: muted ? 0.22 : glow ? 0.95 : 0.45,
      curveness: 0.12,
      shadowBlur: glow ? 12 : 0,
      shadowColor: 'rgba(245,158,11,0.85)'
    },
    label: { show: false }
  }
}

/** 全量图（省市区县 + 景点近一万点）的摆位：直接用真实经纬度。
 *
 *  力导向是 O(n²) 迭代，几千点以上浏览器直接卡死；按经纬度铺位是一次性计算，
 *  形状也天然就是中国地图——缩放到某个市就能看到它下辖的区县和景点。
 *  没有坐标的老语料节点先借有坐标的邻居，再借同城中心，保证不乱飞。
 */
function geoPositions(): Map<string, [number, number]> {
  const pos = new Map<string, [number, number]>()
  props.nodes.forEach((node) => {
    if (node.lng != null && node.lat != null) {
      pos.set(node.nodeKey, [node.lng, -node.lat])
    }
  })
  const adj = new Map<string, string[]>()
  props.edges.forEach((edge) => {
    if (!adj.has(edge.sourceKey)) adj.set(edge.sourceKey, [])
    if (!adj.has(edge.targetKey)) adj.set(edge.targetKey, [])
    adj.get(edge.sourceKey)!.push(edge.targetKey)
    adj.get(edge.targetKey)!.push(edge.sourceKey)
  })
  // 同城节点的平均坐标，给没有坐标的节点兜底
  const sums = new Map<string, [number, number, number]>()
  props.nodes.forEach((node) => {
    if (!node.city || node.lng == null || node.lat == null) return
    const acc = sums.get(node.city) ?? [0, 0, 0]
    sums.set(node.city, [acc[0] + node.lng, acc[1] - node.lat, acc[2] + 1])
  })
  const centers = new Map<string, [number, number]>()
  sums.forEach(([x, y, c], city) => centers.set(city, [x / c, y / c]))

  const missing = props.nodes.filter((node) => !pos.has(node.nodeKey))
  missing.forEach((node, i) => {
    const near = (adj.get(node.nodeKey) ?? [])
      .map((key) => pos.get(key))
      .filter((p): p is [number, number] => Boolean(p))
    if (near.length) {
      const x = near.reduce((s, p) => s + p[0], 0) / near.length
      const y = near.reduce((s, p) => s + p[1], 0) / near.length
      // 确定的微小偏移，避免同父兄弟点完全重合，又不至于每次重绘乱跳
      const a = (i * 137.508 * Math.PI) / 180
      pos.set(node.nodeKey, [x + Math.cos(a) * 0.04, y + Math.sin(a) * 0.04])
      return
    }
    const center = (node.city ? centers.get(node.city) : undefined) ?? [104, -35]
    const a = (i * 137.508 * Math.PI) / 180
    const r = 0.2 + (i % 13) * 0.05
    pos.set(node.nodeKey, [center[0] + Math.cos(a) * r, center[1] + Math.sin(a) * r])
  })
  return pos
}

function buildSeries(scale = 1): Record<string, unknown> {
  const litNodes = new Set(props.litNodes)
  const litEdges = new Set(props.litEdges)
  const huge = props.nodes.length > 2000
  const positions = huge ? geoPositions() : null
  const shrink = huge ? 0.5 : 1
  return {
    type: 'graph',
    layout: huge ? 'none' : 'force',
    roam: true,
    draggable: true,
    animation: !huge,
    animationDurationUpdate: huge ? 0 : 380,
    force: huge
      ? undefined
      : {
          // 先按环形铺开再解力，比纯随机初值收敛快得多，也不会出现大片空洞
          initLayout: 'circular',
          repulsion: 260,
          edgeLength: [60, 130],
          gravity: 0.12,
          friction: 0.22
        },
    categories: categories(),
    emphasis: { focus: 'adjacency', scale: 1.1 },
    // 命中节点常常挨在一起（同一片区的景点+餐厅），标签必须自己避让
    labelLayout: { hideOverlap: true },
    data: props.nodes.map((node) => {
      const p = positions?.get(node.nodeKey)
      return {
        id: node.nodeKey,
        name: node.name,
        value: node.degree,
        category: node.type || '未归类',
        ...(p ? { x: p[0], y: p[1] } : {}),
        ...nodeStyle(node, litNodes, scale * shrink)
      }
    }),
    links: props.edges.map((edge) => ({
      source: edge.sourceKey,
      target: edge.targetKey,
      value: edge.relation,
      edgeKey: edge.edgeKey,
      ...edgeStyle(edge, litEdges, litNodes)
    }))
  }
}

function fullOption(): echarts.EChartsCoreOption {
  return {
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'item',
      confine: true,
      backgroundColor: 'rgba(4, 22, 28, 0.96)',
      borderColor: 'rgba(255, 222, 168, 0.28)',
      textStyle: { color: '#f4f1e4', fontSize: 12 },
      formatter: (params: { dataType?: string; data?: Record<string, unknown> }) => {
        if (params.dataType === 'edge') {
          const data = params.data ?? {}
          return `${String(data.value ?? '关系')}`
        }
        const data = params.data ?? {}
        return `<b>${String(data.name ?? '')}</b><br/>度 ${String(data.value ?? 0)}`
      }
    },
    legend: props.legend
      ? [
          {
            type: 'scroll',
            orient: 'horizontal',
            left: 8,
            right: 8,
            top: 6,
            itemWidth: 10,
            itemHeight: 10,
            textStyle: { fontSize: 11, color: '#b8d3cc' }
          }
        ]
      : [],
    series: [buildSeries()]
  }
}

/** 只更新样式层：data 顺序不变，ECharts 合并时会保留上一轮的坐标。 */
function restyle(scale = 1): void {
  if (!chart.value) return
  chart.value.setOption({ series: [buildSeries(scale)] })
}

/** 新点亮时先放大再回落，形成一次"点亮"脉冲。 */
function pulse(): void {
  pulseTimers.forEach((id) => window.clearTimeout(id))
  pulseTimers = []
  restyle(1.25)
  pulseTimers.push(
    window.setTimeout(() => restyle(1), 320),
    window.setTimeout(() => restyle(1.12), 620),
    window.setTimeout(() => restyle(1), 900)
  )
}

function render(): void {
  if (!chart.value) return
  chart.value.setOption(fullOption(), true)
}

onMounted(() => {
  if (!container.value) return
  const instance = echarts.init(container.value)
  chart.value = instance
  render()
  instance.on('click', (params: { dataType?: string; data?: unknown }) => {
    if (params.dataType === 'node') {
      const id = (params.data as { id?: string } | undefined)?.id
      const node = props.nodes.find((item) => item.nodeKey === id)
      if (node) emit('node-click', node)
      return
    }
    if (params.dataType === 'edge') {
      const edgeKey = (params.data as { edgeKey?: string } | undefined)?.edgeKey
      const edge = props.edges.find((item) => item.edgeKey === edgeKey)
      if (edge) emit('edge-click', edge)
      return
    }
    emit('blank')
  })
  resizeObserver = new ResizeObserver(() => instance.resize())
  resizeObserver.observe(container.value)
})

watch(
  () => [props.nodes, props.edges],
  () => render()
)

watch(
  () => [props.litNodes, props.litEdges, props.dim, props.selectedKey],
  (next, prev) => {
    // 选中的节点变了不算"新命中"，不该闪一下
    const [nodes] = next as [string[]]
    const [prevNodes] = (prev as [string[]] | undefined) ?? [[]]
    const grew = nodes.length > (prevNodes?.length ?? 0)
    if (grew) {
      pulse()
    } else {
      restyle()
    }
  },
  { deep: true }
)

onBeforeUnmount(() => {
  pulseTimers.forEach((id) => window.clearTimeout(id))
  resizeObserver?.disconnect()
  chart.value?.dispose()
  chart.value = null
})

defineExpose({ resize: () => chart.value?.resize() })
</script>

<template>
  <div class="kg-canvas">
    <div ref="container" class="kg-canvas__el" :style="{ height: height }" />
  </div>
</template>

<style scoped>
.kg-canvas {
  position: relative;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background:
    radial-gradient(circle at 20% 10%, rgba(59, 130, 246, 0.06), transparent 55%),
    radial-gradient(circle at 85% 85%, rgba(245, 158, 11, 0.07), transparent 55%), #fff;
  overflow: hidden;
}

.kg-canvas__el {
  width: 100%;
}
</style>
