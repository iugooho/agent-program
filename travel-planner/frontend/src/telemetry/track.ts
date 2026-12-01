import { submitEvents, type TrackedEvent } from '@/api/portrait'

/** 队列达到该条数立即上报，避免一次请求过大。 */
const MAX_BATCH = 10
/** 空闲多久后自动上报。 */
const FLUSH_DELAY_MS = 5_000

/** 埋点对象：画像按对象聚合兴趣。 */
export interface TrackTarget {
  /** ATTRACTION / HOTEL / ITINERARY / PAGE */
  targetType: string
  targetId: string
  targetName?: string
}

let queue: TrackedEvent[] = []
let timer: number | null = null
let installed = false

/**
 * 记录一条行为事件。
 *
 * <p>事件先进入内存队列，达到批量上限或空闲 5 秒后上报，
 * 页面隐藏/卸载时也会强制冲刷，避免用户关页面时丢数据。</p>
 */
export function track(event: TrackedEvent): void {
  queue.push(event)
  if (queue.length >= MAX_BATCH) {
    void flush()
    return
  }
  schedule()
}

/** 立即上报队列里的事件。 */
export async function flush(): Promise<void> {
  cancelTimer()
  if (queue.length === 0) {
    return
  }
  const batch = queue
  queue = []
  try {
    await submitEvents(batch)
  } catch {
    // 埋点失败不能影响业务操作，直接丢弃这一批，避免死循环重试。
  }
}

/** 记录点击。 */
export function trackClick(target: TrackTarget): void {
  track(event('CLICK', target))
}

/** 记录点赞。 */
export function trackLike(target: TrackTarget): void {
  track(event('LIKE', target))
}

/** 记录收藏。 */
export function trackFavorite(target: TrackTarget): void {
  track(event('FAVORITE', target))
}

/** 记录分享。 */
export function trackShare(target: TrackTarget): void {
  track(event('SHARE', target))
}

/** 记录停留时长，单位毫秒。 */
export function trackDwell(target: TrackTarget, dwellMs: number): void {
  track({ ...event('DWELL', target), dwellMs: Math.max(0, Math.round(dwellMs)) })
}

/** 记录页面浏览。 */
export function trackPageView(pageKey: string, pageName: string): void {
  track(event('VIEW', { targetType: 'PAGE', targetId: pageKey, targetName: pageName }))
}

/** 安装全局冲刷钩子，应用启动时调用一次即可。 */
export function installTelemetry(): void {
  if (installed || typeof window === 'undefined') {
    return
  }
  installed = true
  window.addEventListener('pagehide', () => {
    void flush()
  })
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      void flush()
    }
  })
}

/** 仅供测试重置内部状态。 */
export function resetTelemetryForTest(): void {
  cancelTimer()
  queue = []
}

function event(type: string, target: TrackTarget): TrackedEvent {
  return {
    type,
    targetType: target.targetType,
    targetId: target.targetId,
    targetName: target.targetName,
    clientTime: new Date().toISOString()
  }
}

function schedule(): void {
  if (timer !== null) {
    return
  }
  timer = window.setTimeout(() => {
    timer = null
    void flush()
  }, FLUSH_DELAY_MS)
}

function cancelTimer(): void {
  if (timer !== null) {
    window.clearTimeout(timer)
    timer = null
  }
}
