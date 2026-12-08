<script setup lang="ts">
/**
 * 地图点详情卡：点图上一个圆点，这里出这个点的实景图、时间、花费、地址、电话和备注。
 *
 * 图片和评分来自高德的 POI 详情（后端 /api/v1/map/poi 代理，key 不外泄）；
 * 成稿本身已经带了时间、费用、地址、备注，所以就算 POI 查不到图，卡片也不会是空的。
 */

import { computed, ref, watch } from 'vue'

import { fetchPoiDetail, type PoiDetail } from '../api'
import type { MapPoint } from './TripMap.vue'

const props = defineProps<{ point: MapPoint }>()

const detail = ref<PoiDetail | null>(null)
const loading = ref(false)
const imageIndex = ref(0)
const imageBroken = ref(false)

const KIND_COLOR: Record<MapPoint['kind'], string> = {
  景点: '#2563eb',
  餐饮: '#f97316',
  住宿: '#10b981'
}

const color = computed(() => KIND_COLOR[props.point.kind])

/** 时间行：早中晚 + 起止 + 时长，缺什么就少写什么。 */
const timeText = computed(() => {
  const { start, end, durationMin, slot } = props.point
  const range = start && end ? `${start}–${end}` : start || ''
  const bits = [slot, range, durationMin ? `${durationMin} 分钟` : ''].filter(Boolean)
  return bits.join(' · ')
})

/**
 * 营业时间行：成稿里常把同一段时间抄两遍（"06:30-22:30 06:30-22:30 09:00-18:00"），
 * 去个重再显示。成稿没写就退回高德刚查回来的那份。
 */
const hours = computed(() => {
  const raw = (props.point.openTime || detail.value?.openTime || '').trim()
  if (!raw) return ''
  const seen: string[] = []
  raw.split(/[\s、,，;；]+/).forEach((piece) => {
    if (piece && !seen.includes(piece)) seen.push(piece)
  })
  return seen.join('、')
})

/** 备注：成稿常把"开放 xx-xx；"塞在开头，跟上门的营业时间重复，有营业时间时就去掉这一截。 */
const noteText = computed(() => {
  const note = (props.point.note ?? '').trim()
  if (!note) return ''
  if (!hours.value) return note
  return note.replace(/^(开放|营业)[^；]*；/, '').trim()
})

const photos = computed(() => detail.value?.photos ?? [])
const currentPhoto = computed(() => photos.value[imageIndex.value] ?? '')

function showPreviousPhoto(): void {
  imageIndex.value = (imageIndex.value - 1 + photos.value.length) % photos.value.length
  imageBroken.value = false
}

function showNextPhoto(): void {
  imageIndex.value = (imageIndex.value + 1) % photos.value.length
  imageBroken.value = false
}

watch(
  () => props.point.key,
  async () => {
    detail.value = null
    imageIndex.value = 0
    imageBroken.value = false
    if (!props.point.poiId) return
    loading.value = true
    try {
      const result = await fetchPoiDetail(props.point.poiId)
      // 期间又点了别的点，就把这次结果丢掉
      if (result.poiId === props.point.poiId) detail.value = result
    } catch {
      detail.value = null
    } finally {
      loading.value = false
    }
  },
  { immediate: true }
)
</script>

<template>
  <article class="poi-card" data-testid="planner-poi-card">
    <div class="poi-photo" :style="{ '--kind': color }">
      <img
        v-if="currentPhoto && !imageBroken"
        :src="currentPhoto"
        :alt="point.name"
        loading="lazy"
        referrerpolicy="no-referrer"
        @error="imageBroken = true"
      />
      <div v-else class="poi-photo__empty">
        <span class="poi-photo__badge">{{ point.kind }}</span>
        <span>{{ loading ? '图片加载中…' : '暂无实景图' }}</span>
      </div>
      <button
        v-if="photos.length > 1"
        type="button"
        class="poi-photo__nav poi-photo__nav--prev"
        title="上一张"
        @click="showPreviousPhoto"
      >
        ‹
      </button>
      <button
        v-if="photos.length > 1"
        type="button"
        class="poi-photo__nav poi-photo__nav--next"
        title="下一张"
        @click="showNextPhoto"
      >
        ›
      </button>
    </div>

    <div class="poi-body">
      <div class="poi-head">
        <h3>{{ point.name }}</h3>
        <span class="poi-tag" :style="{ color, borderColor: color }">{{ point.kind }}</span>
      </div>

      <div class="poi-meta">
        <span class="poi-day">第 {{ point.day }} 天</span>
        <span v-if="timeText">{{ timeText }}</span>
        <span v-if="point.cost">¥{{ Math.round(point.cost) }}</span>
        <span v-if="detail?.rating">评分 {{ detail.rating }}</span>
      </div>

      <p v-if="point.address || detail?.address" class="poi-line">
        📍 {{ point.address || detail?.address }}
      </p>
      <p v-if="hours" class="poi-line">🕘 {{ hours }}</p>
      <p v-if="point.tel || detail?.tel" class="poi-line">☎ {{ point.tel || detail?.tel }}</p>
      <p v-if="point.transfer" class="poi-line">🚕 {{ point.transfer }}</p>
      <p v-if="noteText" class="poi-note">{{ noteText }}</p>

      <p v-if="loading" class="poi-loading">正在查实景图与评分…</p>
    </div>
  </article>
</template>

<style scoped>
.poi-card {
  overflow: hidden;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #fff;
}

.poi-photo {
  position: relative;
  height: 132px;
  background: linear-gradient(135deg, color-mix(in srgb, var(--kind) 12%, #fff), #f1f5f9);
}

.poi-photo img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.poi-photo__empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 100%;
  color: #94a3b8;
  font-size: 11px;
}

.poi-photo__badge {
  padding: 2px 9px;
  border: 1px solid currentcolor;
  border-radius: 999px;
  color: var(--kind);
  font-size: 11px;
  font-weight: 700;
}

.poi-photo__nav {
  position: absolute;
  top: 50%;
  width: 22px;
  height: 22px;
  margin-top: -11px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: rgba(15, 23, 42, 0.45);
  color: #fff;
  font-size: 14px;
  line-height: 22px;
  cursor: pointer;
}

.poi-photo__nav--prev {
  left: 6px;
}

.poi-photo__nav--next {
  right: 6px;
}

.poi-body {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 9px 11px 11px;
}

.poi-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.poi-head h3 {
  margin: 0;
  color: #0f172a;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.4;
}

.poi-tag {
  flex: none;
  padding: 1px 6px;
  border: 1px solid currentcolor;
  border-radius: 6px;
  font-size: 10px;
}

.poi-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 8px;
  color: #64748b;
  font-size: 11px;
}

.poi-day {
  color: #0f172a;
  font-weight: 600;
}

.poi-line {
  margin: 0;
  color: #475569;
  font-size: 11px;
  line-height: 1.6;
}

.poi-note {
  margin: 2px 0 0;
  padding-top: 6px;
  border-top: 1px dashed #e2e8f0;
  color: #64748b;
  font-size: 11px;
  line-height: 1.7;
}

.poi-loading {
  margin: 0;
  color: #94a3b8;
  font-size: 11px;
}
</style>
