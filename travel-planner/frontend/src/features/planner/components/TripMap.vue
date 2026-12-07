<script setup lang="ts">
/**
 * 行程地图：把成稿里"今天要去"的点画在一张可交互的高德地图上，景点/餐饮/住宿三种颜色。
 *
 * 主路径走高德 JS API（key 从 /api/v1/map/config 拿，不写死在前端）：
 * 能拖动、能缩放、点一个点会弹出它属于第几天的什么安排，右栏三百多像素宽也能看清路网。
 *
 * 拿不到 key、脚本被墙、断网时退到本地 GeoJSON + ECharts 的兜底画法：
 * 省界轮廓加三色散点，没有路网，但点位、颜色、相对位置仍然是真的。
 */

import { ScatterChart } from 'echarts/charts'
import { GeoComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'

import { http } from '@/api/http'

echarts.use([ScatterChart, GeoComponent, LegendComponent, TooltipComponent, CanvasRenderer])

/** 地图点：一天里的一个安排，只要带经纬度就能上图。 */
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
  height: '280px'
})

const emit = defineEmits<{ (e: 'pick', point: MapPoint): void }>()

const GROUPS: { kind: MapPoint['kind']; color: string }[] = [
  { kind: '景点', color: '#2563eb' },
  { kind: '餐饮', color: '#f97316' },
  { kind: '住宿', color: '#10b981' }
]

/** amap=高德动态地图；geo=本地兜底；loading=第一次载入；empty=没有带坐标的点 */
const mode = ref<'loading' | 'amap' | 'geo' | 'empty'>('loading')
const failure = ref('')

const container = ref<HTMLDivElement | null>(null)
const geoChart = shallowRef<echarts.ECharts | null>(null)
let resizeObserver: ResizeObserver | null = null
let geoMapReady: Promise<void> | null = null

/* 高德实例只创建一次：脚本全局只有一个 AMap，地图对象跟着容器走 */
let amapPromise: Promise<AmapNamespace> | null = null
let amapNs: AmapNamespace | null = null
// eslint-disable-next-line @typescript-eslint/no-explicit-any
let amapMap: any = null
let amapInfo: { close: () => void; open: (map: unknown, position: [number, number]) => void } | null = null
// eslint-disable-next-line @typescript-eslint/no-explicit-any
let amapOverlays: any[] = []
let pickBound = false

/* 高德 JS API 的全局对象只需要这几个，自己声明一个最小类型，免得为 any 到处加注释 */
interface AmapNamespace {
  Map: new (el: HTMLElement | string, opts: Record<string, unknown>) => unknown
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  Marker: new (opts: Record<string, unknown>) => any
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  InfoWindow: new (opts: Record<string, unknown>) => any
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  Pixel: new (x: number, y: number) => any
}

/**
 * 载入高德 JS API：key 先问后端要，脚本只插一次（SPA 里切页面不该重复下载）。
 */
function loadAmap(): Promise<AmapNamespace> {
  if (amapPromise) return amapPromise
  amapPromise = (async () => {
    const existing = (window as unknown as { AMap?: AmapNamespace }).AMap
    if (existing) return existing
    const response = await http.get('/v1/map/config')
    const key = (response.data as { key?: string } | undefined)?.key ?? ''
    if (!key) throw new Error('服务端没有配置高德 key')
    await new Promise<void>((resolve, reject) => {
      const script = document.createElement('script')
      script.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`
      script.async = true
      script.onload = () => resolve()
      script.onerror = () => reject(new Error('高德 JS API 脚本加载失败'))
      document.head.appendChild(script)
    })
    const amap = (window as unknown as { AMap?: AmapNamespace }).AMap
    if (!amap) throw new Error('高德 JS API 未就绪')
    return amap
  })()
  amapPromise.catch(() => {
    amapPromise = null
  })
  return amapPromise
}

/** 地图中心：所有点的外接框中点；只有一个点就用它自己。 */
function center(): [number, number] {
  const pts = props.points
  const lng = pts.reduce((sum, p) => sum + p.lng, 0) / pts.length
  const lat = pts.reduce((sum, p) => sum + p.lat, 0) / pts.length
  return [lng, lat]
}

/** 清掉上一版的点，免得换行程后旧点还挂着。 */
function clearOverlays(): void {
  if (amapMap && amapOverlays.length > 0) amapMap.remove(amapOverlays)
  amapOverlays = []
  amapInfo?.close()
  amapInfo = null
}

/** 点的点击交给容器做事件委托：高德会把 content 复刻成自己的节点，节点上的监听会丢。 */
function onMapClick(event: MouseEvent): void {
  const target = (event.target as HTMLElement | null)?.closest('[data-point-key]') as HTMLElement | null
  if (!target || !amapNs) return
  const point = props.points.find((item) => item.key === target.dataset.pointKey)
  if (!point) return
  event.stopPropagation()
  // 先抛选中事件：气泡万一出问题，也不该让"点了没反应"
  emit('pick', point)
  try {
    showInfo(amapNs, point)
  } catch (error) {
    // 气泡只是锦上添花，画不出来就算了
    console.warn('[trip-map] 信息窗打开失败', error)
  }
}
function bindPick(): void {
  const el = container.value
  if (!el || pickBound) return
  el.addEventListener('click', onMapClick)
  pickBound = true
}

/** 把点画到高德地图上：同色圆点（里面是第几天），点一下弹信息窗。 */
function drawOverlays(amap: AmapNamespace): void {
  if (!amapMap) return
  clearOverlays()
  const colorOf = new Map(GROUPS.map((g) => [g.kind, g.color]))
  amapOverlays = props.points.map((point) => {
    // 用 HTML content 而不是 CircleMarker：圆点能直接写"第几天"，点击也走 DOM 事件，好排查
    const dot = document.createElement('div')
    dot.style.cssText =
      'width:18px;height:18px;border-radius:50%;box-sizing:border-box;' +
      `background:${colorOf.get(point.kind) ?? '#2563eb'};border:2px solid #fff;` +
      'box-shadow:0 1px 4px rgba(15,23,42,.45);color:#fff;font-size:10px;font-weight:700;' +
      'line-height:14px;text-align:center;font-family:system-ui,sans-serif;cursor:pointer'
    dot.textContent = String(point.day)
    dot.title = `${point.name}（第 ${point.day} 天 · ${point.kind}）`
    // 高德是把 content 的 HTML 复刻进自己的节点里，直接 addEventListener 会丢；
    // 所以只留标记属性，点击统一交给容器上的事件委托（见 bindPick）
    dot.dataset.pointKey = point.key
    return new amap.Marker({
      position: [point.lng, point.lat],
      anchor: 'center',
      zIndex: 130,
      cursor: 'pointer',
      content: dot
    })
  })
  amapMap.add(amapOverlays)
  // 开发时想在控制台里翻地图实例：window.__tripMap
  if (import.meta.env.DEV) {
    ;(window as unknown as { __tripMap?: unknown }).__tripMap = amapMap
  }
  // 视野自动包住所有点；单点或点位极近时 setFitView 会顶到 18 级，这里收一下
  if (amapOverlays.length > 1) {
    amapMap.setFitView(amapOverlays, false, [28, 28, 28, 28], 16)
  } else {
    amapMap.setZoomAndCenter(14, [props.points[0].lng, props.points[0].lat])
  }
}

/** 点上的小气泡：第几天、什么类型、叫啥，有地址就一起带上。 */
function showInfo(amap: AmapNamespace, point: MapPoint): void {  const parts = [`<b>${escapeHtml(point.name)}</b>`, `第 ${point.day} 天 · ${point.kind}`]
  if (point.address) parts.push(escapeHtml(point.address))
  if (point.note) parts.push(escapeHtml(point.note))
  const html =
    `<div style="font-size:12px;line-height:1.6;color:#0f172a;padding:2px 4px">` +
    `${parts.join('<br/>')}</div>`
  amapInfo?.close()
  amapInfo = new amap.InfoWindow({
    content: html,
    offset: new amap.Pixel(0, -12),
    isCustom: false
  })
  // 高德 2.0 的打开方式是 infoWindow.open(map, position)，不是 map.open(info, position)
  const window_ = amapInfo
  if (window_) window_.open(amapMap, [point.lng, point.lat])
}

function escapeHtml(text: string): string {
  return text.replace(/[&<>"]/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[ch] ?? ch))
}

/** 主路径：建地图 → 画点。 */
async function useAmap(): Promise<void> {
  const amap = await loadAmap()
  amapNs = amap
  mode.value = 'amap'
  await nextTick()
  if (!container.value) return
  if (!amapMap) {
    amapMap = new amap.Map(container.value, {
      zoom: 12,
      center: center(),
      viewMode: '2D',
      resizeEnable: true,
      showLabel: true
    })
    resizeObserver = new ResizeObserver(() => amapMap?.resize())
    resizeObserver.observe(container.value)
    bindPick()
  } else {
    amapMap.setCenter(center())
  }
  drawOverlays(amap)
}

/** 省界图只注册一次，重复 registerMap 会让 ECharts 报警并重画。 */
function ensureGeoMap(): Promise<void> {
  if (!geoMapReady) {
    geoMapReady = fetch('/geo/china.json')
      .then((res) => res.json())
      .then((geo) => {
        echarts.registerMap('china', geo)
      })
  }
  return geoMapReady
}

/** 行程点的外接框：视野优先给"点分得开"，市区几个点常常只差 0.02°。 */
function bounding(): [[number, number], [number, number]] | null {
  const pts = props.points
  if (pts.length === 0) return null
  const lngs = pts.map((p) => p.lng)
  const lats = pts.map((p) => p.lat)
  const minLng = Math.min(...lngs)
  const maxLng = Math.max(...lngs)
  const minLat = Math.min(...lats)
  const maxLat = Math.max(...lats)
  const spanLng = Math.max(0.6, (maxLng - minLng) * 1.35)
  const spanLat = Math.max(0.45, (maxLat - minLat) * 1.35)
  const cx = (minLng + maxLng) / 2
  const cy = (minLat + maxLat) / 2
  return [
    [cx - spanLng / 2, cy + spanLat / 2],
    [cx + spanLng / 2, cy - spanLat / 2]
  ]
}

function geoOption(): echarts.EChartsCoreOption {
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
      label: { show: false, position: 'right', formatter: '{b}', fontSize: 10, color: '#0f172a' },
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
      // boundingCoords 单独用就够了：ECharts 会把这个经纬度框自适应铺满容器
      ...(box ? { boundingCoords: box } : {}),
      itemStyle: { areaColor: '#f1f5f9', borderColor: '#cbd5e1', borderWidth: 0.6 },
      emphasis: { itemStyle: { areaColor: '#e2e8f0' }, label: { show: false } },
      label: { show: false }
    },
    series
  }
}

/** 兜底：本地省界图 + 三色散点。 */
async function useGeo(): Promise<void> {
  mode.value = 'geo'
  await nextTick()
  if (!container.value) return
  if (!geoChart.value) {
    const instance = echarts.init(container.value)
    geoChart.value = instance
    instance.on('click', (params) => {
      const data = params.data as { point?: MapPoint } | null | undefined
      const point = data?.point
      if (point) emit('pick', point)
    })
    await ensureGeoMap()
    instance.setOption(geoOption(), true)
    let width = container.value.clientWidth
    resizeObserver = new ResizeObserver(() => {
      const el = container.value
      if (!el) return
      instance.resize()
      // 容器从 0 宽变有宽时（右栏刚展开），经纬度框还按 0 尺寸算过，得整份 option 重下一遍
      if (width === 0 && el.clientWidth > 0) instance.setOption(geoOption(), true)
      width = el.clientWidth
    })
    resizeObserver.observe(container.value)
    return
  }
  geoChart.value.setOption(geoOption(), true)
}

/** 入口：有点就画，没点就显示空态。 */
async function render(): Promise<void> {
  if (props.points.length === 0) {
    clearOverlays()
    mode.value = 'empty'
    return
  }
  if (mode.value !== 'amap') mode.value = 'loading'
  try {
    await useAmap()
  } catch (error) {
    failure.value = error instanceof Error ? error.message : '高德地图加载失败'
    await useGeo()
  }
}

watch(() => props.points, () => void render(), { deep: true, immediate: true })

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  geoChart.value?.dispose()
  geoChart.value = null
  amapInfo?.close()
  amapInfo = null
  amapOverlays = []
  amapMap?.destroy()
  amapMap = null
  amapNs = null
  if (pickBound) {
    container.value?.removeEventListener('click', onMapClick)
    pickBound = false
  }
})

defineExpose({ reload: () => render(), failure })
</script>

<template>
  <div class="trip-map">
    <!-- 高德和 ECharts 共用一块容器：v-show 保住了 DOM，切回来时不用重新初始化 -->
    <div
      v-show="mode === 'amap' || mode === 'geo'"
      ref="container"
      class="trip-map__canvas"
      :style="{ height: height }"
      data-testid="trip-map-canvas"
    />
    <p v-if="mode === 'loading'" class="trip-map__hint" :style="{ height: height }">
      地图加载中…
    </p>
    <p v-else-if="mode === 'empty'" class="trip-map__hint" :style="{ height: height }">
      这版行程里还没有带经纬度的点。生成一版新行程后，景点、餐厅、酒店会按三种颜色落到这里。
    </p>
  </div>
</template>

<style scoped>
.trip-map {
  position: relative;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
  overflow: hidden;
}

.trip-map__canvas {
  width: 100%;
}

.trip-map__hint {
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 0;
  padding: 0 14px;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.7;
  text-align: center;
}
</style>
