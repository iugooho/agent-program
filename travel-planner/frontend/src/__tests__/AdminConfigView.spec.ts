import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

// vi.mock 会被提升到文件顶部，桩必须用 hoisted 先建，否则工厂里拿不到
const { get, post, put } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }))

vi.mock('@/api/http', () => ({
  http: { get, post, put }
}))

import AdminConfigView from '@/views/AdminConfigView.vue'

describe('AdminConfigView（运营配置）', () => {
  beforeEach(() => {
    get.mockReset()
    post.mockReset()
    put.mockReset()
    get.mockImplementation((url: string) => {
      if (url === '/v1/admin/prompts') {
        return Promise.resolve({ data: { data: [] } })
      }
      return Promise.resolve({ data: { data: [] } })
    })
  })

  it('一进来就同时拉话术与线路，空态给的是"还没配置"而不是报错', async () => {
    const wrapper = mount(AdminConfigView)
    await flushPromises()

    expect(get).toHaveBeenCalledWith('/v1/admin/prompts')
    expect(get).toHaveBeenCalledWith('/v1/admin/product-lines', { params: {} })
    expect(wrapper.text()).toContain('还没有配置过任何话术键')
  })

  it('切换线路库后能看到新建表单与状态过滤', async () => {
    const wrapper = mount(AdminConfigView)
    await flushPromises()

    const tab = wrapper.findAll('button').find((node) => node.text() === '线路库')
    await tab!.trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('新建线路')
    expect(wrapper.text()).toContain('上架前会校验名称、城市、天数、价格')
  })

  it('发布话术会带上风格标签并刷新列表', async () => {
    const wrapper = mount(AdminConfigView)
    await flushPromises()

    const inputs = wrapper.findAll('input')
    // 第一个是话术键，第二个是风格标签，textarea 是正文
    await inputs[0].setValue('writer.system')
    await wrapper.find('textarea').setValue('说话干脆，不端不装')
    put.mockResolvedValue({ data: { data: {} } })

    const publish = wrapper.findAll('button').find((node) => node.text().includes('发布新版本'))
    await publish!.trigger('click')
    await flushPromises()

    expect(put).toHaveBeenCalledWith(
      '/v1/admin/prompts/writer.system',
      expect.objectContaining({
        styleTag: 'default',
        content: '说话干脆，不端不装'
      })
    )
    expect(wrapper.text()).toContain('已发布为新版本')
  })
})
