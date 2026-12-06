/**
 * 图谱的统一配色与尺寸规则。画布、图例、详情侧栏都从这里取，
 * 免得一个页面里"景点是绿的、另一个列表里是蓝的"。
 */

/** 节点类型 → 颜色。 */
export const TYPE_COLORS: Record<string, string> = {
  景点: '#22c55e',
  餐饮: '#f97316',
  住宿: '#8b5cf6',
  地点: '#3b82f6',
  城市: '#0ea5e9',
  区县: '#38bdf8',
  村落: '#14b8a6',
  活动: '#ec4899',
  交通方式: '#64748b',
  季节时段: '#eab308',
  未归类: '#94a3b8'
}

/** 命中/点亮用的高亮色。 */
export const LIT_COLOR = '#f59e0b'

/** 类型取色，没登记的类型统一走灰蓝。 */
export function colorOf(type: string | null | undefined): string {
  if (!type) {
    return TYPE_COLORS['未归类']
  }
  return TYPE_COLORS[type] ?? '#94a3b8'
}
