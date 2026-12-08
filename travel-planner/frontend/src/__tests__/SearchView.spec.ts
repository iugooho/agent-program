import { describe, expect, it, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

import SearchView from '@/views/SearchView.vue'

const searchPoiMock = vi.fn()
const fetchSuggestionsMock = vi.fn()
const fetchSearchStatusMock = vi.fn()
const correctTermMock = vi.fn()
const fetchCitiesMock = vi.fn()
const fetchCategoryFacetsMock = vi.fn()

vi.mock('@/api/search', () => ({
  searchPoi: (...args: unknown[]) => searchPoiMock(...args),
  fetchSuggestions: (...args: unknown[]) => fetchSuggestionsMock(...args),
  fetchSearchStatus: (...args: unknown[]) => fetchSearchStatusMock(...args),
  correctTerm: (...args: unknown[]) => correctTermMock(...args),
  fetchCities: (...args: unknown[]) => fetchCitiesMock(...args),
  fetchCategoryFacets: (...args: unknown[]) => fetchCategoryFacetsMock(...args)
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
    category: 'attraction',
    price: 80,
    rating: 4.6,
    highlights: { name: ['<em>千岛湖</em>'] },
    sourceName: '本地演示数据',
    degraded: false,
    ...overrides
  }
}

/** 点「检索」按钮。 */
async function clickSearch(wrapper: ReturnType<typeof mount>) {
  await wrapper
    .findAll('button')
    .filter((b) => b.text() === '检索')[0]
    .trigger('click')
  await flushPromises()
}

function emptyResult() {
  return { total: 0, page: 1, size: 10, hits: [] }
}

describe('SearchView', () => {
  beforeEach(() => {
    searchPoiMock.mockReset().mockResolvedValue(emptyResult())
    fetchSuggestionsMock.mockReset().mockResolvedValue([])
    fetchSearchStatusMock.mockReset().mockResolvedValue({ available: true })
    correctTermMock.mockReset().mockResolvedValue({ corrected: false })
    fetchCitiesMock.mockReset().mockResolvedValue([
      { city: '杭州', count: 3 },
      { city: '北京', count: 8 }
    ])
    fetchCategoryFacetsMock.mockReset().mockResolvedValue({
      attraction: 4433,
      restaurant: 2071,
      hotel: 1568
    })
    pushMock.mockReset()
  })

  it('挂载时查状态、拉分面，并按默认 Tab 先浏览一批景点', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(fetchSearchStatusMock).toHaveBeenCalled()
    expect(fetchCategoryFacetsMock).toHaveBeenCalled()
    // 空页面没有意义，进页面就应该有内容
    expect(searchPoiMock).toHaveBeenCalledWith({ page: 1, size: 10, category: 'attraction' })
    expect(wrapper.text()).toContain('景点 · 餐厅 · 酒店检索')
  })

  it('Tab 上显示三类条目数', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    const counts = wrapper.findAll('.tab-count').map((n) => n.text())
    expect(counts).toEqual(['4433', '2071', '1568', '8072'])
  })

  it('切到餐厅 Tab 后带 category=restaurant 重新检索', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper
      .findAll('.tab')
      .filter((t) => t.text().startsWith('餐厅'))[0]
      .trigger('click')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({ page: 1, size: 10, category: 'restaurant' })
  })

  it('全部 Tab 不传 category，交由后端三类混排', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper
      .findAll('.tab')
      .filter((t) => t.text().startsWith('全部'))[0]
      .trigger('click')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({ page: 1, size: 10 })
  })

  it('服务不可用时展示告警条', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: false })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.text()).toContain('检索后端当前不可用')
  })

  it('输入关键词后检索会带上 category 并渲染高亮', async () => {
    searchPoiMock.mockResolvedValue({ total: 2, page: 1, size: 10, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('千岛湖')
    await clickSearch(wrapper)

    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 10,
      category: 'attraction',
      keyword: '千岛湖'
    })
    expect(wrapper.find('mark').text()).toBe('千岛湖')
    expect(wrapper.text()).toContain('共 2 条')
  })

  it('餐厅 Tab 的价格按「/人」展示，酒店按「/晚」展示', async () => {
    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 10,
      hits: [hit({ category: 'restaurant', price: 68, title: '知否火锅' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.text()).toContain('¥68/人')

    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 10,
      hits: [hit({ category: 'hotel', price: 260, title: '西湖民宿' })]
    })
    await wrapper
      .findAll('.tab')
      .filter((t) => t.text().startsWith('酒店'))[0]
      .trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('¥260/晚')
  })

  it('零结果且拼写有误时给出纠错建议，点击后按建议词重查', async () => {
    searchPoiMock.mockResolvedValueOnce(emptyResult())
    correctTermMock.mockResolvedValue({
      original: 'xihuuu',
      corrected: true,
      suggestion: '西溪湿地',
      reason: 'fuzzy'
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('xihuuu')
    await clickSearch(wrapper)

    expect(correctTermMock).toHaveBeenCalledWith('xihuuu')
    expect(wrapper.text()).toContain('你是不是要找')

    searchPoiMock.mockResolvedValueOnce({ total: 1, page: 1, size: 10, hits: [hit()] })
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '西溪湿地')[0]
      .trigger('click')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 10,
      category: 'attraction',
      keyword: '西溪湿地'
    })
  })

  it('接口报错时展示错误文案', async () => {
    searchPoiMock.mockRejectedValue(new Error('检索服务不可用'))
    const wrapper = mount(SearchView)
    await flushPromises()
    await clickSearch(wrapper)
    expect(wrapper.text()).toContain('检索服务不可用')
  })

  it('城市下拉用分面数据填充，并带条目数', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    const options = wrapper.findAll('select option')
    expect(options).toHaveLength(3)
    expect(options[0].text()).toBe('全部城市')
    expect(options[1].text()).toContain('杭州')
    expect(options[1].text()).toContain('3')
    expect(options[2].text()).toContain('北京')
  })

  it('选城市后按 city 重新检索，并刷新类别数量', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    fetchCategoryFacetsMock.mockClear()
    await wrapper.get('select').setValue('杭州')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 10,
      category: 'attraction',
      city: '杭州'
    })
    expect(fetchCategoryFacetsMock).toHaveBeenCalledWith('杭州')
  })

  it('城市列表拉取失败时只留「全部城市」，页面不崩', async () => {
    fetchCitiesMock.mockRejectedValue(new Error('boom'))
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.findAll('select option')).toHaveLength(1)
    expect(wrapper.text()).toContain('景点 · 餐厅 · 酒店检索')
  })

  it('每条结果都有「去这里」，点击带着景点跳行程规划页并预填需求', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 10, hits: [hit()] })
    const wrapper = mount(SearchView)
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
    searchPoiMock.mockResolvedValue(emptyResult())
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('爬山')
    await clickSearch(wrapper)
    // 关键词模式不传 mode，保持后端默认行为
    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 10,
      category: 'attraction',
      keyword: '爬山'
    })

    searchPoiMock.mockResolvedValue({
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

    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 10,
      category: 'attraction',
      keyword: '爬山',
      mode: 'semantic'
    })
    expect(wrapper.text()).toContain('崂山景区')
  })

  it('智能模式下零结果显示专门的提示语', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: true, semanticAvailable: true })
    searchPoiMock.mockResolvedValue(emptyResult())
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('爬山')
    await wrapper
      .findAll('.mode-btn')
      .filter((b) => b.text() === '智能搜索')[0]
      .trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('智能搜索没找到相关内容')
  })

  it('翻页是追加而不是覆盖', async () => {
    searchPoiMock.mockResolvedValueOnce({
      total: 3,
      page: 1,
      size: 2,
      hits: [hit({ id: 1, title: '西湖' }), hit({ id: 2, title: '灵隐寺' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.findAll('.card')).toHaveLength(2)

    searchPoiMock.mockResolvedValueOnce({
      total: 3,
      page: 2,
      size: 2,
      hits: [hit({ id: 3, title: '千岛湖' })]
    })
    await wrapper.get('.more').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.card')).toHaveLength(3)
  })
})