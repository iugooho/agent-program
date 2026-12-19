import type { ExplorerAttraction } from '@/data/chinaExplorer'
import { trackClick, type TrackTarget } from '@/telemetry/track'

export const EXPLORER_TARGET_PREFIX = 'explorer:'

/** 地图精选景点使用带命名空间的稳定 id，避免与旧检索结果的数字主键相撞。 */
export function attractionTargetOf(item: Pick<ExplorerAttraction, 'id' | 'name'>): TrackTarget {
  return {
    targetType: 'ATTRACTION',
    targetId: `${EXPLORER_TARGET_PREFIX}${item.id}`.slice(0, 64),
    targetName: item.name.slice(0, 200)
  }
}

/** 用户真正发出一次行程请求（手输、首页示例、地图带入都会走 Planner 的 send）。 */
export function trackPlanSubmitted(tripId: string, prompt: string): void {
  const summary = prompt.trim().replace(/\s+/g, ' ')
  const label = summary.length > 80 ? `${summary.slice(0, 80)}…` : summary
  trackClick({
    targetType: 'ITINERARY',
    targetId: tripId.slice(0, 64),
    targetName: `规划：${label || '行程构想'}`.slice(0, 200)
  })
}

/** 规划成稿里展开地图点位时的兴趣对象：三类 POI 分开聚合。 */
export function planPointTargetOf(point: {
  kind: string
  name: string
  poiId?: string
}): TrackTarget | null {
  const types: Record<string, string> = {
    景点: 'ATTRACTION',
    餐饮: 'RESTAURANT',
    住宿: 'HOTEL'
  }
  const targetType = types[point.kind]
  if (!targetType) return null
  const name = point.name
    .trim()
    .replace(/^(午餐|晚餐|早餐)[：:]\s*/, '')
    .slice(0, 200)
  if (!name) return null
  const id = point.poiId?.trim() || name
  return {
    targetType,
    targetId: `itinerary:${id}`.slice(0, 64),
    targetName: name
  }
}
