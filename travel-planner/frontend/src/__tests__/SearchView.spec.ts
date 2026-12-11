import { describe, expect, it, vi, beforeEach } from 'vitest'
import { DOMWrapper, VueWrapper, mount, flushPromises } from '@vue/test-utils'

import SearchView from '@/views/SearchView.vue'

const searchPoiMock = vi.fn()
const fetchSuggestionsMock = vi.fn()
const fetchSearchStatusMock = vi.fn()
const correctTermMock = vi.fn()
const fetchCitiesMock = vi.fn()
const fetchCategoryFacetsMock = vi.fn()
const fetchPoiDetailMock = vi.fn()

vi.mock('@/api/search', () => ({
  searchPoi: (...args: unknown[]) => searchPoiMock(...args),
  fetchSuggestions: (...args: unknown[]) => fetchSuggestionsMock(...args),
  fetchSearchStatus: (...args: unknown[]) => fetchSearchStatusMock(...args),
  correctTerm: (...args: unknown[]) => correctTermMock(...args),
  fetchCities: (...args: unknown[]) => fetchCitiesMock(...args),
  fetchCategoryFacets: (...args: unknown[]) => fetchCategoryFacetsMock(...args),
  fetchPoiDetail: (...args: unknown[]) => fetchPoiDetailMock(...args)
}))

const pushMock = vi.fn()
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))

/* 埋点走内存队列 + 5 秒定时器，测试里换成空实现，只断言「有没有被调用」。 */
const trackClickMock = vi.fn()
const trackSearchMock = vi.fn()
const trackFavoriteMock = vi.fn()
const trackLikeMock = vi.fn()
const trackShareMock = vi.fn()
const enterDwellMock = vi.fn()
const leaveDwellMock = vi.fn()

vi.mock('@/telemetry/track', () => ({
  trackClick: (...args: unknown[]) => trackClickMock(...args),
  trackSearch: (...args: unknown[]) => trackSearchMock(...args),
  trackFavorite: (...args: unknown[]) => trackFavoriteMock(...args),
  trackLike: (...args: unknown[]) => trackLikeMock(...args),
  trackShare: (...args: unknown[]) => trackShareMock(...args),
  enterDwell: (...args: unknown[]) => enterDwellMock(...args),
  leaveDwell: () => leaveDwellMock()
}))

/* 详情弹窗通过 Teleport 挂到 body，组件根节点内查不到；测试查找时回退到 document。 */
const wrapperPrototype = VueWrapper.prototype as unknown as {
  find: (selector: string) => DOMWrapper<Element>
  findAll: (selector: string) => DOMWrapper<Element>[]
}
const originalFind = wrapperPrototype.find
const originalFindAll = wrapperPrototype.findAll

wrapperPrototype.find = function patchedFind(this: unknown, selector: string) {
  const local = originalFind.call(this, selector)
  if (local.exists()) return local
  const teleported = document.querySelector(selector)
  return teleported ? new DOMWrapper(teleported) : local
}

wrapperPrototype.findAll = function patchedFindAll(this: unknown, selector: string) {
  const local = originalFindAll.call(this, selector)
  if (local.length > 0) return local
  return Array.from(document.querySelectorAll(selector)).map((element) => new DOMWrapper(element))
}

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
  return { total: 0, page: 1, size: 12, hits: [] }
}

describe('SearchView', () => {
  beforeEach(() => {
    document.body.innerHTML = ''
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
    fetchPoiDetailMock.mockReset().mockResolvedValue({
      id: 5,
      name: '千岛湖',
      category: 'attraction',
      city: '杭州',
      district: '淳安县',
      address: '浙江省杭州市淳安县',
      summary: '淳安县千岛湖镇',
      detail: '千岛湖是人工湖。\n湖区面积 573 平方公里。',
      rating: 4.6,
      price: 130,
      priceUnit: '起',
      tags: ['湖泊', '亲子'],
      latitude: 29.6,
      longitude: 119.0,
      sourceName: '知识图谱·景点'
    })
    pushMock.mockReset()
    trackClickMock.mockReset()
    trackSearchMock.mockReset()
    trackFavoriteMock.mockReset()
    trackLikeMock.mockReset()
    trackShareMock.mockReset()
    enterDwellMock.mockReset()
    leaveDwellMock.mockReset()
    localStorage.clear()
  })

  it('挂载时查状态、拉分面，并按默认 Tab 先浏览一批景点', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(fetchSearchStatusMock).toHaveBeenCalled()
    expect(fetchCategoryFacetsMock).toHaveBeenCalled()
    // 空页面没有意义，进页面就应该有内容
    expect(searchPoiMock).toHaveBeenCalledWith({ page: 1, size: 12, category: 'attraction' })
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
    expect(searchPoiMock).toHaveBeenLastCalledWith({ page: 1, size: 12, category: 'restaurant' })
  })

  it('全部 Tab 不传 category，交由后端三类混排', async () => {
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper
      .findAll('.tab')
      .filter((t) => t.text().startsWith('全部'))[0]
      .trigger('click')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({ page: 1, size: 12 })
  })

  it('服务不可用时展示告警条', async () => {
    fetchSearchStatusMock.mockResolvedValue({ available: false })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.text()).toContain('检索后端当前不可用')
  })

  it('输入关键词后检索会带上 category 并渲染高亮', async () => {
    searchPoiMock.mockResolvedValue({ total: 2, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()
    await wrapper.find('input').setValue('千岛湖')
    await clickSearch(wrapper)

    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 12,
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
      size: 12,
      hits: [hit({ category: 'restaurant', price: 68, title: '知否火锅' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.text()).toContain('¥68/人')

    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 12,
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

    searchPoiMock.mockResolvedValueOnce({ total: 1, page: 1, size: 12, hits: [hit()] })
    await wrapper
      .findAll('button')
      .filter((b) => b.text() === '西溪湿地')[0]
      .trigger('click')
    await flushPromises()
    expect(searchPoiMock).toHaveBeenLastCalledWith({
      page: 1,
      size: 12,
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
      size: 12,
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

  it('每条结果都有「去这里」，点击后跳转规划页并自动发送想去的地点', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    const goButton = wrapper.findAll('button').filter((b) => b.text() === '去这里')
    expect(goButton).toHaveLength(1)
    await goButton[0].trigger('click')

    expect(pushMock).toHaveBeenCalledTimes(1)
    const target = pushMock.mock.calls[0][0]
    expect(target.name).toBe('planner')
    expect(target.query.prompt).toBe('我想去千岛湖')
    expect(target.query.autoSend).toBe('1')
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
      size: 12,
      category: 'attraction',
      keyword: '爬山'
    })

    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 12,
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
      size: 12,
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

  it('翻页是整页替换，不是追加', async () => {
    searchPoiMock.mockResolvedValueOnce({
      total: 30,
      page: 1,
      size: 12,
      hits: [hit({ id: 1, title: '西湖' }), hit({ id: 2, title: '灵隐寺' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.findAll('.card')).toHaveLength(2)

    searchPoiMock.mockResolvedValueOnce({
      total: 30,
      page: 2,
      size: 12,
      hits: [hit({ id: 3, title: '千岛湖' })]
    })
    await wrapper
      .findAll('.pager-btn')
      .filter((b) => b.text() === '2')[0]
      .trigger('click')
    await flushPromises()

    // 旧的一页要被换掉，不能留在上面
    expect(wrapper.findAll('.card')).toHaveLength(1)
    expect(wrapper.text()).toContain('千岛湖')
    expect(wrapper.text()).not.toContain('灵隐寺')
    expect(searchPoiMock).toHaveBeenLastCalledWith({ page: 2, size: 12, category: 'attraction' })
  })

  it('页码条给出首尾页与当前页附近的窗口，中间用省略号', async () => {
    searchPoiMock.mockResolvedValue({ total: 2071, page: 1, size: 12, hits: [] })
    const wrapper = mount(SearchView)
    await flushPromises()

    const labels = wrapper.findAll('.pager-btn').map((b) => b.text())
    // 上一页 / 1 2 3 ... 173 / 下一页
    expect(labels).toContain('173')
    expect(labels).toContain('上一页')
    expect(wrapper.findAll('.pager-gap')).toHaveLength(1)
    expect(wrapper.text()).toContain('第 1 / 173 页')
  })

  it('第一页时上一页禁用，最后一页时下一页禁用', async () => {
    searchPoiMock.mockResolvedValue({ total: 30, page: 1, size: 12, hits: [] })
    const first = mount(SearchView)
    await flushPromises()
    const prevOnFirst = first.findAll('.pager-btn').filter((b) => b.text() === '上一页')[0]
    const nextOnFirst = first.findAll('.pager-btn').filter((b) => b.text() === '下一页')[0]
    expect(prevOnFirst.attributes('disabled')).toBeDefined()
    expect(nextOnFirst.attributes('disabled')).toBeUndefined()

    searchPoiMock.mockResolvedValue({ total: 30, page: 3, size: 12, hits: [] })
    const last = mount(SearchView)
    await flushPromises()
    const prevOnLast = last.findAll('.pager-btn').filter((b) => b.text() === '上一页')[0]
    const nextOnLast = last.findAll('.pager-btn').filter((b) => b.text() === '下一页')[0]
    expect(prevOnLast.attributes('disabled')).toBeUndefined()
    expect(nextOnLast.attributes('disabled')).toBeDefined()
  })

  it('只有一页时不渲染页码条', async () => {
    searchPoiMock.mockResolvedValue({ total: 3, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.find('.pager').exists()).toBe(false)
  })

  it('点卡片打开详情抽屉，展示完整介绍与坐标', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()

    expect(fetchPoiDetailMock).toHaveBeenCalledWith(5)
    const drawer = wrapper.get('.drawer')
    expect(drawer.text()).toContain('千岛湖')
    expect(drawer.text()).toContain('人工湖')
    expect(drawer.text()).toContain('29.6000, 119.0000')
    expect(drawer.findAll('.drawer-tag')).toHaveLength(2)
  })

  it('详情加载失败时抽屉里给出错误提示，不影响列表', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    fetchPoiDetailMock.mockRejectedValue(new Error('详情加载失败'))
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()

    expect(wrapper.get('.drawer').text()).toContain('详情加载失败')
    expect(wrapper.findAll('.card')).toHaveLength(1)
  })

  it('抽屉可以用关闭按钮关掉', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()
    expect(wrapper.find('.drawer').exists()).toBe(true)

    await wrapper.get('.drawer-close').trigger('click')
    await flushPromises()
    expect(wrapper.find('.drawer').exists()).toBe(false)
  })

  it('卡片上的「去这里」不会顺带打开详情抽屉', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card .go-plan').trigger('click')
    await flushPromises()

    expect(wrapper.find('.drawer').exists()).toBe(false)
    expect(pushMock).toHaveBeenCalledTimes(1)
  })

  it('卡片封面按名称生成稳定的渐变色和首字', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    const cover = wrapper.get('.cover')
    expect(cover.attributes('style')).toContain('--cover-from')
    expect(cover.get('.cover-glyph').text()).toBe('千')
  })

  it('副标题只是地名堆叠时不渲染', async () => {
    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 12,
      hits: [hit({ summary: '大理大理市', city: '大理', title: '洱海' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()
    expect(wrapper.find('.summary').exists()).toBe(false)
  })

  /* ---------------- 画像采集点 ---------------- */

  it('点卡片会记录点击并开始停留计时，关抽屉时结算', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()

    expect(trackClickMock).toHaveBeenCalledWith({
      targetType: 'ATTRACTION',
      targetId: '5',
      targetName: '千岛湖'
    })
    expect(enterDwellMock).toHaveBeenCalledTimes(1)

    await wrapper.get('.drawer-close').trigger('click')
    await flushPromises()
    expect(leaveDwellMock).toHaveBeenCalledTimes(1)
  })

  it('餐厅结果点击时对象类型上报为 RESTAURANT', async () => {
    searchPoiMock.mockResolvedValue({
      total: 1,
      page: 1,
      size: 12,
      hits: [hit({ category: 'restaurant', title: '外婆家' })]
    })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()

    expect(trackClickMock).toHaveBeenCalledWith({
      targetType: 'RESTAURANT',
      targetId: '5',
      targetName: '外婆家'
    })
  })

  it('提交关键词检索时记录检索词与当时的类别', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('input[placeholder]').setValue('火锅')
    await clickSearch(wrapper)

    expect(trackSearchMock).toHaveBeenCalledWith('火锅')
  })

  it('切 Tab 记录品类偏好，翻页不重复记检索词', async () => {
    searchPoiMock.mockResolvedValue({ total: 30, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.findAll('.tab').filter((t) => t.text().startsWith('酒店'))[0].trigger('click')
    await flushPromises()
    expect(trackClickMock).toHaveBeenCalledWith({
      targetType: 'PAGE',
      targetId: 'search:tab:hotel',
      targetName: '酒店'
    })

    trackSearchMock.mockClear()
    await wrapper.findAll('.pager-btn').filter((b) => b.text() === '2')[0].trigger('click')
    await flushPromises()
    expect(trackSearchMock).not.toHaveBeenCalled()
  })

  it('收藏按钮切换状态，只有新增收藏那一次上报', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    const fav = wrapper.get('.fav-btn')
    expect(fav.text()).toBe('♡')

    await fav.trigger('click')
    await flushPromises()
    expect(trackFavoriteMock).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.fav-btn').text()).toBe('♥')

    // 再点一次是取消收藏，不能又给画像加一次权重
    await wrapper.get('.fav-btn').trigger('click')
    await flushPromises()
    expect(trackFavoriteMock).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.fav-btn').text()).toBe('♡')
  })

  it('抽屉里点想去会记录一次并跳转新规划对话，分享仍可正常上报', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card').trigger('click')
    await flushPromises()

    const actions = wrapper.findAll('.action-btn')
    await actions[2].trigger('click')
    await flushPromises()
    expect(trackShareMock).toHaveBeenCalledTimes(1)

    await actions[0].trigger('click')
    await flushPromises()

    expect(trackLikeMock).toHaveBeenCalledTimes(1)
    expect(pushMock).toHaveBeenCalledTimes(1)
    const target = pushMock.mock.calls[0][0]
    expect(target.name).toBe('planner')
    expect(target.query.prompt).toBe('我想去千岛湖')
    expect(target.query.autoSend).toBe('1')
    expect(wrapper.find('.drawer').exists()).toBe(false)
  })

  it('卡片上的「去这里」记录为行程转化意图', async () => {
    searchPoiMock.mockResolvedValue({ total: 1, page: 1, size: 12, hits: [hit()] })
    const wrapper = mount(SearchView)
    await flushPromises()

    await wrapper.get('.card .go-plan').trigger('click')
    await flushPromises()

    expect(trackClickMock).toHaveBeenCalledWith({
      targetType: 'ITINERARY',
      targetId: '5',
      targetName: '千岛湖'
    })
  })
})