import { describe, expect, it, vi, beforeEach } from 'vitest'

import {
  correctTerm,
  fetchCities,
  fetchSearchStatus,
  fetchSuggestions,
  searchAttractions
} from '@/api/search'

const getMock = vi.fn()
const postMock = vi.fn()

vi.mock('@/api/http', () => ({
  http: {
    get: (...args: unknown[]) => getMock(...args),
    post: (...args: unknown[]) => postMock(...args)
  }
}))

/** 构造一个与后端 ApiResponse 形状一致的返回值。 */
function ok<T>(data: T): { data: { code: number; message: string; data: T } } {
  return { data: { code: 0, message: 'ok', data } }
}

describe('search api', () => {
  beforeEach(() => {
    getMock.mockReset()
    postMock.mockReset()
  })

  it('status 返回 available=true', async () => {
    getMock.mockResolvedValue(ok({ available: true }))
    await expect(fetchSearchStatus()).resolves.toEqual({ available: true })
    expect(getMock).toHaveBeenCalledWith('/v1/search/status')
  })

  it('suggest 空输入不发请求', async () => {
    await expect(fetchSuggestions('   ')).resolves.toEqual([])
    expect(getMock).not.toHaveBeenCalled()
  })

  it('suggest 携带 q 与 limit', async () => {
    getMock.mockResolvedValue(ok([{ text: '西溪湿地', type: 'name', weight: 1, city: '杭州' }]))
    const list = await fetchSuggestions('xh', 5)
    expect(list[0].text).toBe('西溪湿地')
    expect(getMock).toHaveBeenCalledWith('/v1/search/suggest', { params: { q: 'xh', limit: 5 } })
  })

  it('suggest 后端 data 为空时返回空数组', async () => {
    getMock.mockResolvedValue({ data: { code: 0, message: 'ok', data: undefined } })
    await expect(fetchSuggestions('x')).resolves.toEqual([])
  })

  it('attractions 透传完整检索体', async () => {
    postMock.mockResolvedValue(
      ok({ total: 2, page: 1, size: 2, hits: [{ id: 5, title: '千岛湖', score: 9.8 }] })
    )
    const payload = { keyword: '千岛湖', city: '杭州', tags: ['5A'], page: 1, size: 2 }
    const result = await searchAttractions(payload)
    expect(result.total).toBe(2)
    expect(postMock).toHaveBeenCalledWith('/v1/search/attractions', payload)
  })

  it('correct 返回纠错建议', async () => {
    getMock.mockResolvedValue(
      ok({ original: 'xihuuu', corrected: true, suggestion: '西溪湿地', reason: 'fuzzy' })
    )
    const result = await correctTerm('xihuuu')
    expect(result.corrected).toBe(true)
    expect(result.suggestion).toBe('西溪湿地')
    expect(getMock).toHaveBeenCalledWith('/v1/search/correct', { params: { term: 'xihuuu' } })
  })

  it('cities 返回城市与景区数量', async () => {
    getMock.mockResolvedValue(
      ok([
        { city: '杭州', count: 3 },
        { city: '北京', count: 8 }
      ])
    )
    const result = await fetchCities(120)
    expect(result).toHaveLength(2)
    expect(result[0].city).toBe('杭州')
    expect(result[1].count).toBe(8)
    expect(getMock).toHaveBeenCalledWith('/v1/search/cities', { params: { limit: 120 } })
  })

  it('cities 业务码非 0 转成 Error', async () => {
    getMock.mockResolvedValue({ data: { code: 1403, message: '无权访问', data: null } })
    await expect(fetchCities()).rejects.toThrow('无权访问')
  })

  it('业务码非 0 转成 Error', async () => {
    getMock.mockResolvedValue({ data: { code: 1403, message: '无权访问', data: null } })
    await expect(fetchSearchStatus()).rejects.toThrow('无权访问')
  })

  it('网络异常走兜底文案', async () => {
    getMock.mockRejectedValue(new Error('boom'))
    await expect(fetchSearchStatus()).rejects.toThrow('boom')
  })
})
