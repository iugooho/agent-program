import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { SearchResult } from '@/api/schema'

const searchAttractionsMock = vi.fn()
const fetchCitiesMock = vi.fn()
const fetchSearchStatusMock = vi.fn()
const fetchSuggestionsMock = vi.fn()
const correctTermMock = vi.fn()
const pushMock = vi.fn()

vi.mock('@/api/search', () => ({
  searchAttractions: (...args: unknown[]) => searchAttractionsMock(...args),
  fetchCities: (...args: unknown[]) => fetchCitiesMock(...args),
  fetchSearchStatus: (...args: unknown[]) => fetchSearchStatusMock(...args),
  fetchSuggestions: (...args: unknown[]) => fetchSuggestionsMock(...args),
  correctTerm: (...args: unknown[]) => correctTermMock(...args)
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ canAccessModule: () => true })
}))

import SearchView from '@/views/SearchView.vue'

function result(overrides: Partial<SearchResult> = {}): SearchResult {
  return {
    total: 1,
    page: 1,
    size: 12,
    hits: [],
    corrected: false,
    correctedFrom: '',
    correctedTo: '',
    semantic: false,
    ...overrides
  }
}

describe('SearchView', () => {
  beforeEach(() => {
    searchAttractionsMock.mockReset()
    fetchCitiesMock.mockReset()
    fetchSearchStatusMock.mockReset()
    fetchSuggestionsMock.mockReset()
    correctTermMock.mockReset()
    pushMock.mockReset()
    fetchCitiesMock.mockResolvedValue([{ city: '杭州', count: 3 }])
    fetchSearchStatusMock.mockResolvedValue({ available: true })
    correctTermMock.mockResolvedValue({ original: 'x', corrected: false, suggestion: '' })
  })

  it('挂载即拉取默认结果，高亮拆成 mark 而不是注入 HTML', async () => {
    searchAttractionsMock.mockResolvedValue(
      result({
        total: 1,
        hits: [
          {
            id: 1,
            title: '西湖',
            city: '杭州',
            summary: '杭州 景区',
            highlights: { name: ['<em>西湖</em>'], summary: ['<em>杭州</em> <img src=x>'] },
            sourceName: '全国5A级景区库'
          }
        ]
      })
    )

    const wrapper = mount(SearchView)
    await flushPromises()

    expect(searchAttractionsMock).toHaveBeenCalledWith({
      keyword: '',
      city: undefined,
      page: 1,
      size: 12
    })
    expect(wrapper.get('.title mark').text()).toBe('西湖')
    expect(wrapper.find('.summary img').exists()).toBe(false)
    expect(wrapper.get('.summary').text()).toContain('<img src=x>')
  })

  it('提交关键词后按关键词重查并展示结果', async () => {
    searchAttractionsMock.mockResolvedValueOnce(result({ total: 0 })).mockResolvedValueOnce(
      result({
        total: 2,
        hits: [{ id: 2, title: '九寨沟', city: '阿坝', summary: '阿坝 景区' }]
      })
    )

    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('input.kw').setValue('九寨')
    await wrapper.get('form.search-bar').trigger('submit')
    await flushPromises()

    expect(searchAttractionsMock).toHaveBeenLastCalledWith({
      keyword: '九寨',
      city: undefined,
      page: 1,
      size: 12
    })
    expect(wrapper.get('.title').text()).toContain('九寨沟')
  })

  it('后端支持语义时显示智能匹配开关，打开后带 mode=semantic 重查', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: true })
    searchAttractionsMock.mockResolvedValue(
      result({
        total: 1,
        semantic: true,
        hits: [{ id: 3, title: '黄山风景区', city: '黄山市', summary: '安徽省 黄山市' }]
      })
    )

    const wrapper = mount(SearchView)
    await flushPromises()

    expect(wrapper.find('label.semantic').exists()).toBe(true)
    await wrapper.get('label.semantic input').setValue(true)
    await flushPromises()

    expect(searchAttractionsMock).toHaveBeenLastCalledWith({
      keyword: '',
      city: undefined,
      page: 1,
      size: 12,
      mode: 'semantic'
    })
    expect(wrapper.text()).toContain('智能匹配已开启')
  })

  it('无结果时给出纠错建议，点击后按建议词再查', async () => {
    searchAttractionsMock.mockResolvedValue(result({ total: 0 }))
    correctTermMock.mockResolvedValue({
      original: '九在沟',
      corrected: true,
      suggestion: '九寨沟'
    })

    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('input.kw').setValue('九在沟')
    await wrapper.get('form.search-bar').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('是不是要找')
    await wrapper.get('button.inline-link').trigger('click')
    await flushPromises()

    expect(searchAttractionsMock).toHaveBeenLastCalledWith({
      keyword: '九寨沟',
      city: undefined,
      page: 1,
      size: 12
    })
  })
})
