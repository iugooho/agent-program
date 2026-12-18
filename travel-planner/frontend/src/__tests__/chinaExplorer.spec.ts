import { describe, expect, it } from 'vitest'

import {
  buildExplorerPlanPrompt,
  EXPLORER_ATTRACTIONS,
  EXPLORER_REGIONS,
  shortProvinceName
} from '@/data/chinaExplorer'

describe('漫游中国地图数据', () => {
  it('八大地理分区都有独立精选景点', () => {
    expect(EXPLORER_REGIONS).toHaveLength(8)
    const regionIds = new Set(EXPLORER_REGIONS.map((region) => region.id))
    for (const region of EXPLORER_REGIONS) {
      expect(
        EXPLORER_ATTRACTIONS.filter((item) => item.regionId === region.id).length
      ).toBeGreaterThan(0)
    }
    expect(EXPLORER_ATTRACTIONS.every((item) => regionIds.has(item.regionId))).toBe(true)
  })

  it('景点标识、资料和本地高清图片地址完整且互不重复', () => {
    expect(new Set(EXPLORER_ATTRACTIONS.map((item) => item.id)).size).toBe(
      EXPLORER_ATTRACTIONS.length
    )
    expect(new Set(EXPLORER_ATTRACTIONS.map((item) => item.image)).size).toBe(
      EXPLORER_ATTRACTIONS.length
    )
    for (const item of EXPLORER_ATTRACTIONS) {
      expect(item.name).toBeTruthy()
      expect(item.summary.length).toBeGreaterThan(40)
      expect(item.tagline).toBeTruthy()
      expect(item.bestSeason).toBeTruthy()
      expect(item.highlights.length).toBeGreaterThanOrEqual(2)
      expect(item.image).toMatch(/^\/explorer\/[a-z0-9-]+\.jpg$/)
    }
  })

  it('地图全称能归一为资料卡省份短名', () => {
    expect(shortProvinceName('北京市')).toBe('北京')
    expect(shortProvinceName('广西壮族自治区')).toBe('广西')
    expect(shortProvinceName('新疆维吾尔自治区')).toBe('新疆')
    expect(shortProvinceName('香港特别行政区')).toBe('香港')
    expect(shortProvinceName('黑龙江省')).toBe('黑龙江')
  })

  it('选中的景点、天数与偏好全部进入 AI 规划上下文', () => {
    const item = EXPLORER_ATTRACTIONS.find((attraction) => attraction.id === 'jiuzhaigou')!
    const prompt = buildExplorerPlanPrompt(item, '5天4晚', '亲子轻松')
    expect(prompt).toContain('四川阿坝')
    expect(prompt).toContain('「九寨沟」为核心')
    expect(prompt).toContain('5天4晚')
    expect(prompt).toContain('「亲子轻松」')
    expect(prompt).toContain('可执行的行程')
  })
})
