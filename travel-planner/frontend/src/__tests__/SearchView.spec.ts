import { describe, expect, it, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

import SearchView from '@/views/SearchView.vue'

const searchAttractionsMock = vi.fn()
const fetchSuggestionsMock = vi.fn()
const fetchSearchStatusMock = vi.fn()
const correctTermMock = vi.fn()
const fetchCitiesMock = vi.fn()

vi.mock('@/api/search', () => ({
  searchAttractions: (...args: unknown[]) => searchAttractionsMock(...args),
  fetchSuggestions: (...args: unknown[]) => fetchSuggestionsMock(...args),
  fetchSearchStatus: (...args: unknown[]) => fetchSearchStatusMock(...args),
  correctTerm: (...args: unknown[]) => correctTermMock(...args),
  fetchCities: (...args: unknown[]) => fetchCitiesMock(...args)
}))

const pushMock = vi.fn()
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))

/** 构造一条检索结果。 */
function hit(overrides: Record<string, unknown> = {}) {
  return {
    id: 5,
    title: '千岛湖',
    city: '杭州',
    summary: '淳安县千岛湖镇',
    score: 9.897,
    highlights: { name: ['<em>千岛湖</em>'] },
    sourceName: '本地演示数据',
    degraded: false,
    ...overrides
  }
}

describe('SearchView', () => {
  beforeEach(() => {
    searchAttractionsMock.mockReset().mockResolvedValue({ total: 0, page: 1, size: 10, hits: [] })
    fetchSuggestionsMock.mockReset().mockResolvedValue([])
    fetchSearchStatusMock.mockReset().mockResolvedValue({ available: true })
    correctTermMock.mockReset().mockResolvedValue({ corrected: false })
    fetchCitiesMock.mockReset().mockResolvedValue([
      { city: '杭州', count: 3 },
      { city: '北京', count: 8 }
    ])
    pushMock.mockReset()
  })

  it('挂载时查询检索服务状态但不自动检索', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(fetchSearchStatusMock).toHaveBeenCalled()
    expect(searchAttractionsMock).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('全国 5A 级景区检索')
  })

  it('服务不可用时展示告警条', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: false })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.text()).toContain('景区库当前不可用')
  })

  it('输入关键词后点击检索会调用景点接口并渲染高亮', async () => {
    searchAttractionsMock.mockResolvedValue({ total: 2, page: 1, size: 10, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('千岛湖')
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()
    expect(searchAttractionsMock).toHaveBeenCalledWith({ keyword: '千岛湖', page: 1, size: 10 })
    expect(wrapper.find('mark').text()).toBe('千岛湖')
    expect(wrapper.text()).toContain('共 2 条')
  })

  it('零结果且拼写有误时给出纠错建议，点击后按建议词重查', async () => {
    searchAttractionsMock.mockResolvedValueOnce({ total: 0, page: 1, size: 10, hits: [] })
    correctTermMock.mockResolvedValue({
      original: 'xihuuu',
      corrected: true,
      suggestion: '西溪湿地',
      reason: 'fuzzy'
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('xihuuu')
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()
    expect(correctTermMock).toHaveBeenCalledWith('xihuuu')
    expect(wrapper.text()).toContain('你是不是要找')

    searchAttractionsMock.mockResolvedValueOnce({ total: 1, page: 1, size: 10, hits: [hit()] })
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '西溪湿地')[0]
      .trigger('click')
    await flushPromises()
    expect(searchAttractionsMock).toHaveBeenLastCalledWith({
      keyword: '西溪湿地',
      page: 1,
      size: 10
    })
  })

  it('接口报错时展示错误文案', async () => {
    searchAttractionsMock.mockRejectedValue(new Error('检索服务不可用'))
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('检索服务不可用')
  })

  it('城市下拉用景区库返回的城市填充，并带景区数', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    const options = wrapper.findAll('select option')
    // 第一个是「全部城市」，后面两个来自 fetchCities
    expect(options).toHaveLength(3)
    expect(options[0].text()).toBe('全部城市')
    expect(options[1].text()).toContain('杭州')
    expect(options[1].text()).toContain('3')
    expect(options[2].text()).toContain('北京')
  })

  it('选城市后按 city 重新检索', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.get('select').setValue('杭州')
    await flushPromises()
    expect(searchAttractionsMock).toHaveBeenCalledWith({ city: '杭州', page: 1, size: 10 })
  })

  it('城市列表拉取失败时只留「全部城市」，页面不崩', async () => {
    fetchCitiesMock.mockRejectedValue(new Error('boom'))
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.findAll('select option')).toHaveLength(1)
    expect(wrapper.text()).toContain('全国 5A 级景区检索')
  })

  it('每条结果都有「去这里」，点击带着景点跳行程规划页并预填需求', async () => {
    searchAttractionsMock.mockResolvedValue({ total: 1, page: 1, size: 10, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()

    const goButton = wrapper.findAll('button').filter((b) => b.text() === '去这里')
    expect(goButton).toHaveLength(1)
    await goButton[0].trigger('click')

    expect(pushMock).toHaveBeenCalledTimes(1)
    const target = pushMock.mock.calls[0][0]
    expect(target.name).toBe('planner')
    expect(target.query.prompt).toContain('杭州')
    expect(target.query.prompt).toContain('千岛湖')
    expect(target.query.prompt).toContain('3 天行程')
  })

  it('后端支持语义检索时展示「智能搜索」开关', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: true })
    const wrapper = mount(SearchView)
    await flushPromises()
    const labels = wrapper.findAll('.mode-btn').map((b) => b.text())
    expect(labels).toEqual(['关键词', '智能搜索'])
  })

  it('后端不支持语义检索时不渲染开关', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: false })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.findAll('.mode-btn')).toHaveLength(0)
  })

  it('切到智能搜索后按 mode=semantic 重新检索', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: true })
    searchAttractionsMock.mockResolvedValue({ total: 0, page: 1, size: 10, hits: [] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('爬山')
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()
    // 关键词模式不传 mode，保持后端默认行为
    expect(searchAttractionsMock).toHaveBeenLastCalledWith({ keyword: '爬山', page: 1, size: 10 })

    searchAttractionsMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 10,
      hits: [hit({ title: '崂山景区', city: '青岛市', highlights: { name: ['崂山景区'] } })],
      semantic: true
    })
    await wrapper
      .findAll('.mode-btn')
      .filter((b) => b.text() === '智能搜索')[0]
      .trigger('click')
    await flushPromises()

    expect(searchAttractionsMock).toHaveBeenLastCalledWith({
      keyword: '爬山',
      page: 1,
      size: 10,
      mode: 'semantic'
    })
    expect(wrapper.text()).toContain('崂山景区')
  })

  it('智能模式下零结果显示专门的提示语', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: true })
    searchAttractionsMock.mockResolvedValue({ total: 0, page: 1, size: 10, hits: [] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('爬山')
    await wrapper
      .findAll('.mode-btn')
      .filter((b) => b.text() === '智能搜索')[0]
      .trigger('click')
    await flushPromises()
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '检索')[0]
      .trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('智能搜索没找到相关景点')
  })
})
