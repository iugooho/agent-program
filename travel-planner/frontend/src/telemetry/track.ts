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

/**
 * 记录一次检索。
 *
 * <p>检索词本身就是最强的意图信号：搜「成都 火锅」却一条没点，也说明她想吃辣。
 * targetId 存检索词，targetType 用 KEYWORD，画像里就会长出一条「关键词」类兴趣。</p>
 *
 * @param keyword 用户提交的检索词
 * @param category 当时的类别（attraction / restaurant / hotel / all）
 */
export function trackSearch(keyword: string, category: string): void {
  const term = keyword.trim().slice(0, 60)
  if (!term) {
    return
  }
  // 类别放在 targetName，画像页面能直接看到「搜火锅（餐厅）」
  track({
    type: 'SEARCH',
    targetType: 'KEYWORD',
    targetId: term,
    targetName: categoryLabel(category)
  })
}

function categoryLabel(category: string): string {
  const labels: Record<string, string> = {
    attraction: '景点',
    restaurant: '餐厅',
    hotel: '酒店',
    all: '全部'
  }
  return labels[category] ?? category
}

/** 安装全局冲刷钩子，应用启动时调用一次即可。 */
export function installTelemetry(): void {
  if (installed || typeof window === 'undefined') {
    return
  }
  installed = true
  window.addEventListener('pagehide', () => {
    // 用户直接关标签页时，正在计时的对象也要结算，否则这次停留整段丢失
    leaveDwell()
    void flush()
  })
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      leaveDwell()
      void flush()
    }
  })
}

/** 低于这个时长的停留不记：误触、滑过去、秒关，都会把画像拉脏。 */
const MIN_DWELL_MS = 1_000

/** 当前正在计时的对象，同一时刻只允许一个。 */
let dwellTarget: TrackTarget | null = null
let dwellStartedAt = 0

/**
 * 开始给某个对象计时。
 *
 * <p>切换对象时先结算上一个：从「点开 A」到「点开 B」这段，算在 A 头上。</p>
 */
export function enterDwell(target: TrackTarget): void {
  leaveDwell()
  dwellTarget = target
  dwellStartedAt = Date.now()
}

/** 结算当前计时并上报停留时长。 */
export function leaveDwell(): void {
  if (!dwellTarget) {
    return
  }
  const target = dwellTarget
  const elapsed = Date.now() - dwellStartedAt
  dwellTarget = null
  dwellStartedAt = 0
  if (elapsed < MIN_DWELL_MS) {
    return
  }
  trackDwell(target, elapsed)
}

/** 仅供测试重置内部状态。 */
export function resetTelemetryForTest(): void {
  cancelTimer()
  queue = []
  dwellTarget = null
  dwellStartedAt = 0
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
