<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

import brandLogo from '@/assets/tripstar-logo-icon.png'
import { splashState } from '@/utils/splash'

/** 开屏最短节奏：约 2.3 秒完成，点击或按键可立即推进。 */
const MIN_DURATION = 2300
const FADE_DURATION = 820
const ARMED_HOLD = 360

defineOptions({ name: 'TripStarSplash' })

const armed = ref(false)
const leaving = ref(false)
const loaded = ref(false)
const reducedMotion = ref(false)
const track = ref<HTMLElement | null>(null)
const trackFill = ref<HTMLElement | null>(null)
const percentLabel = ref<HTMLElement | null>(null)
const stageLabel = ref<HTMLElement | null>(null)

let rafId = 0
let startAt = 0
let lastPaint = 0
let enterTimer = 0
let leaveTimer = 0
let loadFallbackTimer = 0
let progress = 0
let renderedPercent = -1
let previousOverflow = ''

function stageFor(value: number): string {
  if (value >= 100) return '旅程已就绪'
  if (value >= 72) return '编排旅途灵感'
  if (value >= 40) return '校准世界坐标'
  return '唤醒目的地'
}

function stopLoop(): void {
  if (rafId) cancelAnimationFrame(rafId)
  rafId = 0
}

function clearTimers(): void {
  window.clearTimeout(enterTimer)
  window.clearTimeout(leaveTimer)
  window.clearTimeout(loadFallbackTimer)
  enterTimer = 0
  leaveTimer = 0
  loadFallbackTimer = 0
}

function releaseScroll(): void {
  document.documentElement.style.overflow = previousOverflow
}

function paint(value: number): void {
  const next = Math.round(Math.min(100, Math.max(0, value)))
  progress = next
  // 高频进度直接写 DOM 样式与文本，不触发整个组件的响应式重渲染。
  if (trackFill.value) trackFill.value.style.transform = `scale3d(${next / 100}, 1, 1)`
  // 进度条每帧只改合成层；数字按约 10fps 更新，避免每次跳动都重排文字。
  if (next === 100 || next === 0 || Math.abs(next - renderedPercent) >= 4) {
    renderedPercent = next
    if (percentLabel.value) percentLabel.value.textContent = String(next)
    track.value?.setAttribute('aria-valuenow', String(next))
  }
  if (stageLabel.value) {
    const nextStage = stageFor(next)
    if (stageLabel.value.textContent !== nextStage) stageLabel.value.textContent = nextStage
  }
  if (next >= 100 && !armed.value) {
    armed.value = true
    enterTimer = window.setTimeout(() => enter(), ARMED_HOLD)
  }
}

function tick(now: number): void {
  if (document.hidden) {
    rafId = requestAnimationFrame(tick)
    return
  }
  if (!lastPaint) lastPaint = now
  // 约 30fps：进度条够顺滑，也不抢主线程资源。
  if (now - lastPaint >= 32) {
    lastPaint = now
    let next = Math.min(100, ((now - startAt) / MIN_DURATION) * 100)
    // 资源未就绪先停在 92%，不假装已经完成。
    if (!loaded.value) next = Math.min(next, 92)
    paint(Math.max(progress, next))
  }
  rafId = progress < 100 ? requestAnimationFrame(tick) : 0
}

function start(): void {
  stopLoop()
  clearTimers()
  leaving.value = false
  armed.value = false
  loaded.value = false
  progress = 0
  renderedPercent = -1
  lastPaint = 0
  paint(0)
  previousOverflow = document.documentElement.style.overflow
  document.documentElement.style.overflow = 'hidden'
  reducedMotion.value =
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches

  if (reducedMotion.value) {
    loaded.value = true
    paint(100)
    return
  }

  startAt = performance.now()
  rafId = requestAnimationFrame(tick)
  const logo = new Image()
  logo.src = brandLogo
  const markLoaded = (): void => {
    if (loaded.value) return
    loaded.value = true
    if (!startAt) startAt = performance.now()
    if (progress >= 100 && !armed.value) paint(100)
  }
  Promise.all([
    logo.decode ? logo.decode().catch(() => undefined) : Promise.resolve(),
    document.fonts ? document.fonts.ready.catch(() => undefined) : Promise.resolve()
  ]).then(markLoaded)
  // 字体或解码在极端环境卡住时仍可自然进入，但不让用户干等。
  loadFallbackTimer = window.setTimeout(markLoaded, 2600)
}

function finishEnter(): void {
  if (leaving.value) return
  leaving.value = true
  releaseScroll()
  leaveTimer = window.setTimeout(
    () => {
      splashState.visible = false
      leaving.value = false
    },
    reducedMotion.value ? 180 : FADE_DURATION
  )
}

function enter(force = false): void {
  if (leaving.value || !splashState.visible) return
  if (!armed.value && !force) {
    loaded.value = true
    paint(100)
    enterTimer = window.setTimeout(finishEnter, 140)
    return
  }
  finishEnter()
}

function onTap(): void {
  enter()
}

function onKeydown(event: KeyboardEvent): void {
  if (!splashState.visible || leaving.value) return
  const target = event.target
  if (
    target instanceof Element &&
    target.closest('input, textarea, select, button, a, [contenteditable="true"], [role="textbox"]')
  ) {
    return
  }
  if (event.key === 'Escape' || event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    enter()
  }
}

watch(
  () => splashState.runId,
  () => {
    if (splashState.visible) start()
  }
)

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  if (splashState.visible) start()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  stopLoop()
  clearTimers()
  releaseScroll()
})
</script>

<template>
  <div
    v-if="splashState.visible"
    class="splash"
    :class="{ 'is-armed': armed, 'is-leaving': leaving, 'is-reduced': reducedMotion }"
    role="dialog"
    aria-modal="true"
    aria-label="TripStar 开屏动画，点击或按回车进入网站"
    tabindex="0"
    @click="onTap"
  >
    <div class="splash__aurora" aria-hidden="true">
      <span class="splash__orb splash__orb--teal"></span>
      <span class="splash__orb splash__orb--gold"></span>
      <span class="splash__stars"></span>
      <span class="splash__grain"></span>
      <span class="splash__vignette"></span>
    </div>

    <div class="splash__inner">
      <div class="compass" aria-hidden="true">
        <span class="compass__ring compass__ring--outer"></span>
        <span class="compass__ring compass__ring--dashed"></span>
        <span class="compass__orbit"><i></i></span>
        <span class="compass__halo"></span>
        <div class="compass__core">
          <img :src="brandLogo" alt="" decoding="async" />
        </div>
        <span class="compass__tick compass__tick--n">N</span>
        <span class="compass__tick compass__tick--e">E</span>
        <span class="compass__tick compass__tick--s">S</span>
        <span class="compass__tick compass__tick--w">W</span>
      </div>

      <p class="splash__kicker"><span></span> TRIPSTAR · INTELLIGENT VOYAGE <span></span></p>
      <h1 class="splash__title">旅行智能规划平台</h1>
      <p class="splash__tagline">让每一段旅程，都从一束灵感开始。</p>

      <div
        ref="track"
        class="splash__track"
        role="progressbar"
        aria-label="开场加载进度"
        aria-valuenow="0"
        aria-valuemin="0"
        aria-valuemax="100"
      >
        <i ref="trackFill"></i>
      </div>
      <div class="splash__meta">
        <span><i class="splash__signal"></i><span ref="stageLabel">唤醒目的地</span></span>
        <span class="splash__percent"><span ref="percentLabel">0</span><small>%</small></span>
      </div>
      <p class="splash__hint">
        {{ armed ? '点击任意处 · 开启旅程' : '点击任意处或按 Enter 加速进入' }}
      </p>
    </div>
  </div>
</template>

<style scoped>
.splash {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: grid;
  place-items: center;
  overflow: hidden;
  color: #f7f0df;
  cursor: pointer;
  outline: none;
  background:
    radial-gradient(60% 52% at 50% 44%, rgba(21, 87, 77, 0.72) 0%, rgba(5, 24, 28, 0.96) 60%),
    #030d11;
  contain: strict;
  transition:
    opacity 0.82s cubic-bezier(0.22, 0.9, 0.24, 1),
    transform 0.82s cubic-bezier(0.22, 0.9, 0.24, 1);
}

.splash.is-leaving {
  opacity: 0;
  transform: scale(1.035);
  pointer-events: none;
}

.splash__aurora,
.splash__aurora span {
  position: absolute;
  pointer-events: none;
}

.splash__aurora {
  inset: 0;
  overflow: hidden;
}

.splash__orb {
  border-radius: 50%;
}

.splash__orb--teal {
  top: -18%;
  left: -8%;
  width: 72vw;
  height: 72vw;
  background: radial-gradient(
    circle,
    rgba(34, 160, 145, 0.26),
    rgba(34, 160, 145, 0.1) 36%,
    transparent 68%
  );
}

.splash__orb--gold {
  right: -18%;
  bottom: -30%;
  width: 70vw;
  height: 70vw;
  background: radial-gradient(
    circle,
    rgba(238, 158, 86, 0.22),
    rgba(238, 158, 86, 0.08) 36%,
    transparent 68%
  );
}

.splash__stars {
  inset: 0;
  opacity: 0.5;
  background-image:
    radial-gradient(circle at 18% 28%, rgba(255, 244, 218, 0.8) 0 1px, transparent 2px),
    radial-gradient(circle at 78% 18%, rgba(255, 244, 218, 0.65) 0 1px, transparent 2px),
    radial-gradient(circle at 66% 72%, rgba(157, 235, 225, 0.6) 0 1.2px, transparent 2.5px),
    radial-gradient(circle at 26% 78%, rgba(255, 220, 164, 0.55) 0 1px, transparent 2px),
    radial-gradient(circle at 88% 58%, rgba(255, 244, 218, 0.55) 0 1px, transparent 2px);
}

.splash__grain {
  inset: 0;
  opacity: 0.045;
  background-image: url("data:image/svg+xml,%3Csvg viewBox='0 0 180 180' xmlns='http://www.w3.org/2000/svg'%3E%3Cfilter id='n'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='.9' numOctaves='3' stitchTiles='stitch'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23n)' opacity='.9'/%3E%3C/svg%3E");
}

.splash__vignette {
  inset: 0;
  background:
    radial-gradient(56% 44% at 50% 48%, rgba(255, 205, 148, 0.08), transparent 70%),
    radial-gradient(85% 80% at 50% 50%, transparent 45%, rgba(1, 7, 10, 0.62) 100%);
}

.splash__inner {
  position: relative;
  z-index: 1;
  display: grid;
  justify-items: center;
  width: min(90vw, 820px);
  padding: 24px;
  text-align: center;
}

.compass {
  position: relative;
  display: grid;
  width: clamp(184px, 24vw, 238px);
  aspect-ratio: 1;
  margin-bottom: 30px;
  place-items: center;
}

.compass__halo {
  position: absolute;
  inset: 16%;
  border-radius: 50%;
  background: radial-gradient(
    circle,
    rgba(255, 195, 128, 0.4),
    rgba(45, 190, 170, 0.12) 48%,
    transparent 72%
  );
}

.compass__ring {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}

.compass__ring--outer {
  inset: -8%;
  border: 1px solid rgba(255, 234, 202, 0.16);
  box-shadow:
    inset 0 0 36px rgba(108, 225, 206, 0.06),
    0 0 60px rgba(108, 225, 206, 0.05);
}

.compass__ring--dashed {
  inset: -20%;
  border: 1px dashed rgba(255, 223, 170, 0.23);
}

.compass__orbit {
  position: absolute;
  inset: -20%;
  border-radius: 50%;
  animation: splash-spin 14s linear infinite;
  will-change: transform;
}

.compass__orbit i {
  position: absolute;
  top: -3px;
  left: 50%;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #ffe0ad;
  box-shadow:
    0 0 0 4px rgba(255, 213, 146, 0.13),
    0 0 18px 4px rgba(255, 193, 115, 0.75);
  transform: translateX(-50%);
}

.compass__core {
  position: relative;
  display: grid;
  width: 66%;
  aspect-ratio: 1;
  overflow: hidden;
  place-items: center;
  border: 1px solid rgba(255, 244, 222, 0.42);
  border-radius: 50%;
  background: rgba(239, 249, 244, 0.92);
  box-shadow:
    0 28px 66px -20px rgba(0, 0, 0, 0.8),
    0 0 0 10px rgba(255, 255, 255, 0.035),
    inset 0 1px 0 rgba(255, 255, 255, 0.8);
  animation: splash-lens 1.25s cubic-bezier(0.22, 0.9, 0.24, 1) both;
}

.compass__core::after {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  background: linear-gradient(
    125deg,
    rgba(255, 255, 255, 0.32),
    transparent 38%,
    transparent 68%,
    rgba(255, 199, 134, 0.16)
  );
  content: '';
}

.compass__core img {
  display: block;
  width: 88%;
  height: 88%;
  border-radius: 50%;
  object-fit: cover;
}

.compass__tick {
  position: absolute;
  color: rgba(255, 235, 206, 0.55);
  font-family: 'Georgia', 'Times New Roman', serif;
  font-size: 9px;
  letter-spacing: 0.08em;
}

.compass__tick--n {
  top: -10%;
}
.compass__tick--e {
  right: -13%;
  top: 50%;
  transform: translateY(-50%);
}
.compass__tick--s {
  bottom: -10%;
}
.compass__tick--w {
  left: -14%;
  top: 50%;
  transform: translateY(-50%);
}

.splash__kicker {
  display: flex;
  align-items: center;
  gap: 13px;
  margin: 0 0 17px;
  color: rgba(255, 220, 171, 0.82);
  font-family: 'Aptos', 'Segoe UI', sans-serif;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.31em;
  animation: splash-rise 0.9s 0.24s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.splash__kicker span {
  width: 30px;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(255, 214, 158, 0.68));
}

.splash__kicker span:last-child {
  background: linear-gradient(90deg, rgba(255, 214, 158, 0.68), transparent);
}

.splash__title {
  margin: 0;
  color: #fbf3e3;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', 'SimSun', serif;
  font-size: clamp(32px, 4.5vw, 55px);
  font-weight: 400;
  letter-spacing: 0.16em;
  text-indent: 0.16em;
  text-shadow: 0 8px 42px rgba(0, 0, 0, 0.52);
  animation: splash-title 1.1s 0.3s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.splash__tagline {
  margin: 16px 0 34px;
  color: rgba(225, 240, 233, 0.66);
  font-family: 'STKaiti', 'KaiTi', 'Noto Serif SC', serif;
  font-size: clamp(13px, 1.4vw, 16px);
  letter-spacing: 0.2em;
  animation: splash-rise 0.9s 0.5s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.splash__track {
  position: relative;
  width: min(320px, 64vw);
  height: 2px;
  overflow: hidden;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.1);
}

.splash__track i {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: linear-gradient(90deg, #58dac9, #ffe0a3 72%, #ffc276);
  box-shadow: 0 0 18px rgba(255, 205, 139, 0.62);
  transform-origin: left center;
  will-change: transform;
}

.splash__meta {
  display: flex;
  justify-content: space-between;
  width: min(320px, 64vw);
  margin-top: 12px;
  color: rgba(239, 244, 233, 0.64);
  font-size: 11px;
  letter-spacing: 0.14em;
}

.splash__meta > span {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.splash__signal {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #7de8d8;
  box-shadow: 0 0 10px #7de8d8;
}

.splash__percent {
  display: inline-block;
  min-width: 2.3em;
  color: rgba(255, 226, 179, 0.9);
  font-family: 'Georgia', serif;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.04em;
  text-align: right;
}

.splash__percent small {
  margin-left: 2px;
  font-size: 8px;
  opacity: 0.62;
}

.splash__hint {
  margin: 28px 0 0;
  color: rgba(223, 237, 230, 0.42);
  font-size: 11px;
  letter-spacing: 0.15em;
  transition: color 0.35s ease;
}

.splash.is-armed .splash__hint {
  color: rgba(255, 224, 173, 0.88);
}

@keyframes splash-lens {
  from {
    opacity: 0;
    transform: scale3d(0.72, 0.72, 1);
  }
  to {
    opacity: 1;
    transform: scale3d(1, 1, 1);
  }
}

@keyframes splash-title {
  from {
    opacity: 0;
    transform: translate3d(0, 16px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes splash-rise {
  from {
    opacity: 0;
    transform: translate3d(0, 12px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@keyframes splash-spin {
  to {
    transform: rotate(360deg);
  }
}

.is-reduced .compass__orbit,
.is-reduced .compass__core {
  animation: none;
}

@media (max-width: 560px) {
  .compass {
    width: 170px;
    margin-bottom: 34px;
  }

  .splash__kicker {
    gap: 8px;
    font-size: 8px;
    letter-spacing: 0.22em;
  }

  .splash__kicker span {
    width: 16px;
  }

  .splash__title {
    font-size: 30px;
    letter-spacing: 0.1em;
    text-indent: 0.1em;
  }

  .splash__tagline {
    margin-bottom: 28px;
    letter-spacing: 0.11em;
  }
}
</style>
