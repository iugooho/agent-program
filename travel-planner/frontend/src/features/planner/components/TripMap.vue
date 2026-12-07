<script setup lang="ts">
/**
 * 行程地图：把成稿里所有"今天要去"的点画在同一张图上。
 *
 * 为什么用 geo + scatter 而不是瓦片地图：整套前端是离线可跑的（部署环境没有地图
 * 服务的 key 和瓦片配额），仓库里已经有 public/geo/china.json，用 boundingCoords
 * 把省界图缩放到行程点的经纬度外接框，视觉上就是"目的地一带的示意地图"，
 * 点位、颜色、相对位置都是真实坐标推出来的，不画饼。
 */

import { ScatterChart } from 'echarts/charts'
import { GeoComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'

echarts.use([ScatterChart, GeoComponent, LegendComponent, TooltipComponent, CanvasRenderer])

/** 打车点：一天里的一个安排，只要带经纬度就能上图。 */
export interface MapPoint {
  key: string
  name: string
  kind: '景点' | '餐饮' | '住宿'
  day: number
  lat: number
  lng: number
  note?: string
  address?: string
}

const props = withDefaults(defineProps<{ points: MapPoint[]; height?: string }>(), {
  height: '260px'
})

const emit = defineEmits<{ (e: 'pick', point: MapPoint): void }>()

const container = ref<HTMLDivElement | null>(null)
const chart = shallowRef<echarts.ECharts | null>(null)
let resizeObserver: ResizeObserver | null = null
let mapReady: Promise<void> | null = null

const GROUPS: { kind: MapPoint['kind']; color: string }[] = [
  { kind: '景点', color: '#2563eb' },
  { kind: '餐饮', color: '#f97316' },
  { kind: '住宿', color: '#10b981' }
]

/** 省界图只注册一次，重复 registerMap 会让 ECharts 报警并重画。 */
function ensureMap(): Promise<void> {
  if (!mapReady) {
    mapReady = fetch('/geo/china.json')
      .then((res) => res.json())
      .then((geo) => {
        echarts.registerMap('china', geo)
      })
  }
  return mapReady
}

/** 行程点的外接框，留 25% 余量；太小的框会连省界都看不见，所以给个最小视野。 */
function bounding(): [[number, number], [number, number]] | null {
  const pts = props.points
  if (pts.length === 0) return null
  const lngs = pts.map((p) => p.lng)
  const lats = pts.map((p) => p.lat)
  const minLng = Math.min(...lngs)
  const maxLng = Math.max(...lngs)
  const minLat = Math.min(...lats)
  const maxLat = Math.max(...lats)
  // 视野优先给"点分得开"：市区里几个点常常只差 0.02°，框太大会糊成一团。
  // 想看省界就滚轮缩小，geo 开了 roam
  const spanLng = Math.max(0.6, (maxLng - minLng) * 1.35)
  const spanLat = Math.max(0.45, (maxLat - minLat) * 1.35)
  const cx = (minLng + maxLng) / 2
  const cy = (minLat + maxLat) / 2
  return [
    [cx - spanLng / 2, cy + spanLat / 2],
    [cx + spanLng / 2, cy - spanLat / 2]
  ]
}

function option(): echarts.EChartsCoreOption {
  const box = bounding()
  const series = GROUPS.map((group) => {
    const data = props.points
      .filter((point) => point.kind === group.kind)
      .map((point) => ({
        name: point.name,
        value: [point.lng, point.lat, point.day],
        point,
        itemStyle: { color: group.color }
      }))
    return {
      name: `${group.kind} ${data.length}`,
      type: 'scatter',
      coordinateSystem: 'geo',
      symbolSize: group.kind === '住宿' ? 13 : 11,
      itemStyle: {
        color: group.color,
        borderColor: '#fff',
        borderWidth: 1.4,
        shadowBlur: 6,
        shadowColor: 'rgba(15,23,42,0.35)'
      },
      emphasis: { scale: 1.6, label: { show: true } },
      label: {
        show: false,
        position: 'right',
        formatter: '{b}',
        fontSize: 10,
        color: '#0f172a'
      },
      data
    }
  })
  return {
    backgroundColor: 'transparent',
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (params: { data?: { point?: MapPoint } }) => {
        const point = params.data?.point
        if (!point) return ''
        const bits = [`<b>${point.name}</b>`, `第 ${point.day} 天 · ${point.kind}`]
        if (point.address) bits.push(point.address)
        if (point.note) bits.push(point.note)
        return bits.join('<br/>')
      }
    },
    legend: {
      type: 'scroll',
      orient: 'horizontal',
      left: 4,
      right: 4,
      bottom: 0,
      itemWidth: 9,
      itemHeight: 9,
      textStyle: { fontSize: 11, color: '#475569' }
    },
    geo: {
      map: 'china',
      roam: true,
      silent: false,
      // boundingCoords 单独用就够了：ECharts 会把这个经纬度框自适应铺满容器。
      // 再叠 layoutCenter/layoutSize 会按容器的百分比二次定位，点位会被压到一角
      ...(box ? { boundingCoords: box } : {}),
      itemStyle: {
        areaColor: '#f1f5f9',
        borderColor: '#cbd5e1',
        borderWidth: 0.6
      },
      emphasis: { itemStyle: { areaColor: '#e2e8f0' }, label: { show: false } },
      label: { show: false }
    },
    series
  }
}

async function render(): Promise<void> {
  if (!container.value) return
  await ensureMap()
  if (!chart.value) return
  chart.value.setOption(option(), true)
}

onMounted(() => {
  if (!container.value) return
  const instance = echarts.init(container.value)
  chart.value = instance
  void render()
  instance.on('click', (params) => {
    const data = params.data as { point?: MapPoint } | null | undefined
    const point = data?.point
    if (point) emit('pick', point)
  })
  let width = container.value.clientWidth
  resizeObserver = new ResizeObserver(() => {
    const el = container.value
    if (!el) return
    instance.resize()
    // 容器从 0 宽变有宽时（右栏刚展开/刚取消隐藏），geo 的经纬度框还按 0 尺寸算过，
    // 光 resize 不会重排，得整份 option 重下一遍，否则点会挤成一小坨
    if (width === 0 && el.clientWidth > 0) void render()
    width = el.clientWidth
  })
  resizeObserver.observe(container.value)
})

watch(() => props.points, () => void render(), { deep: true })

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  chart.value?.dispose()
  chart.value = null
})

defineExpose({ resize: () => chart.value?.resize() })
</script>

<template>
  <div class="trip-map">
    <div v-show="points.length > 0" ref="container" class="trip-map__el" :style="{ height: height }" />
    <p v-if="points.length === 0" class="trip-map__empty">
      这版行程里还没有带经纬度的点。生成一版新行程后，景点、餐厅、酒店会按三种颜色落到这里。
    </p>
  </div>
</template>

<style scoped>
.trip-map {
  position: relative;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
  overflow: hidden;
}

.trip-map__el {
  width: 100%;
}

.trip-map__empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
}
</style>
