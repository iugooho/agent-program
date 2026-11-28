import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import type { EvidenceItemResponse } from '@/api/schema'
import EvidencePanel from '@/components/evidence/EvidencePanel.vue'

function evidence(overrides: Partial<EvidenceItemResponse> = {}): EvidenceItemResponse {
  return {
    id: 1,
    refType: 'travel_plan',
    refId: 42,
    toolCallId: 7,
    sourceName: '和风天气',
    sourceUrl: 'https://devapi.qweather.com/v7/weather/3d',
    queryTime: '2025-01-01T02:00:00Z',
    expiresAt: '2999-01-01T02:00:00Z',
    degraded: false,
    disclaimer: '实际天气以出行当日为准',
    ...overrides
  }
}

describe('EvidencePanel', () => {
  it('渲染来源名称、免责说明与外部链接', () => {
    const wrapper = mount(EvidencePanel, { props: { items: [evidence()] } })

    expect(wrapper.text()).toContain('信息来源')
    expect(wrapper.text()).toContain('和风天气')
    expect(wrapper.text()).toContain('实际天气以出行当日为准')
    expect(wrapper.get('a').attributes('href')).toBe('https://devapi.qweather.com/v7/weather/3d')
    expect(wrapper.get('a').attributes('rel')).toBe('noreferrer')
  })

  it('没有来源时整块不渲染', () => {
    const wrapper = mount(EvidencePanel, { props: { items: [] } })
    expect(wrapper.find('.evidence').exists()).toBe(false)
  })

  it('降级数据与过期数据分别标记', () => {
    const wrapper = mount(EvidencePanel, {
      props: {
        items: [
          evidence({ id: 1, degraded: true }),
          evidence({ id: 2, expiresAt: '2000-01-01T00:00:00Z' })
        ]
      }
    })

    const items = wrapper.findAll('.evidence-item')
    expect(items).toHaveLength(2)
    expect(items[0]?.text()).toContain('降级数据')
    expect(items[0]?.classes()).not.toContain('expired')
    expect(items[1]?.text()).toContain('已过期')
    expect(items[1]?.classes()).toContain('expired')
  })

  it('未知时间不会渲染成 Invalid Date', () => {
    const wrapper = mount(EvidencePanel, {
      props: { items: [evidence({ queryTime: undefined, expiresAt: undefined })] }
    })

    const text = wrapper.text()
    expect(text).toContain('取数时间 未知')
    expect(text).not.toContain('Invalid Date')
    expect(text).not.toContain('有效期至')
  })

  it('展示调用方给的计数提示', () => {
    const wrapper = mount(EvidencePanel, {
      props: { items: [evidence()], hint: '共 1 条' }
    })
    expect(wrapper.get('.evidence-hint').text()).toBe('共 1 条')
  })
})
