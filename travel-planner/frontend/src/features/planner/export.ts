/**
 * 成稿导出：Markdown / 微信长文 / PDF / 图片。
 *
 * 文本在浏览器里现拼，不依赖后端接口——行程已经在页面上了，
 * 再回服务端取一遍只会多一次失败机会。格式与服务端 render.py 对齐，
 * 这样命令行 `--md` 和页面导出的东西看起来是同一份。
 */
import type { Itinerary, ItinerarySegment } from './types'

const KIND_LABEL: Record<string, string> = {
  attraction: '景点',
  food: '餐饮',
  free: '自由活动',
  hotel: '住宿',
  transport: '交通'
}

const SLOT_ORDER = ['上午', '中午', '下午', '晚上']

// 餐食段的 slot 是"午餐/晚餐"，直接按它分桶会和上面的时段对不上，
// 早先的写法会把这些段默默丢掉，导出稿里就没饭了
const SLOT_ALIAS: Record<string, string> = {
  早餐: '上午',
  早: '上午',
  午餐: '中午',
  午饭: '中午',
  中餐: '中午',
  晚餐: '晚上',
  晚饭: '晚上',
  夜宵: '晚上'
}

function money(value: number | undefined): string {
  const n = Number(value || 0)
  return `¥${n.toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`
}

function when(segment: ItinerarySegment): string {
  if (!segment.start || segment.start === '—') return ''
  return segment.end ? `${segment.start}-${segment.end}` : segment.start
}

function hop(segment: ItinerarySegment): string {
  const t = segment.transfer
  if (!t) return ''
  const km = Number(t.distance_m || 0) / 1000
  const parts = [`${t.mode || '通行'}约 ${t.duration_min || 0} 分钟`]
  if (km >= 0.1) parts.push(`${km.toFixed(1)} 公里`)
  if (t.lines && t.lines.length) parts.push(`乘 ${t.lines.join('/')}`)
  return parts.join('，')
}

/** 按上午/中午/下午/晚上分组，认不出的时段归到"其他"而不是丢掉。 */
function groupBySlot(segments: ItinerarySegment[]): Array<[string, ItinerarySegment[]]> {
  const buckets = new Map<string, ItinerarySegment[]>()
  for (const segment of segments) {
    const raw = (segment.slot || '').trim()
    const mapped = SLOT_ALIAS[raw] || raw
    const slot = SLOT_ORDER.includes(mapped) ? mapped : '其他'
    if (!buckets.has(slot)) buckets.set(slot, [])
    buckets.get(slot)!.push(segment)
  }
  const ordered: Array<[string, ItinerarySegment[]]> = []
  for (const slot of [...SLOT_ORDER, '其他']) {
    if (buckets.has(slot)) ordered.push([slot, buckets.get(slot)!])
  }
  return ordered
}

export function toMarkdown(itinerary: Itinerary): string {
  const lines: string[] = []
  lines.push(`# ${itinerary.title || '行程'}`, '')
  if (itinerary.narrative) lines.push(itinerary.narrative, '')
  lines.push('| 项 | 内容 |', '| --- | --- |')
  lines.push(`| 目的地 | ${itinerary.destination || '—'} |`)
  lines.push(`| 天数 | ${itinerary.days_count || 0} 天 |`)
  if ((itinerary.people || 1) > 1) lines.push(`| 同行 | ${itinerary.people} 人 |`)
  lines.push(`| 预估花费 | ${money(itinerary.estimated_total)} |`, '')

  for (const day of itinerary.days || []) {
    const head = `## 第 ${day.day} 天${day.label ? ` · ${day.label}` : ''}`
    lines.push(head, '')
    for (const [slot, segments] of groupBySlot(day.segments || [])) {
      lines.push(`**${slot}**`, '')
      for (const segment of segments) {
        const label = KIND_LABEL[segment.type || ''] || segment.type || ''
        const prefix = when(segment) ? `${when(segment)} ` : ''
        const cost = Number(segment.cost || 0) > 0 ? ` ${money(segment.cost)}` : ''
        const note = segment.note ? `（${segment.note}）` : ''
        lines.push(`- ${prefix}**${segment.name || ''}** · ${label}${note}${cost}`)
        if (segment.address) lines.push(`  - 地址：${segment.address}`)
        if (segment.open_time) lines.push(`  - 开放时间：${segment.open_time}`)
        if (hop(segment)) lines.push(`  - 到这儿：${hop(segment)}`)
      }
      lines.push('')
    }
  }

  const costs = itinerary.budget_breakdown || {}
  if (Object.keys(costs).length) {
    lines.push('## 费用拆分', '')
    for (const [key, value] of Object.entries(costs)) lines.push(`- ${key}：${money(value)}`)
    lines.push('')
  }

  const goOptions = itinerary.transport_options || []
  if (goOptions.length) {
    lines.push('## 去程交通', '')
    for (const option of goOptions) {
      lines.push(
        `- [${option.mode || '高铁'}] ${option.no} ${option.depart} ${option.from_station} → ` +
          `${option.arrive} ${option.to_station}，${option.duration_h.toFixed(1)} 小时，` +
          `${option.seat} ${money(option.price)}`
      )
    }
    lines.push('')
  }

  const backOptions = itinerary.return_options || []
  if (backOptions.length) {
    lines.push('## 返程交通', '')
    for (const option of backOptions) {
      lines.push(
        `- [${option.mode || '高铁'}] ${option.no} ${option.depart} ${option.from_station} → ` +
          `${option.arrive} ${option.to_station}，${option.duration_h.toFixed(1)} 小时，` +
          `${option.seat} ${money(option.price)}`
      )
    }
    lines.push('')
  }

  const sections: Array<[string, string[] | undefined]> = [
    ['行前清单', itinerary.packing],
    ['注意事项', itinerary.tips],
    ['预订核对', itinerary.booking_checklist]
  ]
  for (const [heading, values] of sections) {
    if (values && values.length) {
      lines.push(`## ${heading}`, '')
      for (const value of values) lines.push(`- ${value}`)
      lines.push('')
    }
  }

  const notes = itinerary.data_notes || []
  const degraded = itinerary.degraded_agents || []
  if (notes.length || degraded.length) {
    lines.push('## 数据说明', '')
    for (const note of notes) lines.push(`- ${note}`)
    for (const item of degraded) lines.push(`- ${item}`)
    lines.push('')
  }
  return lines.join('\n').trim() + '\n'
}

export function toPlainText(itinerary: Itinerary): string {
  const lines: string[] = []
  lines.push(itinerary.title || '行程', '')
  if (itinerary.narrative) lines.push(itinerary.narrative, '')
  for (const day of itinerary.days || []) {
    lines.push(`第${day.day}天${day.label ? ` · ${day.label}` : ''}`)
    for (const [slot, segments] of groupBySlot(day.segments || [])) {
      lines.push(`　【${slot}】`)
      for (const segment of segments) {
        const prefix = when(segment) ? `${when(segment)} ` : ''
        const cost = Number(segment.cost || 0) > 0 ? `，${money(segment.cost)}` : ''
        lines.push(`　${prefix}${segment.name || ''}${cost}`)
        if (segment.address) lines.push(`　　地址：${segment.address}`)
      }
    }
    lines.push('')
  }
  lines.push(`预估花费：${money(itinerary.estimated_total)}（${itinerary.destination || ''}）`)
  if (itinerary.packing && itinerary.packing.length) {
    lines.push('行前清单：' + itinerary.packing.slice(0, 6).join('、'))
  }
  return lines.join('\n').trim() + '\n'
}

/** 触发浏览器下载，避免把文件写到用户不知道的目录。 */
export function downloadText(filename: string, content: string, mime: string): void {
  const blob = new Blob([content], { type: `${mime};charset=utf-8` })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

export async function copyText(content: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(content)
    return true
  } catch {
    // 非 https 或没有剪贴板权限时退回 textarea 选择
    try {
      const area = document.createElement('textarea')
      area.value = content
      area.style.position = 'fixed'
      area.style.opacity = '0'
      document.body.appendChild(area)
      area.select()
      const ok = document.execCommand('copy')
      document.body.removeChild(area)
      return ok
    } catch {
      return false
    }
  }
}

/** 文件名里不能有冒号斜杠，用日期兜底，免得导出时被系统拒绝。 */
export function safeName(title: string, ext: string): string {
  const base = (title || '行程').replace(/[\\/:*?"<>|\s]+/g, '-').slice(0, 40)
  return `${base}.${ext}`
}
