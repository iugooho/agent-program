import { reactive } from 'vue'

/**
 * 开屏动画状态：页面首次进入展示一次；点击品牌标识可主动重播。
 * 独立于某个页面组件，路由切换不会销毁正在播放的转场。
 */
export const splashState = reactive({
  visible: true,
  runId: 0
})

/** 重播开屏。 */
export function playSplash(): void {
  splashState.runId += 1
  splashState.visible = true
}
