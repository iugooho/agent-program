<script setup lang="ts">
import {
  BarChart,
  EffectScatterChart,
  FunnelChart,
  GraphChart,
  LineChart,
  MapChart,
  PieChart
} from 'echarts/charts'
import {
  GeoComponent,
  GraphicComponent,
  GridComponent,
  LegendComponent,
  TooltipComponent
} from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'

// 按需注册：只把用到的图表与组件打进产物，整包 import 'echarts' 会多带约 1 MB。
// GraphicComponent 是空态文案（option.graphic）用的，漏注册那几行字就会直接不显示。
// MapChart + GeoComponent 是国内地图（热门城市分布）用的；EffectScatterChart 是地图上的涟漪点；
// GraphChart 是右下的链路拓扑；FunnelChart 是「会话 → 行程 → 导出」的转化漏斗。
echarts.use([
  LineChart,
  BarChart,
  PieChart,
  FunnelChart,
  MapChart,
  EffectScatterChart,
  GraphChart,
  GridComponent,
  LegendComponent,
  TooltipComponent,
  GraphicComponent,
  GeoComponent,
  CanvasRenderer
])

const props = defineProps<{
  title: string
  option: echarts.EChartsCoreOption
  /** 标题下的一句话说明（口径、单位、算法），大屏上每块图都要能自解释 */
  note?: string
  /** 不传就撑满父容器（大屏三列布局需要图表跟着行高走） */
  height?: string
}>()
const container = ref<HTMLDivElement | null>(null)
const chart = shallowRef<echarts.ECharts | null>(null)
let observer: ResizeObserver | null = null

onMounted(() => {
  if (!container.value) return
  chart.value = echarts.init(container.value)
  chart.value.setOption(props.option)
  // 大屏是 CSS Grid 布局，窗口没变、格子变了也要重算尺寸，只监听 window 会画歪
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(() => chart.value?.resize())
    observer.observe(container.value)
  }
})

watch(
  () => props.option,
  (option) => chart.value?.setOption(option, true),
  { deep: true }
)

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
  chart.value?.dispose()
  chart.value = null
})
</script>

<template>
  <section class="chart-panel">
    <header class="chart-panel__head">
      <h2 class="chart-panel__title" v-text="title" />
      <slot name="note">
        <span v-if="note" class="chart-panel__note" v-text="note" />
      </slot>
      <slot name="actions" />
    </header>
    <div ref="container" class="chart-panel__canvas" :style="height ? { height } : undefined" />
  </section>
</template>

<style scoped>
.chart-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 10px 12px 12px;
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  background: #fff;
}

.chart-panel__head {
  display: flex;
  flex: none;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.chart-panel__title {
  margin: 0;
  font-size: 16px;
}

.chart-panel__note {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 11px;
  line-height: 1.3;
  color: #7f93a8;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chart-panel__canvas {
  flex: 1;
  width: 100%;
  min-height: 0;
}
</style>
