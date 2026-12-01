<script setup lang="ts">
/**
 * 用户画像分组看板：按最近活跃程度把有埋点的用户分成高频活跃 / 活跃 / 沉默 / 流失四档。
 *
 * 口径与后端一致：窗口内（默认 90 天）有埋点的用户才参与统计，
 * 7 天内活跃且事件数达到门槛算高频活跃，30 天内没活跃算流失。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchUserSegments, type UserSegment, type UserSegmentOverview } from '@/api/stats'

const overview = ref<UserSegmentOverview | null>(null)
const loading = ref(true)
const refreshing = ref(false)
const errorText = ref('')
const updatedAt = ref('')

/** 分组条形按最大占比归一，避免全是一个小数时条形短得看不见。 */
const maxShare = computed(() => Math.max(1, ...segments.value.map((item) => item.share)))

const segments = computed<UserSegment[]>(() => overview.value?.segments ?? [])

const totalUsers = computed(() => overview.value?.totalUsers ?? 0)

const windowDays = computed(() => overview.value?.windowDays ?? 90)

/** 每个分组的色调：越活跃越深，一眼能分出梯队。 */
const TONE: Record<string, string> = {
  HEAVY_ACTIVE: 'heavy',
  ACTIVE: 'active',
  SILENT: 'silent',
  CHURNED: 'churned'
}

function toneOf(segment: string): string {
  return TONE[segment] ?? 'silent'
}

function percentOf(segment: UserSegment): string {
  return `${segment.share.toFixed(1)}%`
}

function timeNow(): string {
  const now = new Date()
  const pad = (value: number): string => value.toString().padStart(2, '0')
  return `${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`
}

async function load(silent = false): Promise<void> {
  if (silent) {
    refreshing.value = true
  } else {
    loading.value = true
  }
  errorText.value = ''
  try {
    overview.value = await fetchUserSegments()
    updatedAt.value = timeNow()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '画像分组加载失败'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <section class="segments-page">
    <header class="intro">
      <p class="eyebrow">USER SEGMENTS</p>
      <h1>用户画像分组</h1>
      <p>
        只看近 {{ windowDays }} 天内有埋点的用户：7 天内活跃且事件数达到门槛的算高频活跃， 30
        天内没有活跃的算流失。分母随窗口滚动，历史埋点被清理后不会继续算流失。
      </p>
    </header>

    <div class="toolbar">
      <div class="toolbar__total">
        <span class="label">参与分组用户</span>
        <strong>{{ totalUsers }}</strong>
      </div>
      <div class="toolbar__meta">
        <span v-if="updatedAt">更新于 {{ updatedAt }}</span>
        <button type="button" :disabled="loading || refreshing" @click="load(true)">
          {{ refreshing ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </div>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">加载失败</span>
      <span>{{ errorText }}</span>
    </p>

    <p v-if="loading" class="hint">正在计算分组…</p>

    <p v-else-if="totalUsers === 0" class="hint">
      窗口内还没有任何用户埋点，分组会在有真实访问后自动出现。
    </p>

    <ul v-else class="segment-list">
      <li
        v-for="item in segments"
        :key="item.segment"
        class="segment"
        :class="`segment--${toneOf(item.segment)}`"
      >
        <div class="segment__head">
          <span class="segment__name">{{ item.label }}</span>
          <span class="segment__share">{{ percentOf(item) }}</span>
        </div>
        <div class="segment__bar">
          <i :style="{ width: `${Math.min(100, (item.share / maxShare) * 100)}%` }" />
        </div>
        <div class="segment__foot">
          <span>{{ item.userCount }} 人</span>
          <span>人均 {{ item.avgEventCount.toFixed(1) }} 次事件</span>
          <span>累计 {{ item.eventCount }} 次</span>
        </div>
      </li>
    </ul>

    <footer class="foot">
      分组来自 stats_event 埋点表，按 user_id 聚合最近活跃时间与事件量； 口径可在后端
      application.yml 的 app.stats.segment 下调整。
    </footer>
  </section>
</template>

<style scoped>
.segments-page {
  display: grid;
  gap: 20px;
  max-width: 960px;
  margin: 0 auto;
  padding: 8px 0 32px;
}

.intro {
  max-width: 760px;
}

.eyebrow {
  margin: 0 0 8px;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.14em;
}

h1 {
  margin: 0;
  color: #0f172a;
  font-size: 28px;
}

.intro > p:last-child {
  margin: 10px 0 0;
  color: #64748b;
  line-height: 1.75;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 20px;
  border: 1px solid #dbe3ef;
  background: #fff;
}

.toolbar__total {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.toolbar__total strong {
  color: #1e3a8a;
  font-size: 26px;
}

.label {
  color: #64748b;
  font-size: 13px;
}

.toolbar__meta {
  display: flex;
  align-items: center;
  gap: 14px;
  color: #94a3b8;
  font-size: 13px;
}

.toolbar button {
  padding: 8px 16px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  cursor: pointer;
}

.toolbar button:disabled {
  cursor: wait;
  opacity: 0.6;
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

.hint {
  margin: 0;
  padding: 28px 20px;
  border: 1px dashed #cbd5e1;
  background: #f8fafc;
  color: #64748b;
  text-align: center;
}

.segment-list {
  display: grid;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.segment {
  display: grid;
  gap: 10px;
  padding: 18px 20px;
  border: 1px solid #dbe3ef;
  background: #fff;
}

.segment__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.segment__name {
  color: #0f172a;
  font-size: 16px;
  font-weight: 700;
}

.segment__share {
  color: #1e3a8a;
  font-size: 20px;
  font-weight: 700;
}

.segment__bar {
  height: 8px;
  background: #eef2f7;
}

.segment__bar i {
  display: block;
  height: 100%;
  background: #1d4ed8;
  transition: width 0.3s ease;
}

.segment--heavy .segment__bar i {
  background: #1e3a8a;
}

.segment--active .segment__bar i {
  background: #2563eb;
}

.segment--silent .segment__bar i {
  background: #60a5fa;
}

.segment--churned .segment__bar i {
  background: #cbd5e1;
}

.segment__foot {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  color: #64748b;
  font-size: 13px;
}

.foot {
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.7;
}
</style>
