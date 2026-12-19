import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import SplashIntro from '@/components/SplashIntro.vue'
import { playSplash, splashState } from '@/utils/splash'

function stubReducedMotion(reduced: boolean): void {
  Object.defineProperty(window, 'matchMedia', {
    configurable: true,
    value: vi.fn().mockImplementation((query: string) => ({
      matches: query.includes('prefers-reduced-motion') ? reduced : false,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn()
    }))
  })
}

describe('TripStar 开屏', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    splashState.visible = true
    splashState.runId = 0
  })

  afterEach(() => {
    splashState.visible = false
    document.documentElement.style.overflow = ''
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('减少动态效果时展示静态标识并自动收起，不锁死页面滚动', async () => {
    stubReducedMotion(true)
    const wrapper = mount(SplashIntro)
    await nextTick()

    expect(wrapper.find('.splash').classes()).toContain('is-reduced')
    expect(wrapper.text()).toContain('旅行智能规划平台')
    expect(document.documentElement.style.overflow).toBe('hidden')

    await vi.advanceTimersByTimeAsync(600)
    await nextTick()

    expect(splashState.visible).toBe(false)
    expect(wrapper.find('.splash').exists()).toBe(false)
    expect(document.documentElement.style.overflow).toBe('')
    wrapper.unmount()
  })

  it('点击任意处立即推进到 100% 并淡出，品牌操作可再次播放', async () => {
    stubReducedMotion(false)
    const wrapper = mount(SplashIntro)

    await wrapper.find('.splash').trigger('click')
    await vi.advanceTimersByTimeAsync(140)
    await nextTick()
    expect(wrapper.find('.splash').classes()).toContain('is-leaving')
    expect(wrapper.find('.splash__percent').text()).toContain('100')

    await vi.advanceTimersByTimeAsync(900)
    await nextTick()
    expect(splashState.visible).toBe(false)
    expect(wrapper.find('.splash').exists()).toBe(false)

    playSplash()
    await nextTick()
    expect(wrapper.find('.splash').exists()).toBe(true)
    wrapper.unmount()
  })
})
