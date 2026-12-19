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
import { GeoComponent, TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'

import { http } from '@/api/http'
import tripMapLandscape from '@/assets/trip-map-landscape.png'

echarts.use([ScatterChart, GeoComponent, TooltipComponent, CanvasRenderer])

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
  /** 下面是右栏详情卡片要用的：时间、时长、花费、营业时间、电话、怎么过去 */
  slot?: string
  start?: string
  end?: string
  durationMin?: number
  cost?: number
  openTime?: string
  tel?: string
  transfer?: string
  /** 高德 POI id：详情卡片的实景图靠它查 */
  poiId?: string
}

const props = withDefaults(
  defineProps<{ points: MapPoint[]; height?: string; selectedKey?: string }>(),
  {
    height: '280px',
    selectedKey: ''
  }
)

const emit = defineEmits<{
  (e: 'pick', point: MapPoint): void
  /** 点空白处：用来把下面那张详情卡收起来 */
  (e: 'blank'): void
}>()

/** 点圆点时高德还会再冒一个 map click，用它把"空白点击"错开，否则卡片一显示就被收起 */
let lastPickAt = 0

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
// eslint-disable-next-line @typescript-eslint/no-explicit-any
let amapOverlays: any[] = []
/** 下一次重画要不要重新校准视野（换行程要，换选中点不要） */
let fitViewOnNextDraw = true

/* 高德 JS API 的全局对象只需要这几个，自己声明一个最小类型，免得为 any 到处加注释 */
interface AmapNamespace {
  Map: new (el: HTMLElement | string, opts: Record<string, unknown>) => unknown
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  Marker: new (opts: Record<string, unknown>) => any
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
    const config = (response.data ?? {}) as { key?: string; securityJsCode?: string }
    const key = config.key ?? ''
    if (!key) throw new Error('服务端没有配置高德 key')
    // 2021-12 之后申请的 key 必须配安全密钥：缺了脚本照样加载成功、标记也能画，
    // 只是底图一片白（控制台报 INVALID_USER_SCODE），最难排查的那种"看起来没坏"
    if (config.securityJsCode) {
      ;(
        window as unknown as { _AMapSecurityConfig?: { securityJsCode: string } }
      )._AMapSecurityConfig = { securityJsCode: config.securityJsCode }
    }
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
}

/**
 * 点圆点只负责"选中"，不再弹信息窗——详情就在图下面的卡片里，
 * 气泡盖在图上反而挡住别的点。
 *
 * 点击用 Marker 自己的 click 事件，而不是在 content 的 DOM 上挂监听：
 * 高德会把 content 的 HTML 复刻成自己的节点，原始节点的监听会丢；
 * 而且多个 Marker 的容器会互相盖住，靠 DOM 命中还会点到隔壁的点。
 */
/** 把点画到高德地图上：同色圆点（里面是第几天），点一下下面的卡片换成这一站。 */
function drawOverlays(amap: AmapNamespace): void {
  if (!amapMap) return
  clearOverlays()
  const colorOf = new Map(GROUPS.map((g) => [g.kind, g.color]))
  amapOverlays = props.points.map((point) => {
    // 用 HTML content 而不是 CircleMarker：圆点能直接写"第几天"、能放大高亮
    const dot = document.createElement('div')
    const selected = props.selectedKey !== '' && point.key === props.selectedKey
    const size = selected ? 24 : 18
    dot.style.cssText =
      `width:${size}px;height:${size}px;border-radius:50%;box-sizing:border-box;` +
      `background:${colorOf.get(point.kind) ?? '#2563eb'};border:2px solid #fff;` +
      `box-shadow:0 1px 5px rgba(15,23,42,${selected ? '.6' : '.45'})${selected ? ',0 0 0 3px rgba(37,99,235,.35)' : ''};` +
      `color:#fff;font-size:${selected ? 12 : 10}px;font-weight:700;line-height:${selected ? 20 : 14}px;` +
      'text-align:center;font-family:system-ui,sans-serif;cursor:pointer;transition:width .15s,height .15s'
    dot.textContent = String(point.day)
    dot.title = `${point.name}（第 ${point.day} 天 · ${point.kind}）`
    dot.dataset.pointKey = point.key
    const marker = new amap.Marker({
      position: [point.lng, point.lat],
      anchor: 'center',
      zIndex: 130,
      cursor: 'pointer',
      content: dot
    })
    // 高德自己派发的 click，绕开 DOM 复刻导致的监听丢失
    marker.on('click', () => {
      lastPickAt = Date.now()
      emit('pick', point)
    })
    return marker
  })
  amapMap.add(amapOverlays)
  // 开发时想在控制台里翻地图实例：window.__tripMap
  if (import.meta.env.DEV) {
    ;(window as unknown as { __tripMap?: unknown }).__tripMap = amapMap
  }
  // 只在点位集合变的时候校准视野；单独换选中点不该把地图重新拉一遍
  if (fitViewOnNextDraw) {
    fitViewOnNextDraw = false
    // 视野自动包住所有点；单点或点位极近时 setFitView 会顶到 18 级，这里收一下
    if (amapOverlays.length > 1) {
      amapMap.setFitView(amapOverlays, false, [28, 28, 28, 28], 16)
    } else {
      amapMap.setZoomAndCenter(14, [props.points[0].lng, props.points[0].lat])
    }
  }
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
    // 点地图空白处收起详情卡；点圆点时高德会同时触发 map click，靠 stopPropagation 拦不住，
    // 所以在父级用"点空白才收"的语义处理，这里只管发事件
    amapMap.on('click', () => {
      if (Date.now() - lastPickAt < 350) return
      emit('blank')
    })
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

/**
 * 同一片区的景点、餐厅、酒店可能只有几十米差距。全国视图下它们会完全叠成一个点，
 * 按约 400 米网格分组后给组内点做固定像素螺旋偏移；tooltip 仍保留真实坐标。
 */
function collisionOffsets(): Map<string, [number, number]> {
  const groups = new Map<string, Map<string, MapPoint>>()
  props.points.forEach((point) => {
    const cell = `${Math.round(point.lat / 0.004)}:${Math.round(point.lng / 0.004)}`
    const group = groups.get(cell) ?? new Map<string, MapPoint>()
    group.set(point.key, point)
    groups.set(cell, group)
  })

  const offsets = new Map<string, [number, number]>()
  groups.forEach((group) => {
    const items = [...group.values()]
    items.forEach((point, index) => {
      if (items.length === 1) {
        offsets.set(point.key, [0, 0])
        return
      }
      const angle = index * 2.399963
      const radius = 11 + Math.floor(index / 6) * 7
      offsets.set(point.key, [Math.cos(angle) * radius, Math.sin(angle) * radius])
    })
  })
  return offsets
}

/**
 * ECharts 的 boundingCoords 在部分容器尺寸变化/异步注册地图场景下可能没有完成二次布局。
 * 这里用当前像素比例尺反推一次 zoom，保证城市级行程不会停在全国视图。
 */
function fitGeoView(chart: echarts.ECharts): void {
  const el = container.value
  if (!el || props.points.length === 0) return

  const first = props.points[0]
  const base = chart.convertToPixel({ geoIndex: 0 }, [first.lng, first.lat])
  const sample = chart.convertToPixel({ geoIndex: 0 }, [first.lng + 0.01, first.lat])
  if (!base || !sample) return

  const xScale = Math.abs(sample[0] - base[0]) / 0.01
  const yScale = Math.abs(sample[1] - base[1]) / 0.01
  if (!Number.isFinite(xScale) || !Number.isFinite(yScale) || xScale <= 0 || yScale <= 0) return

  const lngs = props.points.map((point) => point.lng)
  const lats = props.points.map((point) => point.lat)
  const lngSpan = Math.max(...lngs) - Math.min(...lngs)
  const latSpan = Math.max(...lats) - Math.min(...lats)
  const targetLngSpan = Math.max(lngSpan * 1.35, 0.05)
  const targetLatSpan = Math.max(latSpan * 1.35, 0.05)

  const padding = 38
  const availableWidth = Math.max(160, el.clientWidth - padding * 2)
  const availableHeight = Math.max(120, el.clientHeight - padding * 2)
  const factor = Math.min(
    availableWidth / (targetLngSpan * xScale),
    availableHeight / (targetLatSpan * yScale)
  )
  if (!Number.isFinite(factor) || factor < 1.05) return

  const option = chart.getOption() as { geo?: Array<{ zoom?: number }> }
  const currentZoom = Number(option.geo?.[0]?.zoom ?? 1)
  const nextZoom = Math.min(220, currentZoom * factor)
  if (!Number.isFinite(nextZoom) || Math.abs(nextZoom - currentZoom) < 0.05) return

  chart.setOption({
    geo: {
      center: center(),
      zoom: nextZoom
    }
  })
}

function geoOption(): echarts.EChartsCoreOption {
  const box = bounding()
  const offsets = collisionOffsets()
  const series = GROUPS.map((group) => {
    const data = props.points
      .filter((point) => point.kind === group.kind)
      .map((point) => ({
        name: point.name,
        value: [point.lng, point.lat, point.day],
        point,
        symbolOffset: offsets.get(point.key) ?? [0, 0],
        symbolSize: props.selectedKey === point.key ? 21 : 17,
        itemStyle: { color: group.color }
      }))
    return {
      name: `${group.kind} ${data.length}`,
      type: 'scatter',
      coordinateSystem: 'geo',
      itemStyle: {
        color: group.color,
        borderColor: '#fff',
        borderWidth: 1.6,
        shadowBlur: 7,
        shadowColor: 'rgba(15,23,42,0.38)'
      },
      emphasis: {
        scale: 1.25,
        label: { show: true, position: 'right', formatter: '{b}', color: '#0f172a' }
      },
      label: {
        show: true,
        position: 'inside',
        formatter: (params: { value?: Array<number | string> }) => String(params.value?.[2] ?? ''),
        color: '#fff',
        fontSize: 10,
        fontWeight: 700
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
    fitGeoView(instance)
    let width = container.value.clientWidth
    resizeObserver = new ResizeObserver(() => {
      const el = container.value
      if (!el) return
      instance.resize()
      // 容器从 0 宽变有宽时（右栏刚展开），经纬度框还按 0 尺寸算过，得整份 option 重下一遍
      if (width === 0 && el.clientWidth > 0) {
        instance.setOption(geoOption(), true)
        fitGeoView(instance)
      }
      width = el.clientWidth
    })
    resizeObserver.observe(container.value)
    return
  }
  geoChart.value.setOption(geoOption(), true)
  fitGeoView(geoChart.value)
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

watch(
  () => props.points,
  () => {
    fitViewOnNextDraw = true
    void render()
  },
  { deep: true, immediate: true }
)

/* 选中态只影响圆点大小：重画一遍覆盖物比改单点 DOM 更省心，点位数量也就十几个 */
watch(
  () => props.selectedKey,
  () => {
    if (mode.value === 'amap' && amapNs && amapMap) drawOverlays(amapNs)
  }
)

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  geoChart.value?.dispose()
  geoChart.value = null
  amapOverlays = []
  amapMap?.destroy()
  amapMap = null
  amapNs = null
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
    <p v-if="mode === 'loading'" class="trip-map__hint" :style="{ height: height }">地图加载中…</p>
    <div
      v-else-if="mode === 'empty'"
      class="trip-map__empty"
      :style="{
        height: height,
        backgroundImage: `url(${tripMapLandscape})`
      }"
    >
      <p class="trip-map__hint">
        这版行程里还没有带经纬度的点。生成一版新行程后，景点、餐厅、酒店会按三种颜色落到这里。
      </p>
    </div>
  </div>
</template>

<style scoped>
.trip-map {
  position: relative;
  border: 1px solid rgba(186, 230, 253, 0.72);
  border-radius: 16px;
  background: linear-gradient(180deg, rgba(240, 249, 255, 0.78), rgba(255, 255, 255, 0.42));
  overflow: hidden;
}

.trip-map__canvas {
  width: 100%;
}

.trip-map__empty {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  padding: 18px 16px;
  background-color: #eef8ff;
  background-position: center;
  background-size: cover;
  background-repeat: no-repeat;
}

.trip-map__empty::before {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(
    180deg,
    rgba(239, 248, 255, 0.08) 0%,
    rgba(239, 248, 255, 0.34) 42%,
    rgba(239, 248, 255, 0.9) 100%
  );
  pointer-events: none;
}

.trip-map__hint {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 0;
  padding: 0 8px;
  color: #52677d;
  font-size: 12px;
  line-height: 1.7;
  text-align: center;
}
</style>
