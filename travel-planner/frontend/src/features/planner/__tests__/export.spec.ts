import { describe, expect, it } from 'vitest'

import { toMarkdown, toPlainText } from '../export'
import type { Itinerary } from '../types'

// 导出稿最容易出的事是"静默丢段"：餐食的 slot 是"午餐/晚餐"，
// 早先只认 上午/下午/晚上，导出来就没饭了。这里把这条钉住。
const itinerary = {
  title: '重庆 2 天 1 晚',
  narrative: '山城慢游',
  destination: '重庆市',
  days_count: 2,
  people: 2,
  estimated_total: 1500,
  budget_breakdown: { 餐饮: 600, 住宿: 465 },
  days: [
    {
      day: 1,
      label: '重庆：洪崖洞',
      cost: 700,
      segments: [
        {
          type: 'attraction',
          name: '重庆解放碑-洪崖洞街区',
          slot: '下午',
          start: '13:00',
          cost: 0
        },
        { type: 'food', name: '储奇门鳝鱼火锅', slot: '午餐', start: '12:00', cost: 34 },
        { type: 'food', name: '北步园老火锅', slot: '晚餐', start: '18:30', cost: 43 },
        { type: 'hotel', name: '星焕·Star', slot: '', cost: 465 }
      ]
    }
  ]
} as unknown as Itinerary

describe('导出成稿', () => {
  it('餐食按午餐/晚餐归到中午/晚上，不被丢掉', () => {
    const md = toMarkdown(itinerary)
    expect(md).toContain('储奇门鳝鱼火锅')
    expect(md).toContain('北步园老火锅')
    expect(md).toContain('**中午**')
    expect(md).toContain('**晚上**')
    expect(md).toContain('重庆解放碑-洪崖洞街区')
    expect(md).toContain('星焕·Star')
  })

  it('认不出的时段落到"其他"而不是消失', () => {
    const md = toMarkdown({
      ...itinerary,
      days: [
        {
          day: 1,
          label: 'D1',
          cost: 0,
          segments: [{ type: 'free', name: '自由活动', slot: '傍晚' }]
        }
      ]
    } as unknown as Itinerary)
    expect(md).toContain('自由活动')
    expect(md).toContain('**其他**')
  })

  it('纯文本稿同样保留三餐', () => {
    const text = toPlainText(itinerary)
    expect(text).toContain('储奇门鳝鱼火锅')
    expect(text).toContain('北步园老火锅')
    expect(text).toContain('【中午】')
  })
})
