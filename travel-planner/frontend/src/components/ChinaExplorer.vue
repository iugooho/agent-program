<script setup lang="ts">
import { MapChart } from 'echarts/charts'
import { TooltipComponent } from 'echarts/components'
import * as echarts from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import type { CallbackDataParams } from 'echarts/types/dist/shared'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

import {
  buildExplorerPlanPrompt,
  EXPLORER_ATTRACTIONS,
  EXPLORER_REGIONS,
  regionOf,
  shortProvinceName,
  type ExplorerAttraction,
  type RegionId
} from '@/data/chinaExplorer'
import { copyText } from '@/features/planner/export'
import { enterDwell, leaveDwell, trackClick, trackFavorite, trackShare } from '@/telemetry/track'
import { attractionTargetOf } from '@/telemetry/userEvents'
import { isFavorite, toggleFavorite } from '@/utils/favorites'

echarts.use([MapChart, TooltipComponent, CanvasRenderer])

const emit = defineEmits<{
  plan: [prompt: string]
}>()

interface GeoFeature {
  properties?: { name?: string }
}

interface GeoCollection {
  features?: GeoFeature[]
}

const DAY_OPTIONS = ['3天2晚', '4天3晚', '5天4晚', '7天6晚']
const STYLE_OPTIONS = ['经典必游', '自然秘境', '人文慢读', '亲子轻松', '美食漫游']
const NUMBER_WORDS = ['一', '二', '三', '四', '五', '六', '七', '八']

let mapRegistered = false

const route = useRoute()
const initialAttraction =
  typeof route.query.poi === 'string'
    ? EXPLORER_ATTRACTIONS.find((item) => item.id === route.query.poi)
    : undefined

const activeRegionId = ref<RegionId>(initialAttraction?.regionId ?? 'north')
const selectedId = ref(initialAttraction?.id ?? 'forbidden-city')
const selectedDays = ref('4天3晚')
const selectedStyle = ref('经典必游')
const mapStatus = ref<'loading' | 'ready' | 'error'>('loading')
const mapNotice = ref('')
const chartElement = ref<HTMLDivElement | null>(null)
const sharedId = ref('')
const actionNotice = ref('')

let chart: echarts.ECharts | null = null
let resizeObserver: ResizeObserver | null = null
let mapFeatures: GeoFeature[] = []
let noticeTimer = 0
let actionTimer = 0
let shareTimer = 0

const activeRegionIndex = computed(() =>
  EXPLORER_REGIONS.findIndex((item) => item.id === activeRegionId.value)
)
const activeRegion = computed(() => regionOf(activeRegionId.value))
const regionAttractions = computed(() =>
  EXPLORER_ATTRACTIONS.filter((item) => item.regionId === activeRegionId.value)
)
const selectedAttraction = computed(
  () =>
    EXPLORER_ATTRACTIONS.find((item) => item.id === selectedId.value) ??
    regionAttractions.value[0] ??
    EXPLORER_ATTRACTIONS[0]
)

const aiPrompt = computed(() => {
  return buildExplorerPlanPrompt(selectedAttraction.value, selectedDays.value, selectedStyle.value)
})
const isCurrentFavorite = computed(() =>
  isFavorite(attractionTargetOf(selectedAttraction.value).targetId)
)

function regionCount(id: RegionId): number {
  return EXPLORER_ATTRACTIONS.filter((item) => item.regionId === id).length
}

function attrCount(province: string): number {
  return EXPLORER_ATTRACTIONS.filter((item) => item.province === province).length
}

function selectRegion(id: RegionId): void {
  if (activeRegionId.value === id) return
  leaveDwell()
  activeRegionId.value = id
  const first = EXPLORER_ATTRACTIONS.find((item) => item.regionId === id)
  if (first) selectedId.value = first.id
  mapNotice.value = ''
  const region = EXPLORER_REGIONS.find((item) => item.id === id)
  trackClick({
    targetType: 'PAGE',
    targetId: `home:map:region:${id}`.slice(0, 64),
    targetName: `地图分区 · ${region?.name ?? ''}`.slice(0, 200)
  })
}

function selectAttraction(item: ExplorerAttraction): void {
  selectedId.value = item.id
  activeRegionId.value = item.regionId
  mapNotice.value = ''
}

/** 用户主动点选地图省份或景点卡：记一次 CLICK，并把停留计时切到这个景点。 */
function openAttraction(item: ExplorerAttraction): void {
  const target = attractionTargetOf(item)
  const same = selectedAttraction.value.id === item.id && activeRegionId.value === item.regionId
  selectAttraction(item)
  trackClick(target)
  if (!same) {
    enterDwell(target)
    sharedId.value = ''
    actionNotice.value = ''
  }
}

function toggleFavoriteAttraction(): void {
  const item = selectedAttraction.value
  const added = toggleFavorite({
    id: attractionTargetOf(item).targetId,
    title: item.name,
    category: 'attraction',
    city: item.city,
    imageUrl: item.image
  })
  if (added) {
    trackFavorite(attractionTargetOf(item))
  }
  showAction(added ? `已收藏「${item.name}」` : `已取消收藏「${item.name}」`)
}

/** 分享的是首页地图直达链接；接收方打开后会自动选中这个景点。 */
async function shareAttraction(): Promise<void> {
  const item = selectedAttraction.value
  const link = `${window.location.origin}/?section=map&poi=${encodeURIComponent(item.id)}`
  const copied = await copyText(link)
  if (!copied) {
    showAction('复制链接失败，请手动复制地址栏链接')
    return
  }
  sharedId.value = item.id
  window.clearTimeout(shareTimer)
  shareTimer = window.setTimeout(() => {
    sharedId.value = ''
  }, 2600)
  trackShare(attractionTargetOf(item))
  showAction(`「${item.name}」的分享链接已复制`)
}

function showAction(message: string): void {
  actionNotice.value = message
  window.clearTimeout(actionTimer)
  actionTimer = window.setTimeout(() => {
    actionNotice.value = ''
  }, 2600)
}

function showNotice(message: string): void {
  mapNotice.value = message
  window.clearTimeout(noticeTimer)
  noticeTimer = window.setTimeout(() => {
    mapNotice.value = ''
  }, 2800)
}

function askAi(): void {
  emit('plan', aiPrompt.value)
}

function buildMapOption(): echarts.EChartsCoreOption {
  const region = activeRegion.value
  const current = selectedAttraction.value
  const activeProvinces = new Set(regionAttractions.value.map((item) => item.province))
  const data = mapFeatures.flatMap((feature) => {
    const fullName = feature.properties?.name
    if (!fullName) return []
    const short = shortProvinceName(fullName)
    const count = attrCount(short)
    const inRegion = activeProvinces.has(short)
    const isSelected = short === current.province
    let areaColor = 'rgba(10, 39, 47, 0.94)'
    let borderColor = 'rgba(133, 203, 194, 0.2)'
    if (count > 0) {
      areaColor = inRegion ? region.soft : 'rgba(25, 80, 78, 0.86)'
      borderColor = inRegion ? region.tone : 'rgba(134, 217, 202, 0.36)'
    }
    if (isSelected) {
      areaColor = region.tone
      borderColor = '#fff4d7'
    }
    return [
      {
        name: fullName,
        value: count,
        itemStyle: {
          areaColor,
          borderColor,
          borderWidth: isSelected ? 1.4 : 0.75,
          shadowBlur: isSelected ? 22 : 0,
          shadowColor: isSelected ? region.soft : 'transparent'
        }
      }
    ]
  })

  return {
    animation: !window.matchMedia('(prefers-reduced-motion: reduce)').matches,
    animationDuration: 600,
    animationDurationUpdate: 420,
    animationEasingUpdate: 'cubicOut',
    tooltip: {
      trigger: 'item',
      confine: true,
      backgroundColor: 'rgba(4, 22, 28, 0.96)',
      borderColor: 'rgba(255, 218, 163, 0.32)',
      borderWidth: 1,
      padding: [10, 13],
      textStyle: { color: '#f8f1e3', fontSize: 12 },
      extraCssText: 'border-radius:12px;box-shadow:0 18px 44px -18px rgba(0,0,0,.85);',
      formatter: (params: CallbackDataParams) => {
        const short = shortProvinceName(String(params.name))
        const count = attrCount(short)
        return count > 0
          ? `<b style="color:#ffe0a3;font-size:13px">${short}</b><br/><span style="color:#cfe3d9">本期精选 ${count} 处目的地 · 点击查看</span>`
          : `<b style="color:#e2ede7">${short}</b><br/><span style="color:#9db6ae">本期精选暂未收录 · 可探索其他点亮省份</span>`
      }
    },
    series: [
      {
        name: '中国旅行灵感',
        type: 'map',
        map: 'china',
        roam: false,
        selectedMode: false,
        zoom: 1.14,
        top: 24,
        bottom: 20,
        left: '4%',
        right: '4%',
        label: { show: false },
        itemStyle: {
          areaColor: 'rgba(10, 39, 47, 0.94)',
          borderColor: 'rgba(133, 203, 194, 0.22)',
          borderWidth: 0.8
        },
        emphasis: {
          label: {
            show: true,
            color: '#fdf5e5',
            fontSize: 11,
            fontWeight: 600,
            formatter: '{b}'
          },
          itemStyle: {
            areaColor: '#1f6c69',
            borderColor: '#ffe0a3',
            borderWidth: 1.1,
            shadowBlur: 16,
            shadowColor: 'rgba(255, 205, 139, 0.38)'
          }
        },
        data
      }
    ]
  }
}

function renderMap(): void {
  if (!chart) return
  chart.setOption(buildMapOption(), { notMerge: true })
}

function handleProvinceClick(params: CallbackDataParams): void {
  if (params.componentType !== 'series') return
  const short = shortProvinceName(String(params.name))
  const found = EXPLORER_ATTRACTIONS.find((item) => item.province === short)
  if (found) {
    openAttraction(found)
    return
  }
  showNotice(`${short}的本期精选还在路上，先看看地图上已点亮的省份吧`)
}

async function initializeMap(): Promise<void> {
  try {
    const response = await fetch('/geo/china.json')
    if (!response.ok) throw new Error(`geo ${response.status}`)
    const geo = (await response.json()) as GeoCollection & Parameters<typeof echarts.registerMap>[1]
    mapFeatures = geo.features ?? []
    if (!mapRegistered) {
      echarts.registerMap('china', geo)
      mapRegistered = true
    }
    if (!chartElement.value) return
    chart = echarts.init(chartElement.value, undefined, { renderer: 'canvas' })
    chart.on('click', handleProvinceClick)
    mapStatus.value = 'ready'
    renderMap()
    if (typeof ResizeObserver !== 'undefined') {
      resizeObserver = new ResizeObserver(() => {
        requestAnimationFrame(() => chart?.resize())
      })
      resizeObserver.observe(chartElement.value)
    }
  } catch {
    mapStatus.value = 'error'
  }
}

watch([selectedAttraction, activeRegionId], () => {
  if (mapStatus.value === 'ready') renderMap()
})

onMounted(() => {
  void initializeMap()
})

onBeforeUnmount(() => {
  leaveDwell()
  window.clearTimeout(noticeTimer)
  window.clearTimeout(actionTimer)
  window.clearTimeout(shareTimer)
  resizeObserver?.disconnect()
  resizeObserver = null
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div class="explorer">
    <div class="explorer__glow explorer__glow--one" aria-hidden="true"></div>
    <div class="explorer__glow explorer__glow--two" aria-hidden="true"></div>

    <div class="explorer__inner">
      <header class="explorer__head">
        <p class="explorer__kicker"><span></span> CHINA · CURATED JOURNEYS <span></span></p>
        <h2 id="explorer-title">山河为卷，<em>向美而行</em></h2>
        <p class="explorer__lead">
          从雪域高原到东海之滨，点亮一方土地，遇见值得专程出发的风景。<br />
          选一处心动目的地，再让小风把向往编排成可以出发的行程。
        </p>
        <div class="explorer__stats" aria-label="精选数据">
          <span><strong>8</strong><small>大地理分区</small></span>
          <i aria-hidden="true"></i>
          <span><strong>16</strong><small>处精选目的地</small></span>
          <i aria-hidden="true"></i>
          <span><strong>AI</strong><small>专属行程编排</small></span>
        </div>
      </header>

      <nav class="region-tabs" aria-label="选择中国地理分区">
        <button
          v-for="(region, index) in EXPLORER_REGIONS"
          :key="region.id"
          type="button"
          class="region-tab"
          :class="{ 'is-active': activeRegionId === region.id }"
          :style="{ '--region-tone': region.tone }"
          :aria-pressed="activeRegionId === region.id"
          @click="selectRegion(region.id)"
        >
          <small>0{{ index + 1 }}</small>
          <strong>{{ region.name }}</strong>
          <em>{{ regionCount(region.id) }} 处</em>
        </button>
      </nav>

      <div class="explorer__stage">
        <section class="map-card" aria-labelledby="map-heading">
          <header class="map-card__head">
            <div>
              <p>TRAVEL INSPIRATION MAP</p>
              <h3 id="map-heading">中国 · 旅行灵感分布</h3>
            </div>
            <span class="map-card__live"
              ><i aria-hidden="true"></i>本期精选 · {{ EXPLORER_ATTRACTIONS.length }} 处</span
            >
          </header>

          <div class="map-stage">
            <div
              ref="chartElement"
              class="map-canvas"
              role="img"
              aria-label="中国省级旅行灵感地图：点亮省份可点击，右侧会显示对应代表景点"
            ></div>

            <div v-if="mapStatus === 'loading'" class="map-state" role="status">
              <span class="map-state__compass" aria-hidden="true"></span>
              <strong>正在展开山河长卷</strong>
              <small>加载中国地图与精选目的地</small>
            </div>
            <div v-else-if="mapStatus === 'error'" class="map-state" role="alert">
              <strong>地图暂时没有展开</strong>
              <small>右侧与下方仍可探索 {{ activeRegion.name }} 的精选目的地</small>
            </div>
          </div>

          <footer class="map-card__foot">
            <span><i class="legend-dot legend-dot--bright" aria-hidden="true"></i>当前选中</span>
            <span
              ><i class="legend-dot legend-dot--active" aria-hidden="true"></i
              >{{ activeRegion.name }}精选</span
            >
            <span><i class="legend-dot legend-dot--muted" aria-hidden="true"></i>其他已收录</span>
            <small>点击地图上的点亮省份，认识一处风景</small>
          </footer>
          <Transition name="notice">
            <p v-if="mapNotice" class="map-notice" role="status">{{ mapNotice }}</p>
          </Transition>
        </section>

        <Transition name="dossier" mode="out-in">
          <article
            :key="selectedAttraction.id"
            class="dossier"
            :style="{ '--region-tone': activeRegion.tone, '--region-soft': activeRegion.soft }"
            aria-live="polite"
          >
            <div class="dossier__media">
              <img
                :src="selectedAttraction.image"
                :alt="`${selectedAttraction.name}实景照片`"
                width="1200"
                height="800"
                loading="eager"
                decoding="async"
              />
              <div class="dossier__shade" aria-hidden="true"></div>
              <div class="dossier__topline">
                <span class="dossier__location">
                  <svg
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.7"
                    aria-hidden="true"
                  >
                    <path d="M12 21s7-5.7 7-11.2A7 7 0 1 0 5 9.8C5 15.3 12 21 12 21Z" />
                    <circle cx="12" cy="9.8" r="2.4" />
                  </svg>
                  {{ selectedAttraction.province }} · {{ selectedAttraction.city }}
                </span>
                <span class="dossier__theme">{{ selectedAttraction.theme }}</span>
              </div>
              <div class="dossier__title">
                <p>{{ selectedAttraction.en }}</p>
                <h3>{{ selectedAttraction.name }}</h3>
                <span>{{ selectedAttraction.tagline }}</span>
              </div>
              <span class="dossier__corner" aria-hidden="true"
                >0{{
                  EXPLORER_ATTRACTIONS.findIndex((item) => item.id === selectedAttraction.id) + 1
                }}</span
              >
            </div>

            <div class="dossier__body">
              <div class="dossier__intro">
                <span class="dossier__quote" aria-hidden="true">“</span>
                <p>{{ selectedAttraction.summary }}</p>
              </div>

              <div class="dossier__tags" aria-label="目的地亮点">
                <span v-for="tag in selectedAttraction.highlights" :key="tag">{{ tag }}</span>
              </div>

              <dl class="dossier__facts">
                <div>
                  <dt>最佳时节</dt>
                  <dd>{{ selectedAttraction.bestSeason }}</dd>
                </div>
                <div>
                  <dt>建议停留</dt>
                  <dd>{{ selectedAttraction.suggestedDays }}</dd>
                </div>
                <div>
                  <dt>旅行主题</dt>
                  <dd>{{ selectedAttraction.theme }}</dd>
                </div>
              </dl>

              <div class="dossier__actions" aria-label="收藏与分享">
                <button
                  type="button"
                  class="dossier__action dossier__action--favorite"
                  :class="{ 'is-active': isCurrentFavorite }"
                  :aria-pressed="isCurrentFavorite"
                  :title="isCurrentFavorite ? '取消收藏' : '收藏这个目的地'"
                  @click="toggleFavoriteAttraction"
                >
                  <svg
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.7"
                    aria-hidden="true"
                  >
                    <path
                      d="M12 20.1 4.9 13.4a4.5 4.5 0 0 1 0-6.5 4.8 4.8 0 0 1 7.1 0 4.8 4.8 0 0 1 7.1 0 4.5 4.5 0 0 1 0 6.5L12 20.1Z"
                      stroke-linejoin="round"
                    />
                  </svg>
                  <span>{{ isCurrentFavorite ? '已收藏' : '收藏' }}</span>
                </button>
                <button
                  type="button"
                  class="dossier__action"
                  :class="{ 'is-copied': sharedId === selectedAttraction.id }"
                  title="复制这个景点的分享链接"
                  @click="shareAttraction"
                >
                  <svg
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.7"
                    aria-hidden="true"
                  >
                    <circle cx="18" cy="5" r="2.6" />
                    <circle cx="6" cy="12" r="2.6" />
                    <circle cx="18" cy="19" r="2.6" />
                    <path d="m8.3 10.7 7.4-4.3M8.3 13.3l7.4 4.3" stroke-linecap="round" />
                  </svg>
                  <span>{{ sharedId === selectedAttraction.id ? '链接已复制' : '分享' }}</span>
                </button>
                <span class="dossier__action-note" role="status">{{ actionNotice }}</span>
              </div>

              <section class="ai-composer" aria-labelledby="ai-composer-title">
                <header>
                  <span class="ai-composer__mark" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
                      <path
                        d="m12 2.8 1.9 5.2 5.2 1.9-5.2 1.9-1.9 5.2-1.9-5.2L4.9 9.9l5.2-1.9L12 2.8Z"
                        stroke-linejoin="round"
                      />
                      <path
                        d="m18.6 15 .8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8.8-2.2Z"
                        stroke-linejoin="round"
                      />
                    </svg>
                  </span>
                  <div>
                    <h4 id="ai-composer-title">让小风为这里编一段行程</h4>
                    <p>带着「{{ selectedAttraction.name }}」直接问 AI，可继续补充出发地与预算。</p>
                  </div>
                </header>

                <div class="ai-composer__field">
                  <span>旅行时长</span>
                  <div class="option-chips">
                    <button
                      v-for="days in DAY_OPTIONS"
                      :key="days"
                      type="button"
                      :class="{ 'is-active': selectedDays === days }"
                      :aria-pressed="selectedDays === days"
                      @click="selectedDays = days"
                    >
                      {{ days }}
                    </button>
                  </div>
                </div>
                <div class="ai-composer__field">
                  <span>旅行偏好</span>
                  <div class="option-chips">
                    <button
                      v-for="style in STYLE_OPTIONS"
                      :key="style"
                      type="button"
                      :class="{ 'is-active': selectedStyle === style }"
                      :aria-pressed="selectedStyle === style"
                      @click="selectedStyle = style"
                    >
                      {{ style }}
                    </button>
                  </div>
                </div>

                <button type="button" class="ai-composer__go" @click="askAi">
                  <span class="ai-composer__go-copy">
                    <small>问 AI 行程规划</small>
                    <strong
                      >{{ selectedAttraction.name }} · {{ selectedDays }} ·
                      {{ selectedStyle }}</strong
                    >
                  </span>
                  <svg
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.8"
                    aria-hidden="true"
                  >
                    <path
                      d="M5 12h13M13 7l5 5-5 5"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                  </svg>
                </button>
              </section>
            </div>
          </article>
        </Transition>
      </div>

      <section class="roam-board" :aria-labelledby="`roam-${activeRegion.id}`">
        <header class="roam-board__head">
          <div>
            <p>{{ activeRegion.en }} · {{ NUMBER_WORDS[activeRegionIndex] }}方风物</p>
            <h3 :id="`roam-${activeRegion.id}`">
              {{ activeRegion.name }}精选 <span>{{ activeRegion.tagline }}</span>
            </h3>
            <p class="roam-board__desc">{{ activeRegion.description }}</p>
          </div>
          <span class="roam-board__count"
            ><strong>0{{ activeRegionIndex + 1 }}</strong
            ><small>/ 08</small></span
          >
        </header>

        <div class="place-grid">
          <button
            v-for="item in regionAttractions"
            :key="item.id"
            type="button"
            class="place-card"
            :class="{ 'is-selected': selectedAttraction.id === item.id }"
            :style="{ '--region-tone': activeRegion.tone }"
            :aria-pressed="selectedAttraction.id === item.id"
            @click="openAttraction(item)"
          >
            <span class="place-card__media">
              <img
                :src="item.image"
                alt=""
                width="1200"
                height="800"
                loading="lazy"
                decoding="async"
              />
              <span class="place-card__theme">{{ item.theme }}</span>
              <span class="place-card__select" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                  <path d="m5 12.5 4.3 4.3L19 7" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
            </span>
            <span class="place-card__copy">
              <small>{{ item.province }} · {{ item.city }}</small>
              <strong>{{ item.name }}</strong>
              <em>{{ item.tagline }}</em>
              <span class="place-card__more">
                {{ selectedAttraction.id === item.id ? '正在阅览资料卡' : '查看资料卡与行程' }}
                <svg
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  aria-hidden="true"
                >
                  <path d="M5 12h13M13 7l5 5-5 5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
            </span>
          </button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.explorer {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  padding: clamp(70px, 8vw, 112px) clamp(18px, 4vw, 58px) clamp(64px, 7vw, 104px);
  color: #f8f1e3;
  background: linear-gradient(180deg, #031218 0%, #04191e 22%, #04171c 72%, #030f15 100%);
}

.explorer::before {
  position: absolute;
  inset: 0;
  z-index: -2;
  background-image:
    linear-gradient(rgba(147, 217, 205, 0.035) 1px, transparent 1px),
    linear-gradient(90deg, rgba(147, 217, 205, 0.035) 1px, transparent 1px);
  background-size: 52px 52px;
  content: '';
  -webkit-mask-image: radial-gradient(72% 60% at 50% 36%, #000 10%, transparent 90%);
  mask-image: radial-gradient(72% 60% at 50% 36%, #000 10%, transparent 90%);
  pointer-events: none;
}

.explorer::after {
  position: absolute;
  top: 0;
  right: 0;
  left: 0;
  z-index: -1;
  height: 240px;
  background: linear-gradient(180deg, rgba(3, 18, 24, 0.96), rgba(4, 25, 30, 0.4) 46%, transparent);
  content: '';
  pointer-events: none;
}

.explorer__glow {
  position: absolute;
  z-index: -1;
  border-radius: 50%;
  pointer-events: none;
}

.explorer__glow--one {
  top: 5%;
  left: -15%;
  width: 65vw;
  height: 65vw;
  background: radial-gradient(
    circle,
    rgba(32, 154, 140, 0.2),
    rgba(32, 154, 140, 0.06) 38%,
    transparent 68%
  );
}

.explorer__glow--two {
  right: -18%;
  bottom: -10%;
  width: 60vw;
  height: 60vw;
  background: radial-gradient(
    circle,
    rgba(233, 150, 85, 0.14),
    rgba(233, 150, 85, 0.045) 38%,
    transparent 68%
  );
}

.explorer__inner {
  width: min(1380px, 100%);
  margin: 0 auto;
}

.explorer__head {
  max-width: 850px;
  margin: 0 auto 36px;
  text-align: center;
}

.explorer__kicker {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  margin: 0 0 17px;
  color: rgba(255, 221, 167, 0.76);
  font-family: 'Aptos', 'Segoe UI', sans-serif;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.26em;
}

.explorer__kicker span {
  width: 28px;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(255, 220, 165, 0.65));
}

.explorer__kicker span:last-child {
  background: linear-gradient(90deg, rgba(255, 220, 165, 0.65), transparent);
}

.explorer__head h2 {
  margin: 0;
  color: #fff7e8;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', 'SimSun', serif;
  font-size: clamp(36px, 4.6vw, 62px);
  font-weight: 400;
  letter-spacing: 0.08em;
  line-height: 1.24;
  text-shadow: 0 12px 40px rgba(0, 0, 0, 0.45);
}

.explorer__head h2 em {
  color: transparent;
  background: linear-gradient(115deg, #fff0d0 4%, #ffd590 46%, #f1b36e 82%);
  background-clip: text;
  -webkit-background-clip: text;
  font-style: normal;
  -webkit-text-fill-color: transparent;
}

.explorer__lead {
  margin: 19px auto 0;
  color: rgba(218, 235, 228, 0.66);
  font-size: 14px;
  letter-spacing: 0.035em;
  line-height: 1.95;
}

.explorer__stats {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: clamp(16px, 2.7vw, 32px);
  margin-top: 25px;
  padding: 11px 24px;
  border: 1px solid rgba(255, 227, 181, 0.13);
  border-radius: 18px;
  background: rgba(7, 31, 37, 0.42);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.055);
}

.explorer__stats span {
  display: inline-flex;
  align-items: baseline;
  gap: 7px;
}

.explorer__stats strong {
  color: #ffe0a3;
  font-family: 'Georgia', 'Times New Roman', serif;
  font-size: 20px;
  font-weight: 500;
  letter-spacing: 0.03em;
}

.explorer__stats small {
  color: rgba(218, 234, 227, 0.58);
  font-size: 11px;
  letter-spacing: 0.08em;
}

.explorer__stats > i {
  width: 1px;
  height: 19px;
  background: linear-gradient(180deg, transparent, rgba(255, 223, 174, 0.25), transparent);
}

.region-tabs {
  display: flex;
  justify-content: center;
  gap: 8px;
  max-width: 100%;
  margin: 0 auto 22px;
  padding: 6px;
  overflow-x: auto;
  border: 1px solid rgba(255, 226, 178, 0.12);
  border-radius: 23px;
  background: rgba(5, 27, 33, 0.62);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.055),
    0 20px 48px -28px rgba(0, 0, 0, 0.82);
  scrollbar-width: none;
}

.region-tabs::-webkit-scrollbar {
  display: none;
}

.region-tab {
  position: relative;
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 8px;
  padding: 10px 15px;
  border: 1px solid transparent;
  border-radius: 17px;
  background: transparent;
  color: rgba(220, 235, 228, 0.62);
  font-family: inherit;
  cursor: pointer;
  transition:
    color 0.28s ease,
    background 0.28s ease,
    border-color 0.28s ease,
    transform 0.28s cubic-bezier(0.22, 1, 0.36, 1);
}

.region-tab small {
  color: rgba(255, 222, 169, 0.42);
  font-family: 'Georgia', serif;
  font-size: 9px;
  letter-spacing: 0.06em;
}

.region-tab strong {
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

.region-tab em {
  padding: 2px 6px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.055);
  color: rgba(216, 233, 225, 0.46);
  font-size: 9px;
  font-style: normal;
  letter-spacing: 0.03em;
}

.region-tab:hover {
  border-color: rgba(255, 229, 186, 0.14);
  background: rgba(255, 255, 255, 0.045);
  color: #fff2db;
  transform: translateY(-1px);
}

.region-tab.is-active {
  border-color: rgba(255, 239, 205, 0.44);
  background: linear-gradient(128deg, #ffe4b6, #f2bc7c 72%, #e8a867);
  color: #082129;
  box-shadow:
    0 11px 26px -12px rgba(244, 172, 96, 0.72),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
}

.region-tab.is-active small {
  color: rgba(8, 33, 41, 0.58);
}

.region-tab.is-active em {
  background: rgba(8, 33, 41, 0.1);
  color: rgba(8, 33, 41, 0.68);
}

.explorer__stage {
  display: grid;
  grid-template-columns: minmax(0, 1.06fr) minmax(410px, 0.94fr);
  gap: 20px;
  align-items: stretch;
}

.map-card,
.dossier {
  border: 1px solid rgba(255, 229, 187, 0.14);
  background: linear-gradient(150deg, rgba(10, 41, 47, 0.72), rgba(4, 22, 29, 0.58));
  box-shadow:
    0 34px 76px -40px rgba(0, 0, 0, 0.92),
    inset 0 1px 0 rgba(255, 246, 229, 0.1);
  -webkit-backdrop-filter: blur(14px) saturate(118%);
  backdrop-filter: blur(14px) saturate(118%);
}

.map-card {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
  border-radius: 30px;
}

.map-card::before {
  position: absolute;
  top: 0;
  right: 18%;
  left: 18%;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(255, 224, 174, 0.64), transparent);
  content: '';
}

.map-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 24px 27px 2px;
}

.map-card__head p {
  margin: 0 0 5px;
  color: rgba(255, 222, 169, 0.55);
  font-size: 9px;
  font-weight: 600;
  letter-spacing: 0.21em;
}

.map-card__head h3 {
  margin: 0;
  color: #fbf2e0;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 21px;
  font-weight: 500;
  letter-spacing: 0.05em;
}

.map-card__live {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 6px 11px;
  border: 1px solid rgba(127, 228, 212, 0.16);
  border-radius: 999px;
  background: rgba(68, 193, 178, 0.09);
  color: rgba(171, 235, 224, 0.86);
  font-size: 10px;
  letter-spacing: 0.05em;
  white-space: nowrap;
}

.map-card__live i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #70e3d4;
  box-shadow: 0 0 9px rgba(112, 227, 212, 0.8);
}

.map-stage {
  position: relative;
  flex: 1;
  min-height: 480px;
  margin: 4px 12px 0;
}

.map-stage::before {
  position: absolute;
  top: 52%;
  left: 50%;
  width: min(72%, 520px);
  aspect-ratio: 1.7;
  border-radius: 50%;
  background: radial-gradient(
    ellipse,
    rgba(57, 193, 173, 0.12),
    rgba(57, 193, 173, 0.035) 48%,
    transparent 70%
  );
  content: '';
  pointer-events: none;
  transform: translate(-50%, -50%);
}

.map-canvas {
  position: relative;
  z-index: 1;
  width: 100%;
  height: 100%;
  min-height: 480px;
}

.map-state {
  position: absolute;
  inset: 0;
  z-index: 2;
  display: grid;
  align-content: center;
  justify-items: center;
  gap: 9px;
  color: rgba(225, 239, 232, 0.68);
  text-align: center;
}

.map-state strong {
  color: #f8edd8;
  font-family: 'STZhongsong', 'Songti SC', serif;
  font-size: 19px;
  font-weight: 500;
  letter-spacing: 0.08em;
}

.map-state small {
  color: rgba(199, 224, 216, 0.46);
  font-size: 11px;
  letter-spacing: 0.08em;
}

.map-state__compass {
  width: 38px;
  height: 38px;
  margin-bottom: 5px;
  border: 1px solid rgba(255, 222, 166, 0.46);
  border-radius: 50%;
  box-shadow: inset 0 0 14px rgba(90, 220, 200, 0.2);
}

.map-card__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 15px;
  padding: 15px 27px 21px;
  border-top: 1px solid rgba(168, 222, 210, 0.085);
  color: rgba(217, 234, 226, 0.56);
  font-size: 10px;
  letter-spacing: 0.04em;
}

.map-card__foot > span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.map-card__foot small {
  margin-left: auto;
  color: rgba(255, 222, 169, 0.48);
  font-size: 10px;
  letter-spacing: 0.02em;
}

.legend-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

.legend-dot--bright {
  background: #ffd798;
  box-shadow: 0 0 7px rgba(255, 197, 123, 0.56);
}

.legend-dot--active {
  background: #65d7c7;
}

.legend-dot--muted {
  background: #1c5857;
  box-shadow: inset 0 0 0 1px rgba(143, 221, 207, 0.38);
}

.map-notice {
  position: absolute;
  bottom: 66px;
  left: 50%;
  z-index: 4;
  width: max-content;
  max-width: 88%;
  margin: 0;
  padding: 9px 15px;
  border: 1px solid rgba(255, 221, 163, 0.22);
  border-radius: 999px;
  background: rgba(3, 20, 26, 0.94);
  box-shadow: 0 14px 32px -14px rgba(0, 0, 0, 0.8);
  color: #ffe1af;
  font-size: 11px;
  text-align: center;
  transform: translateX(-50%);
}

.dossier {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
  border-radius: 30px;
}

.dossier__media {
  position: relative;
  min-height: 278px;
  flex: 1 1 278px;
  overflow: hidden;
  background: #0b2930;
}

.dossier__media > img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center;
  transition: transform 1.4s cubic-bezier(0.22, 1, 0.36, 1);
}

.dossier:hover .dossier__media > img {
  transform: scale(1.035);
}

.dossier__shade {
  position: absolute;
  inset: 0;
  background:
    linear-gradient(
      180deg,
      rgba(2, 14, 19, 0.42) 0%,
      transparent 30%,
      transparent 44%,
      rgba(3, 20, 26, 0.96) 100%
    ),
    linear-gradient(90deg, rgba(2, 17, 22, 0.28), transparent 55%);
}

.dossier__topline {
  position: absolute;
  top: 18px;
  right: 20px;
  left: 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.dossier__location,
.dossier__theme {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 11px;
  border: 1px solid rgba(255, 244, 222, 0.24);
  border-radius: 999px;
  background: rgba(3, 20, 25, 0.48);
  color: #fff2d9;
  font-size: 11px;
  font-weight: 500;
  letter-spacing: 0.05em;
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
}

.dossier__location svg {
  width: 13px;
  height: 13px;
  color: var(--region-tone);
}

.dossier__theme {
  border-color: color-mix(in srgb, var(--region-tone) 42%, transparent);
  color: var(--region-tone);
}

.dossier__title {
  position: absolute;
  right: 24px;
  bottom: 19px;
  left: 25px;
}

.dossier__title p {
  margin: 0 0 5px;
  color: var(--region-tone);
  font-family: 'Georgia', serif;
  font-size: 9px;
  font-weight: 400;
  letter-spacing: 0.22em;
}

.dossier__title h3 {
  margin: 0;
  color: #fff9eb;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: clamp(29px, 2.7vw, 39px);
  font-weight: 500;
  letter-spacing: 0.08em;
  line-height: 1.2;
  text-shadow: 0 4px 24px rgba(0, 0, 0, 0.62);
}

.dossier__title > span {
  display: block;
  margin-top: 7px;
  color: rgba(244, 240, 222, 0.8);
  font-size: 12px;
  letter-spacing: 0.07em;
}

.dossier__corner {
  position: absolute;
  top: 21px;
  left: 50%;
  color: rgba(255, 247, 230, 0.2);
  font-family: 'Georgia', serif;
  font-size: 46px;
  font-style: italic;
  letter-spacing: -0.05em;
  line-height: 1;
  pointer-events: none;
  transform: translateX(-50%);
}

.dossier__body {
  display: grid;
  gap: 14px;
  padding: 19px 24px 22px;
}

.dossier__intro {
  position: relative;
  padding-left: 18px;
}

.dossier__intro p {
  margin: 0;
  color: rgba(224, 236, 228, 0.76);
  font-size: 12.5px;
  letter-spacing: 0.015em;
  line-height: 1.86;
}

.dossier__quote {
  position: absolute;
  top: -5px;
  left: 0;
  color: var(--region-tone);
  font-family: 'Georgia', serif;
  font-size: 27px;
  line-height: 1;
  opacity: 0.72;
}

.dossier__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  padding-left: 18px;
}

.dossier__tags span {
  padding: 4px 9px;
  border: 1px solid color-mix(in srgb, var(--region-tone) 26%, transparent);
  border-radius: 999px;
  background: color-mix(in srgb, var(--region-tone) 8%, transparent);
  color: var(--region-tone);
  font-size: 10px;
  letter-spacing: 0.04em;
}

.dossier__facts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
}

.dossier__facts div {
  min-width: 0;
  padding: 9px 11px;
  border: 1px solid rgba(167, 218, 205, 0.1);
  border-radius: 12px;
  background: rgba(2, 18, 24, 0.28);
}

.dossier__facts dt {
  margin-bottom: 4px;
  color: rgba(210, 229, 221, 0.44);
  font-size: 9px;
  letter-spacing: 0.09em;
}

.dossier__facts dd {
  margin: 0;
  overflow: hidden;
  color: #f3ecda;
  font-size: 11px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dossier__actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-height: 34px;
}

.dossier__action {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 6px 12px;
  border: 1px solid rgba(148, 212, 201, 0.18);
  border-radius: 999px;
  background: rgba(3, 25, 32, 0.52);
  color: rgba(223, 239, 230, 0.78);
  font: inherit;
  font-size: 11px;
  letter-spacing: 0.035em;
  cursor: pointer;
  transition:
    color 0.22s ease,
    border-color 0.22s ease,
    background 0.22s ease,
    transform 0.22s ease;
}

.dossier__action svg {
  width: 15px;
  height: 15px;
  transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
}

.dossier__action:hover {
  border-color: rgba(255, 220, 160, 0.36);
  background: rgba(59, 151, 139, 0.18);
  color: #ffe0a3;
  transform: translateY(-1px);
}

.dossier__action--favorite.is-active {
  border-color: rgba(255, 177, 167, 0.38);
  background: rgba(180, 67, 85, 0.18);
  color: #ffc1b8;
}

.dossier__action--favorite.is-active svg {
  fill: currentColor;
  transform: scale(1.06);
}

.dossier__action.is-copied {
  border-color: rgba(128, 226, 207, 0.4);
  background: rgba(48, 169, 149, 0.18);
  color: #9ef3e1;
}

.dossier__action-note {
  min-width: 0;
  color: rgba(206, 232, 221, 0.64);
  font-size: 10px;
  line-height: 1.5;
}

.ai-composer {
  padding: 15px;
  border: 1px solid rgba(255, 223, 173, 0.17);
  border-radius: 18px;
  background:
    linear-gradient(130deg, rgba(255, 208, 141, 0.075), rgba(83, 207, 190, 0.045)),
    rgba(3, 20, 26, 0.4);
  box-shadow: inset 0 1px 0 rgba(255, 248, 228, 0.065);
}

.ai-composer > header {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.ai-composer__mark {
  display: grid;
  flex: 0 0 auto;
  width: 34px;
  height: 34px;
  place-items: center;
  border: 1px solid rgba(255, 228, 183, 0.3);
  border-radius: 11px;
  background: linear-gradient(145deg, rgba(255, 223, 166, 0.16), rgba(255, 182, 107, 0.08));
  color: #ffe0a6;
}

.ai-composer__mark svg {
  width: 20px;
  height: 20px;
}

.ai-composer h4 {
  margin: 0 0 3px;
  color: #fff1d5;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 15px;
  font-weight: 500;
  letter-spacing: 0.06em;
}

.ai-composer header p {
  margin: 0;
  color: rgba(213, 231, 222, 0.54);
  font-size: 10px;
  line-height: 1.55;
}

.ai-composer__field {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 8px;
}

.ai-composer__field > span {
  flex: 0 0 auto;
  padding-top: 5px;
  color: rgba(255, 221, 164, 0.62);
  font-size: 10px;
  letter-spacing: 0.05em;
  white-space: nowrap;
}

.option-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.option-chips button {
  padding: 4px 8px;
  border: 1px solid rgba(172, 220, 210, 0.13);
  border-radius: 8px;
  background: rgba(3, 22, 28, 0.34);
  color: rgba(218, 234, 226, 0.6);
  font-family: inherit;
  font-size: 10px;
  cursor: pointer;
  transition:
    color 0.22s ease,
    border-color 0.22s ease,
    background 0.22s ease;
}

.option-chips button:hover {
  border-color: rgba(255, 224, 174, 0.35);
  color: #fff1d9;
}

.option-chips button.is-active {
  border-color: color-mix(in srgb, var(--region-tone) 48%, transparent);
  background: color-mix(in srgb, var(--region-tone) 16%, transparent);
  color: var(--region-tone);
  font-weight: 600;
}

.ai-composer__go {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  width: 100%;
  margin-top: 5px;
  padding: 10px 13px 10px 16px;
  border: 1px solid rgba(255, 247, 225, 0.56);
  border-radius: 13px;
  background: linear-gradient(125deg, #ffe5b8 0%, #f7c681 52%, #e8a35f 100%);
  color: #082128;
  font-family: inherit;
  text-align: left;
  box-shadow:
    0 14px 28px -15px rgba(241, 164, 90, 0.86),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  cursor: pointer;
  transition:
    transform 0.28s cubic-bezier(0.22, 1, 0.36, 1),
    box-shadow 0.28s ease,
    filter 0.28s ease;
}

.ai-composer__go:hover {
  filter: brightness(1.055);
  box-shadow:
    0 18px 34px -15px rgba(241, 164, 90, 0.98),
    inset 0 1px 0 rgba(255, 255, 255, 0.64);
  transform: translateY(-2px);
}

.ai-composer__go:active {
  transform: translateY(0) scale(0.992);
}

.ai-composer__go-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.ai-composer__go-copy small {
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.15em;
  opacity: 0.62;
}

.ai-composer__go-copy strong {
  overflow: hidden;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.025em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-composer__go > svg {
  flex: 0 0 auto;
  width: 19px;
  height: 19px;
  transition: transform 0.28s ease;
}

.ai-composer__go:hover > svg {
  transform: translateX(3px);
}

.roam-board {
  margin-top: 22px;
  padding: 27px 29px 30px;
  border: 1px solid rgba(255, 229, 187, 0.11);
  border-radius: 30px;
  background: linear-gradient(145deg, rgba(7, 35, 41, 0.54), rgba(3, 20, 26, 0.34));
  box-shadow: inset 0 1px 0 rgba(255, 246, 229, 0.06);
}

.roam-board__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 19px;
}

.roam-board__head > div > p:first-child {
  margin: 0 0 6px;
  color: rgba(255, 220, 163, 0.6);
  font-size: 9px;
  font-weight: 600;
  letter-spacing: 0.2em;
}

.roam-board__head h3 {
  margin: 0;
  color: #fbf2e0;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 23px;
  font-weight: 500;
  letter-spacing: 0.05em;
}

.roam-board__head h3 span {
  margin-left: 12px;
  color: rgba(228, 236, 224, 0.46);
  font-family: inherit;
  font-size: 12px;
  font-weight: 400;
  letter-spacing: 0.12em;
}

.roam-board__desc {
  max-width: 790px;
  margin: 9px 0 0;
  color: rgba(209, 230, 222, 0.58);
  font-size: 12px;
  letter-spacing: 0.025em;
  line-height: 1.8;
}

.roam-board__count {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: baseline;
  color: #ffd99a;
}

.roam-board__count strong {
  font-family: 'Georgia', serif;
  font-size: 37px;
  font-weight: 400;
  letter-spacing: -0.03em;
}

.roam-board__count small {
  margin-left: 4px;
  color: rgba(226, 235, 220, 0.38);
  font-family: 'Georgia', serif;
  font-size: 12px;
}

.place-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 13px;
}

.place-card {
  display: flex;
  min-width: 0;
  gap: 13px;
  padding: 9px;
  border: 1px solid rgba(176, 223, 211, 0.105);
  border-radius: 19px;
  background: rgba(5, 29, 35, 0.5);
  color: inherit;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    transform 0.34s cubic-bezier(0.22, 1, 0.36, 1),
    border-color 0.28s ease,
    background 0.28s ease,
    box-shadow 0.3s ease;
}

.place-card:hover {
  border-color: color-mix(in srgb, var(--region-tone) 38%, transparent);
  background: rgba(9, 42, 46, 0.6);
  box-shadow: 0 20px 36px -26px rgba(0, 0, 0, 0.9);
  transform: translate3d(0, -3px, 0);
}

.place-card.is-selected {
  border-color: color-mix(in srgb, var(--region-tone) 55%, transparent);
  background: linear-gradient(
    125deg,
    color-mix(in srgb, var(--region-tone) 12%, transparent),
    rgba(5, 29, 35, 0.58)
  );
  box-shadow:
    0 20px 40px -25px rgba(0, 0, 0, 0.9),
    inset 0 1px 0 rgba(255, 249, 235, 0.09);
}

.place-card__media {
  position: relative;
  flex: 0 0 auto;
  width: 103px;
  height: 112px;
  overflow: hidden;
  border-radius: 13px;
  background: #0b2930;
}

.place-card__media > img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 0.65s cubic-bezier(0.22, 1, 0.36, 1);
}

.place-card:hover .place-card__media > img {
  transform: scale(1.07);
}

.place-card__media::after {
  position: absolute;
  inset: 0;
  background: linear-gradient(180deg, transparent 46%, rgba(3, 18, 24, 0.7));
  content: '';
  pointer-events: none;
}

.place-card__theme {
  position: absolute;
  bottom: 7px;
  left: 7px;
  z-index: 1;
  padding: 3px 6px;
  border-radius: 6px;
  background: rgba(4, 23, 29, 0.65);
  color: rgba(255, 237, 207, 0.88);
  font-size: 8px;
  letter-spacing: 0.04em;
  -webkit-backdrop-filter: blur(5px);
  backdrop-filter: blur(5px);
}

.place-card__select {
  position: absolute;
  top: 6px;
  right: 6px;
  z-index: 1;
  display: grid;
  width: 19px;
  height: 19px;
  place-items: center;
  border-radius: 50%;
  background: var(--region-tone);
  color: #062127;
  opacity: 0;
  transform: scale(0.6);
  transition:
    opacity 0.25s ease,
    transform 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}

.place-card__select svg {
  width: 12px;
  height: 12px;
}

.place-card.is-selected .place-card__select {
  opacity: 1;
  transform: scale(1);
}

.place-card__copy {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  padding: 4px 3px 2px 0;
}

.place-card__copy small {
  margin-bottom: 3px;
  color: var(--region-tone);
  font-size: 9px;
  letter-spacing: 0.1em;
  opacity: 0.8;
}

.place-card__copy strong {
  overflow: hidden;
  color: #fbf2e0;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 17px;
  font-weight: 500;
  letter-spacing: 0.035em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.place-card__copy em {
  display: -webkit-box;
  margin-top: 5px;
  overflow: hidden;
  color: rgba(216, 233, 225, 0.54);
  font-size: 10.5px;
  font-style: normal;
  line-height: 1.6;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.place-card__more {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: auto;
  padding-top: 6px;
  color: color-mix(in srgb, var(--region-tone) 80%, #fff 20%);
  font-size: 9.5px;
  letter-spacing: 0.04em;
}

.place-card__more svg {
  width: 12px;
  height: 12px;
  transition: transform 0.25s ease;
}

.place-card:hover .place-card__more svg {
  transform: translateX(3px);
}

.dossier-enter-active {
  transition:
    opacity 0.38s ease,
    transform 0.48s cubic-bezier(0.22, 1, 0.36, 1);
}

.dossier-leave-active {
  transition:
    opacity 0.16s ease,
    transform 0.16s ease;
}

.dossier-enter-from {
  opacity: 0;
  transform: translate3d(0, 12px, 0) scale(0.994);
}

.dossier-leave-to {
  opacity: 0;
  transform: translate3d(0, -5px, 0);
}

.notice-enter-active,
.notice-leave-active {
  transition:
    opacity 0.24s ease,
    transform 0.3s cubic-bezier(0.22, 1, 0.36, 1);
}

.notice-enter-from,
.notice-leave-to {
  opacity: 0;
  transform: translate3d(0, 7px, 0);
}

@media (max-width: 1120px) {
  .explorer__stage {
    grid-template-columns: minmax(0, 1fr) minmax(370px, 0.86fr);
  }

  .map-stage {
    min-height: 450px;
  }

  .map-canvas {
    min-height: 450px;
  }

  .dossier__facts {
    grid-template-columns: 1fr 1fr;
  }

  .dossier__facts div:last-child {
    display: none;
  }
}

@media (max-width: 960px) {
  .explorer__stage {
    grid-template-columns: 1fr;
  }

  .map-stage,
  .map-canvas {
    height: 480px;
  }

  .dossier__media {
    flex-basis: 310px;
  }

  .dossier__facts {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .dossier__facts div:last-child {
    display: block;
  }

  .region-tabs {
    flex-wrap: wrap;
    justify-content: flex-start;
    overflow-x: visible;
  }
}

@media (max-width: 680px) {
  .explorer {
    padding: 65px 14px 66px;
  }

  .explorer__head {
    margin-bottom: 27px;
  }

  .explorer__head h2 {
    font-size: 34px;
    letter-spacing: 0.04em;
  }

  .explorer__lead {
    font-size: 12.5px;
    line-height: 1.85;
  }

  .explorer__stats {
    gap: 12px;
    padding: 9px 13px;
  }

  .explorer__stats strong {
    font-size: 17px;
  }

  .explorer__stats small {
    font-size: 9px;
  }

  .region-tabs {
    margin-right: -2px;
    margin-left: -2px;
    border-radius: 19px;
  }

  .region-tab {
    gap: 6px;
    padding: 9px 11px;
    border-radius: 14px;
  }

  .region-tab strong {
    font-size: 13px;
  }

  .region-tab em {
    display: none;
  }

  .map-card,
  .dossier,
  .roam-board {
    border-radius: 23px;
  }

  .map-card__head {
    padding: 19px 18px 0;
  }

  .map-card__head h3 {
    font-size: 18px;
  }

  .map-card__live {
    padding: 5px 8px;
    font-size: 9px;
  }

  .map-stage {
    min-height: 350px;
    margin: 1px 2px 0;
  }

  .map-canvas {
    height: 350px;
    min-height: 350px;
  }

  .map-card__foot {
    gap: 11px;
    padding: 13px 18px 17px;
    font-size: 9px;
  }

  .map-card__foot small {
    flex-basis: 100%;
    margin-left: 0;
  }

  .dossier__media {
    min-height: 248px;
    flex-basis: 248px;
  }

  .dossier__title {
    right: 19px;
    left: 19px;
  }

  .dossier__title h3 {
    font-size: 30px;
  }

  .dossier__corner {
    display: none;
  }

  .dossier__body {
    gap: 13px;
    padding: 17px 17px 18px;
  }

  .dossier__tags {
    padding-left: 0;
  }

  .dossier__facts {
    grid-template-columns: 1fr 1fr;
  }

  .dossier__facts div:last-child {
    display: none;
  }

  .ai-composer {
    padding: 13px;
  }

  .ai-composer__field {
    display: block;
  }

  .ai-composer__field > span {
    display: block;
    margin-bottom: 6px;
    padding-top: 0;
  }

  .roam-board {
    padding: 22px 15px 17px;
  }

  .roam-board__head {
    align-items: flex-start;
    margin-bottom: 16px;
  }

  .roam-board__head h3 {
    font-size: 20px;
  }

  .roam-board__head h3 span {
    display: block;
    margin: 5px 0 0;
  }

  .roam-board__count {
    display: none;
  }

  .place-grid {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .dossier-enter-active,
  .dossier-leave-active,
  .notice-enter-active,
  .notice-leave-active,
  .dossier__media > img,
  .place-card,
  .place-card__media > img {
    transition: none;
  }
}
</style>
