<script setup lang="ts">
import { defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { trackClick, trackSearch } from '@/telemetry/track'

const ChinaExplorer = defineAsyncComponent(() => import('@/components/ChinaExplorer.vue'))

const router = useRouter()
const route = useRoute()

const prompt = ref('')
const explorerSection = ref<HTMLElement | null>(null)

const quickPrompts = [
  { label: '云南 · 风花雪月', value: '成都出发，去云南5天4晚，两个人，预算8000，休闲不累' },
  { label: '杭州 · 亲子慢游', value: '上海出发，去杭州3天2晚，一家三口带孩子，预算4500，节奏轻松' },
  {
    label: '泉州 · 世遗漫步',
    value: '厦门出发，去泉州2天1晚，两个人，预算2000，喜欢古城文化和美食'
  }
]

const features = [
  {
    no: '01',
    title: '多 Agent 协同',
    desc: '需求澄清、目的地调研、行程编排与校验并行推进，让每一站都有依据。',
    tone: 'teal'
  },
  {
    no: '02',
    title: '实时行程推演',
    desc: '景点动线、交通接驳、用餐节奏与预算同步校核，每次调整都即时反馈。',
    tone: 'gold'
  },
  {
    no: '03',
    title: '可追溯的旅行灵感',
    desc: '工具证据与旅行知识图谱相连，推荐不止于“感觉不错”，更能说明为什么。',
    tone: 'sea'
  }
]

function generateTrip(): void {
  const text = prompt.value.trim()
  if (text) {
    // 首页搜索框记录的是用户的原始旅行意图；真正提交规划由 Planner 的 send 记录。
    trackSearch(text)
    void router.push({ name: 'planner', query: { prompt: text, autoSend: '1' } })
    return
  }
  void router.push({ name: 'planner' })
}

function scrollToExplorer(): void {
  explorerSection.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function openExplorerFromCue(): void {
  trackClick({ targetType: 'PAGE', targetId: 'home:map', targetName: '中国旅行灵感地图' })
  scrollToExplorer()
}

/** 地图资料卡选好景点、天数和偏好后，直接带着完整上下文进入小风的规划会话。 */
function planFromExplorer(planPrompt: string): void {
  void router.push({ name: 'planner', query: { prompt: planPrompt, autoSend: '1' } })
}

function applySuggestion(value: string, index: number): void {
  trackClick({
    targetType: 'PAGE',
    targetId: `home:inspiration:${index + 1}`,
    targetName: `灵感 · ${quickPrompts[index]?.label ?? '示例'}`
  })
  prompt.value = value
  void nextTick(() => {
    document.querySelector<HTMLInputElement>('.search-bar__input')?.focus({ preventScroll: true })
  })
}

let spotFrame = 0
let spotTarget: HTMLElement | null = null
let spotX = 0
let spotY = 0

/** 卡片跟随指针的柔光：独立光斑只做 translate3d，不重绘渐变、不写父级自定义属性。 */
function moveSpotlight(event: PointerEvent): void {
  const card = event.currentTarget as HTMLElement | null
  const spot = card?.querySelector<HTMLElement>('.feature-card__spot')
  if (!card || !spot) return
  const rect = card.getBoundingClientRect()
  spotX = event.clientX - rect.left
  spotY = event.clientY - rect.top
  spotTarget = spot
  if (spotFrame) return
  spotFrame = requestAnimationFrame(() => {
    spotFrame = 0
    if (spotTarget) spotTarget.style.transform = `translate3d(${spotX}px, ${spotY}px, 0)`
  })
}

onMounted(async () => {
  if (route.query.section === 'destinations' || route.query.section === 'map') {
    await nextTick()
    requestAnimationFrame(() => scrollToExplorer())
  }
})

onBeforeUnmount(() => {
  if (spotFrame) cancelAnimationFrame(spotFrame)
})
</script>

<template>
  <section class="home">
    <div class="hero">
      <div class="hero__scrim" aria-hidden="true"></div>
      <div class="hero__beam" aria-hidden="true"></div>
      <div class="hero__dust" aria-hidden="true"></div>
      <span class="hero__coordinate hero__coordinate--left" aria-hidden="true"
        >30°40′N · 104°03′E</span
      >
      <span class="hero__coordinate hero__coordinate--right" aria-hidden="true"
        >YOUR NEXT STORY · 2026</span
      >

      <div class="hero__content">
        <p class="hero__eyebrow">
          <span class="hero__signal" aria-hidden="true"></span>
          NEXT-GENERATION TRAVEL STUDIO
          <span class="hero__eyebrow-sep" aria-hidden="true"></span>
          <span>灵感启程</span>
        </p>

        <h1 class="hero__title">
          <span class="hero__title-soft">一句话</span
          ><span class="hero__title-accent">生成行程</span>
        </h1>
        <p class="hero__subtitle">
          告诉小风出发地、目的地、天数、人数和预算。多 Agent
          协作推演交通、住宿、餐饮与景点，把模糊的向往变成可出发的路线。
        </p>

        <form class="search-bar" @submit.prevent="generateTrip">
          <span class="search-bar__icon" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <circle cx="12" cy="12" r="8.2" opacity=".48" />
              <path d="m15.8 8.2-2.1 5.5-5.5 2.1 2.1-5.5 5.5-2.1Z" stroke-linejoin="round" />
            </svg>
          </span>
          <input
            v-model.trim="prompt"
            class="search-bar__input"
            type="text"
            placeholder="成都出发，去云南5天4晚，两个人，预算8000，休闲不累"
            aria-label="输入旅行需求"
          />
          <button class="search-bar__submit" type="submit">
            <span>生成行程</span>
            <svg
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.9"
              aria-hidden="true"
            >
              <path d="M5 12h13M13 7l5 5-5 5" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
        </form>

        <div class="suggestion-row" aria-label="旅行灵感示例">
          <span class="suggestion-row__label">试试灵感</span>
          <button
            v-for="(item, index) in quickPrompts"
            :key="item.label"
            type="button"
            class="suggestion-chip"
            @click="applySuggestion(item.value, index)"
          >
            {{ item.label }}
          </button>
        </div>

        <div class="feature-grid">
          <article
            v-for="(item, index) in features"
            :key="item.no"
            class="feature-card"
            :class="`feature-card--${item.tone}`"
            :style="{ '--delay': `${index * 90}ms` }"
            @pointermove="moveSpotlight"
          >
            <span class="feature-card__spot" aria-hidden="true"></span>
            <span class="feature-card__index">{{ item.no }}</span>
            <span class="feature-card__glyph" aria-hidden="true">
              <svg
                v-if="item.tone === 'teal'"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.5"
              >
                <circle cx="12" cy="12" r="2.2" />
                <path
                  d="M12 2.8v3M12 18.2v3M2.8 12h3M18.2 12h3M5.5 5.5l2.1 2.1M16.4 16.4l2.1 2.1M18.5 5.5l-2.1 2.1M7.6 16.4l-2.1 2.1"
                  stroke-linecap="round"
                />
              </svg>
              <svg
                v-else-if="item.tone === 'gold'"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.5"
              >
                <path
                  d="M4 17.5c3.2-7 6.3-10.3 9.3-10.3 2.3 0 3.8 1.6 3.8 3.8 0 3.2-3.1 6.5-9.3 9.3"
                  stroke-linecap="round"
                />
                <path
                  d="M16.3 13.5c1.6-.3 2.6 0 3.7 1M5.2 9.1c-.3-1.7 0-2.8 1.2-4M10.1 6.4c.2-1.5.8-2.3 2-3.1"
                  stroke-linecap="round"
                />
              </svg>
              <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
                <path
                  d="M12 3.2 14.4 9l6.1.5-4.7 4 1.5 6-5.3-3.3-5.3 3.3 1.5-6-4.7-4L9.6 9 12 3.2Z"
                  stroke-linejoin="round"
                />
                <circle cx="12" cy="12" r="1.7" />
              </svg>
            </span>
            <h2>{{ item.title }}</h2>
            <p>{{ item.desc }}</p>
          </article>
        </div>

        <button class="scroll-cue" type="button" @click="openExplorerFromCue">
          <span class="scroll-cue__mouse" aria-hidden="true"><i></i></span>
          <span>向下探索中国旅行地图</span>
        </button>
      </div>
    </div>

    <section
      id="china-explorer"
      ref="explorerSection"
      class="explorer-section"
      aria-labelledby="explorer-title"
    >
      <ChinaExplorer @plan="planFromExplorer" />
    </section>
  </section>
</template>

<style scoped>
.home {
  box-sizing: border-box;
  width: calc(100% + 48px);
  min-height: 100vh;
  min-height: 100dvh;
  margin: -24px -24px -24px;
  overflow: hidden;
  color: #f8f1e3;
  background-color: #031218;
}

.hero {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  min-height: 100dvh;
  padding: 128px clamp(18px, 4vw, 48px) 58px;
  background-image:
    radial-gradient(
      72% 68% at 50% 38%,
      rgba(2, 19, 25, 0.32),
      rgba(2, 17, 23, 0.14) 46%,
      rgba(2, 14, 20, 0.52) 100%
    ),
    linear-gradient(
      180deg,
      rgba(2, 16, 22, 0.48) 0%,
      rgba(3, 24, 29, 0.16) 34%,
      rgba(3, 22, 27, 0.5) 72%,
      #031218 100%
    ),
    url('@/assets/world-travel-hero.jpg');
  background-position: center center;
  background-repeat: no-repeat;
  background-size: cover;
}

.explorer-section {
  position: relative;
  z-index: 3;
  background: #031218;
}

.hero__scrim,
.hero__beam,
.hero__dust {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.hero__scrim {
  background:
    radial-gradient(
      closest-side at 50% 39%,
      rgba(3, 22, 27, 0.5) 0%,
      rgba(3, 21, 26, 0.27) 52%,
      transparent 100%
    ),
    linear-gradient(
      90deg,
      rgba(2, 14, 19, 0.38),
      transparent 28%,
      transparent 72%,
      rgba(2, 14, 19, 0.38)
    );
}

.hero__beam {
  inset: -40% 12% auto;
  height: 130%;
  opacity: 0.24;
  background: conic-gradient(
    from 190deg at 50% 0%,
    transparent 0deg,
    rgba(255, 228, 176, 0.32) 14deg,
    transparent 28deg
  );
  transform: rotate(-7deg);
}

.hero__dust {
  opacity: 0.42;
  background-image:
    radial-gradient(circle at 18% 36%, rgba(255, 237, 201, 0.9) 0 1px, transparent 2px),
    radial-gradient(circle at 76% 22%, rgba(255, 226, 175, 0.8) 0 1px, transparent 2px),
    radial-gradient(circle at 88% 58%, rgba(172, 241, 230, 0.72) 0 1px, transparent 2px),
    radial-gradient(circle at 28% 70%, rgba(255, 229, 183, 0.6) 0 1px, transparent 2px);
}

.hero__coordinate {
  position: absolute;
  z-index: 1;
  top: 51%;
  color: rgba(255, 231, 193, 0.38);
  font-family: 'Georgia', 'Times New Roman', serif;
  font-size: 9px;
  letter-spacing: 0.24em;
  writing-mode: vertical-rl;
}

.hero__coordinate--left {
  left: clamp(20px, 4.5vw, 68px);
}

.hero__coordinate--right {
  right: clamp(20px, 4.5vw, 68px);
  transform: rotate(180deg);
}

.hero__content {
  position: relative;
  z-index: 2;
  width: min(1120px, 100%);
  text-align: center;
}

.hero__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 11px;
  margin: 0 0 23px;
  padding: 8px 15px 8px 12px;
  border: 1px solid rgba(255, 224, 174, 0.18);
  border-radius: 999px;
  color: rgba(255, 229, 186, 0.82);
  background: rgba(4, 27, 33, 0.32);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  -webkit-backdrop-filter: blur(10px);
  backdrop-filter: blur(10px);
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.18em;
  animation: hero-rise 0.85s 0.15s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.hero__signal {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #72e4d5;
  box-shadow:
    0 0 0 4px rgba(114, 228, 213, 0.11),
    0 0 14px rgba(114, 228, 213, 0.8);
}

.hero__eyebrow-sep {
  width: 1px;
  height: 10px;
  background: rgba(255, 224, 174, 0.32);
}

.hero__title {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 0.1em 0.24em;
  margin: 0 auto;
  color: #fff8ea;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', 'SimSun', serif;
  font-size: clamp(46px, 7vw, 92px);
  font-weight: 400;
  letter-spacing: 0.02em;
  line-height: 1.14;
  text-shadow: 0 10px 44px rgba(0, 12, 17, 0.72);
  animation: hero-title 1.05s 0.24s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.hero__title-soft {
  color: #fff9ed;
}

.hero__title-accent {
  background: linear-gradient(115deg, #fff0d0 4%, #ffd590 42%, #f1b36e 72%, #ffecbf 100%);
  background-clip: text;
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

.hero__subtitle {
  max-width: 720px;
  margin: 25px auto 36px;
  color: rgba(238, 242, 230, 0.82);
  font-size: clamp(14px, 1.45vw, 17px);
  font-weight: 400;
  letter-spacing: 0.025em;
  line-height: 1.95;
  text-shadow: 0 2px 18px rgba(0, 13, 17, 0.82);
  animation: hero-rise 0.9s 0.38s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.search-bar {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  width: min(880px, 100%);
  margin: 0 auto;
  padding: 9px 9px 9px 22px;
  border: 1px solid rgba(255, 228, 183, 0.3);
  border-radius: 24px;
  background: linear-gradient(115deg, rgba(9, 38, 43, 0.7), rgba(4, 23, 29, 0.58));
  box-shadow:
    0 32px 76px -28px rgba(0, 0, 0, 0.9),
    0 0 0 1px rgba(255, 255, 255, 0.045),
    inset 0 1px 0 rgba(255, 244, 224, 0.2);
  -webkit-backdrop-filter: blur(16px) saturate(125%);
  backdrop-filter: blur(16px) saturate(125%);
  transition:
    border-color 0.35s ease,
    box-shadow 0.35s ease,
    transform 0.35s cubic-bezier(0.22, 1, 0.36, 1);
  animation: hero-rise 0.95s 0.48s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.search-bar:focus-within {
  border-color: rgba(255, 216, 153, 0.68);
  box-shadow:
    0 38px 88px -28px rgba(0, 0, 0, 0.94),
    0 0 0 4px rgba(255, 211, 143, 0.09),
    0 0 44px -12px rgba(243, 180, 114, 0.4),
    inset 0 1px 0 rgba(255, 246, 227, 0.28);
  transform: translateY(-2px);
}

.search-bar__icon {
  display: grid;
  flex: 0 0 auto;
  width: 26px;
  height: 26px;
  place-items: center;
  color: #ffdb9f;
}

.search-bar__icon svg {
  width: 24px;
  height: 24px;
  transform: rotate(-12deg);
}

.search-bar__input {
  min-width: 0;
  flex: 1;
  border: 0;
  outline: 0;
  background: transparent;
  color: #fff9ec;
  font-size: 16px;
  letter-spacing: 0.015em;
}

.search-bar__input::placeholder {
  color: rgba(226, 235, 224, 0.48);
}

.search-bar__submit {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 9px;
  padding: 15px 24px 15px 27px;
  border: 1px solid rgba(255, 247, 225, 0.56);
  border-radius: 17px;
  background: linear-gradient(125deg, #ffe5b8 0%, #f7c681 52%, #e8a35f 100%);
  color: #082128;
  font-size: 15px;
  font-weight: 800;
  letter-spacing: 0.04em;
  box-shadow:
    0 16px 30px -14px rgba(241, 164, 90, 0.9),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  cursor: pointer;
  transition:
    transform 0.3s cubic-bezier(0.22, 1, 0.36, 1),
    box-shadow 0.3s ease,
    filter 0.3s ease;
}

.search-bar__submit:hover {
  filter: brightness(1.055) saturate(1.04);
  box-shadow:
    0 21px 40px -14px rgba(241, 164, 90, 1),
    inset 0 1px 0 rgba(255, 255, 255, 0.65);
  transform: translateY(-2px);
}

.search-bar__submit:active {
  transform: translateY(0) scale(0.985);
}

.search-bar__submit svg {
  width: 18px;
  height: 18px;
  transition: transform 0.28s ease;
}

.search-bar__submit:hover svg {
  transform: translateX(3px);
}

.suggestion-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 9px;
  margin-top: 18px;
  animation: hero-rise 0.95s 0.58s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.suggestion-row__label {
  margin-right: 2px;
  color: rgba(255, 230, 188, 0.52);
  font-size: 11px;
  letter-spacing: 0.12em;
}

.suggestion-chip {
  padding: 7px 13px;
  border: 1px solid rgba(255, 229, 187, 0.15);
  border-radius: 999px;
  background: rgba(7, 32, 37, 0.36);
  color: rgba(246, 241, 225, 0.76);
  -webkit-backdrop-filter: blur(10px);
  backdrop-filter: blur(10px);
  font-size: 12px;
  letter-spacing: 0.03em;
  cursor: pointer;
  transition:
    color 0.25s ease,
    border-color 0.25s ease,
    background 0.25s ease,
    transform 0.28s cubic-bezier(0.22, 1, 0.36, 1);
}

.suggestion-chip:hover {
  border-color: rgba(255, 213, 149, 0.5);
  background: rgba(255, 213, 149, 0.11);
  color: #fff0d4;
  transform: translateY(-2px);
}

.feature-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 15px;
  width: min(960px, 100%);
  margin: 43px auto 0;
  text-align: left;
}

.feature-card {
  position: relative;
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 7px 14px;
  min-height: 148px;
  overflow: hidden;
  padding: 21px 22px 20px;
  border: 1px solid rgba(255, 231, 194, 0.14);
  border-radius: 22px;
  background: linear-gradient(140deg, rgba(9, 39, 44, 0.58), rgba(3, 21, 28, 0.36));
  box-shadow:
    0 22px 54px -30px rgba(0, 0, 0, 0.8),
    inset 0 1px 0 rgba(255, 255, 255, 0.11);
  -webkit-backdrop-filter: blur(14px) saturate(118%);
  backdrop-filter: blur(14px) saturate(118%);
  animation: hero-rise 0.9s calc(0.62s + var(--delay)) cubic-bezier(0.22, 1, 0.36, 1) both;
  transition:
    transform 0.42s cubic-bezier(0.22, 1, 0.36, 1),
    border-color 0.35s ease,
    box-shadow 0.4s ease;
}

.feature-card > :not(.feature-card__spot) {
  position: relative;
  z-index: 1;
}

.feature-card__spot {
  position: absolute;
  top: -130px;
  left: -130px;
  z-index: 0;
  width: 260px;
  height: 260px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 218, 160, 0.16), transparent 68%);
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.35s ease;
  will-change: transform;
}

.feature-card:hover {
  border-color: rgba(255, 220, 164, 0.36);
  box-shadow:
    0 32px 64px -28px rgba(0, 0, 0, 0.9),
    0 0 34px -18px rgba(255, 192, 114, 0.45),
    inset 0 1px 0 rgba(255, 247, 226, 0.2);
  transform: translate3d(0, -4px, 0);
}

.feature-card:hover .feature-card__spot {
  opacity: 1;
}

.feature-card__index {
  color: rgba(255, 224, 173, 0.48);
  font-family: 'Georgia', serif;
  font-size: 10px;
  letter-spacing: 0.16em;
}

.feature-card__glyph {
  display: grid;
  grid-row: span 2;
  align-self: start;
  width: 36px;
  height: 36px;
  place-items: center;
  border: 1px solid rgba(255, 229, 183, 0.17);
  border-radius: 12px;
  color: #ffdb9f;
  background: rgba(255, 217, 156, 0.075);
  transition: transform 0.5s cubic-bezier(0.22, 1, 0.36, 1);
}

.feature-card--teal .feature-card__glyph {
  color: #7ae9d9;
  background: rgba(112, 230, 212, 0.08);
}

.feature-card:hover .feature-card__glyph {
  transform: rotate(8deg) scale(1.08);
}

.feature-card__glyph svg {
  width: 21px;
  height: 21px;
}

.feature-card h2 {
  grid-column: 1;
  margin: 1px 0 0;
  color: #fbf2df;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.feature-card p {
  grid-column: 1 / -1;
  margin: 3px 0 0;
  color: rgba(224, 238, 230, 0.62);
  font-size: 12.5px;
  line-height: 1.78;
}

.scroll-cue {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  margin-top: 27px;
  padding: 7px 10px;
  border: 0;
  background: transparent;
  color: rgba(255, 231, 191, 0.62);
  font-size: 11px;
  letter-spacing: 0.1em;
  cursor: pointer;
  transition: color 0.25s ease;
  animation: hero-rise 0.9s 0.85s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.scroll-cue:hover {
  color: #ffe3b2;
}

.scroll-cue__mouse {
  display: grid;
  justify-items: center;
  width: 17px;
  height: 26px;
  padding-top: 5px;
  border: 1px solid currentColor;
  border-radius: 999px;
}

.scroll-cue__mouse i {
  width: 2px;
  height: 5px;
  border-radius: 999px;
  background: currentColor;
}

@keyframes hero-title {
  from {
    opacity: 0;
    transform: translate3d(0, 20px, 0) scale(0.988);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes hero-rise {
  from {
    opacity: 0;
    transform: translate3d(0, 16px, 0);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0);
  }
}

@media (max-width: 920px) {
  .feature-grid {
    grid-template-columns: 1fr;
    width: min(620px, 100%);
  }

  .feature-card {
    min-height: 0;
  }
}

@media (max-width: 640px) {
  .home {
    width: calc(100% + 32px);
    min-height: 100vh;
    min-height: 100dvh;
    margin: -16px -16px -16px;
    background-attachment: scroll;
  }

  .hero {
    min-height: 100vh;
    min-height: 100dvh;
    padding: 108px 17px 40px;
  }

  .hero__coordinate,
  .hero__eyebrow-sep {
    display: none;
  }

  .hero__eyebrow {
    gap: 8px;
    padding: 7px 12px;
    font-size: 8px;
    letter-spacing: 0.13em;
  }

  .hero__title {
    flex-direction: column;
    gap: 2px;
    font-size: clamp(42px, 13vw, 62px);
  }

  .hero__subtitle {
    margin: 20px auto 27px;
    font-size: 14px;
    line-height: 1.82;
  }

  .search-bar {
    flex-wrap: wrap;
    padding: 13px;
    border-radius: 23px;
  }

  .search-bar__input {
    flex-basis: calc(100% - 42px);
    font-size: 15px;
  }

  .search-bar__submit {
    width: 100%;
    justify-content: center;
    padding: 14px 20px;
  }

  .suggestion-row {
    gap: 7px;
    margin-top: 15px;
  }

  .suggestion-row__label {
    flex-basis: 100%;
  }

  .suggestion-chip {
    padding: 6px 10px;
    font-size: 11px;
  }

  .feature-grid {
    margin-top: 32px;
  }

  .feature-card {
    padding: 18px;
    border-radius: 19px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .hero__beam,
  .hero__dust,
  .hero__signal,
  .search-bar__icon svg,
  .scroll-cue__mouse i {
    animation: none;
  }

  .hero__eyebrow,
  .hero__title,
  .hero__subtitle,
  .search-bar,
  .suggestion-row,
  .feature-card,
  .scroll-cue {
    animation: none;
  }
}
</style>
