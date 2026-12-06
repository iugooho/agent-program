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
import { colorOf, LIT_COLOR, TYPE_COLORS } from '@/features/knowledge/colors'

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
  }>(),
  {
    litNodes: () => [],
    litEdges: () => [],
    dim: true,
    selectedKey: '',
    height: '620px'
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
      opacity: muted ? 0.16 : 1,
      borderColor: isLit ? '#fff7ed' : isSelected ? '#0f172a' : 'rgba(255,255,255,0.75)',
      borderWidth: isLit ? 2.4 : isSelected ? 2.4 : 1,
      shadowBlur: isLit ? 26 : isSelected ? 14 : 0,
      shadowColor: isLit ? LIT_COLOR : 'rgba(15,23,42,0.35)'
    },
    label: {
      show: isLit || isSelected || node.degree >= 28,
      color: muted ? '#cbd5e1' : '#0f172a',
      fontSize: 11,
      fontWeight: isLit ? 700 : 400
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
      color: glow ? LIT_COLOR : '#cbd5e1',
      width: glow ? 3 : 1,
      opacity: muted ? 0.14 : glow ? 0.95 : 0.45,
      curveness: 0.12,
      shadowBlur: glow ? 12 : 0,
      shadowColor: 'rgba(245,158,11,0.85)'
    },
    label: { show: false }
  }
}

function buildSeries(scale = 1): Record<string, unknown> {
  const litNodes = new Set(props.litNodes)
  const litEdges = new Set(props.litEdges)
  return {
    type: 'graph',
    layout: 'force',
    roam: true,
    draggable: true,
    animationDurationUpdate: 380,
    force: {
      // 先按环形铺开再解力，比纯随机初值收敛快得多，也不会出现大片空洞
      initLayout: 'circular',
      repulsion: 180,
      edgeLength: [45, 110],
      gravity: 0.12,
      friction: 0.22
    },
    categories: categories(),
    emphasis: { focus: 'adjacency', scale: 1.1 },
    data: props.nodes.map((node) => ({
      id: node.nodeKey,
      name: node.name,
      value: node.degree,
      category: node.type || '未归类',
      ...nodeStyle(node, litNodes, scale)
    })),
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
      formatter: (params: { dataType?: string; data?: Record<string, unknown> }) => {
        if (params.dataType === 'edge') {
          const data = params.data ?? {}
          return `${String(data.value ?? '关系')}`
        }
        const data = params.data ?? {}
        return `<b>${String(data.name ?? '')}</b><br/>度 ${String(data.value ?? 0)}`
      }
    },
    legend: [
      {
        type: 'scroll',
        orient: 'horizontal',
        left: 8,
        right: 8,
        top: 6,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { fontSize: 11, color: '#475569' }
      }
    ],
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
