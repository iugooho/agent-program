import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { PortraitApiError, fetchProfile, fetchRecentEvents } from '@/api/portrait'
import type { TrackedEvent } from '@/api/portrait'
import type { EventView, ProfileResponse } from '@/api/schema'
import { flush, track } from '@/telemetry/track'

function readableError(error: unknown): string {
  if (error instanceof PortraitApiError) {
    return error.message
  }
  return error instanceof Error ? error.message : '画像加载失败'
}

/** 用户画像状态：画像快照、最近行为与演示用的即时埋点。 */
export const usePortraitStore = defineStore('portrait', () => {
  const profile = ref<ProfileResponse | null>(null)
  const events = ref<EventView[]>([])
  const loading = ref(false)
  const error = ref('')

  const tags = computed(() => profile.value?.tags ?? [])
  const behaviors = computed(() => profile.value?.behaviors ?? [])
  const totalEvents = computed(() => profile.value?.totalEvents ?? 0)
  const recent7dEvents = computed(() => profile.value?.recent7dEvents ?? 0)
  const maxBehavior = computed(() =>
    behaviors.value.reduce((max, item) => Math.max(max, item.count ?? 0), 1)
  )

  /**
   * 拉取画像与最近行为。
   *
   * @param silent 后台轮询不切加载态，临时失败保留上次成功数据，不闪错误条。
   */
  async function load(silent = false): Promise<void> {
    if (!silent) {
      loading.value = true
    }
    try {
      const [snapshot, recent] = await Promise.all([fetchProfile(), fetchRecentEvents(20)])
      profile.value = snapshot
      events.value = recent
      error.value = ''
    } catch (reason: unknown) {
      if (!silent) {
        error.value = readableError(reason)
      }
    } finally {
      if (!silent) {
        loading.value = false
      }
    }
  }

  /** 演示用：把一条行为放进采集队列，立即冲刷并刷新画像。 */
  async function recordOne(event: TrackedEvent): Promise<void> {
    track(event)
    await flush()
    await load()
  }

  function dismissError(): void {
    error.value = ''
  }

  return {
    profile,
    events,
    loading,
    error,
    tags,
    behaviors,
    totalEvents,
    recent7dEvents,
    maxBehavior,
    load,
    recordOne,
    dismissError
  }
})
