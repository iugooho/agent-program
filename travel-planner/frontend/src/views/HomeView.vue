<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'

import { useAuthStore } from '@/stores/auth'
import SearchView from '@/views/SearchView.vue'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const prompt = ref('')
const destinationSection = ref<HTMLElement | null>(null)
const destinationVisible = ref(false)
let touchStartY = 0

/** 目的地检索沿用原页面的模块和景点工具权限。 */
const canSearch = computed(
  () => auth.canAccessModule('trip') && auth.can('tool.attraction')
)

/** 后台入口只对拿到 admin.console.access 的账号显示。 */
const canConsole = computed(() => auth.can('admin.console.access'))

const adminEntries = [
  {
    to: '/dashboard',
    tag: 'SYS',
    title: '运营大屏',
    desc: '在线人数、活跃 UV、会话转化与热门目的地，两秒刷新一次。'
  },
  {
    to: '/admin/console',
    tag: 'ADM',
    title: '企业后台',
    desc: '用户启停、方案审核、操作日志、定时任务四块合一，写操作自动留痕。'
  },
  {
    to: '/admin/segments',
    tag: 'SEG',
    title: '用户画像分组',
    desc: '按最近活跃度分层，看各层人数、占比和人均事件量。'
  }
]

function generateTrip(): void {
  const text = prompt.value.trim()
  if (text) {
    void router.push({ name: 'planner', query: { prompt: text, autoSend: '1' } })
    return
  }
  void router.push({ name: 'planner' })
}

function revealDestination(): void {
  if (destinationVisible.value) return
  destinationVisible.value = true
  window.removeEventListener('wheel', handleWheel)
  window.removeEventListener('scroll', handleScroll)
  window.removeEventListener('touchstart', handleTouchStart)
  window.removeEventListener('touchmove', handleTouchMove)
}

function handleWheel(event: WheelEvent): void {
  if (event.deltaY > 4) revealDestination()
}

function handleScroll(): void {
  if (window.scrollY > 24) revealDestination()
}

function handleTouchStart(event: TouchEvent): void {
  touchStartY = event.touches[0]?.clientY ?? 0
}

function handleTouchMove(event: TouchEvent): void {
  const currentY = event.touches[0]?.clientY ?? touchStartY
  if (touchStartY - currentY > 8) revealDestination()
}

onMounted(async () => {
  if (!auth.authenticated) {
    return
  }

  if (route.query.section === 'destinations') {
    if (!canSearch.value) return
    destinationVisible.value = true
    await nextTick()
    destinationSection.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    return
  }

  if (!canSearch.value) {
    destinationVisible.value = true
    return
  }

  window.addEventListener('wheel', handleWheel, { passive: true })
  window.addEventListener('scroll', handleScroll, { passive: true })
  window.addEventListener('touchstart', handleTouchStart, { passive: true })
  window.addEventListener('touchmove', handleTouchMove, { passive: true })
})

watch(
  () => auth.authenticated,
  (authenticated) => {
    if (!authenticated) {
      destinationVisible.value = false
    }
  }
)

onBeforeUnmount(() => {
  window.removeEventListener('wheel', handleWheel)
  window.removeEventListener('scroll', handleScroll)
  window.removeEventListener('touchstart', handleTouchStart)
  window.removeEventListener('touchmove', handleTouchMove)
})
</script>

<template>
  <section class="home">
    <div class="hero">
      <div class="hero__mask" aria-hidden="true" />
      <div class="hero__content">
        <h1>一句话生成行程</h1>
        <p class="hero__subtitle">
          输入出发地、目的地、天数、人数和预算，多 Agent 协作完成交通、住宿、餐饮与景点安排。
        </p>

        <form class="search-bar" @submit.prevent="generateTrip">
          <span class="search-bar__icon" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <circle cx="11" cy="11" r="7" />
              <path d="m20 20-3.5-3.5" stroke-linecap="round" />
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
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M4 7h16M4 12h16M4 17h10" stroke-linecap="round" />
            </svg>
            生成行程
          </button>
        </form>
      </div>
    </div>

    <section
      v-if="destinationVisible"
      ref="destinationSection"
      class="destination-section"
      aria-label="目的地检索"
    >
      <SearchView v-if="canSearch" />
      <div v-else class="destination-permission">
        <h2>目的地检索暂未开放</h2>
        <p>当前账号没有景点检索权限，可先使用上方一句话生成行程。</p>
      </div>
    </section>

    <section v-if="canConsole" class="admin-entries">
      <p class="admin-entries__label">后台入口</p>
      <div class="admin-entries__grid">
        <RouterLink v-for="item in adminEntries" :key="item.to" class="admin-card" :to="item.to">
          <span class="admin-card__tag">{{ item.tag }}</span>
          <h2>{{ item.title }}</h2>
          <p>{{ item.desc }}</p>
          <span class="admin-card__more">进入 →</span>
        </RouterLink>
      </div>
    </section>
  </section>
</template>

<style scoped>
.home {
  box-sizing: border-box;
  width: calc(100% + 48px);
  min-height: calc(100vh - 52px);
  margin: -24px -24px -24px;
  background-color: #dff3ff;
  background-image:
    linear-gradient(180deg, rgba(239, 248, 255, 0.34), rgba(239, 248, 255, 0.12) 45%, rgba(239, 248, 255, 0.38)),
    url('@/assets/world-travel-hero.jpg');
  background-position: center center;
  background-size: cover;
  background-repeat: no-repeat;
  background-attachment: fixed;
}

.hero {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: clamp(360px, 48vh, 520px);
  padding: 58px 24px 24px;
}

.hero__mask {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background:
    radial-gradient(circle at 50% 38%, rgba(255, 255, 255, 0.3), transparent 44%),
    linear-gradient(180deg, rgba(239, 248, 255, 0.18), rgba(239, 248, 255, 0.08));
}

.hero__content {
  position: relative;
  z-index: 1;
  width: min(980px, 100%);
  text-align: center;
}

.hero h1 {
  margin: 0;
  color: #0f172a;
  font-size: clamp(34px, 4vw, 52px);
  font-weight: 900;
  letter-spacing: -0.04em;
  text-shadow: 0 2px 18px rgba(255, 255, 255, 0.72);
}

.hero__subtitle {
  max-width: 760px;
  margin: 18px auto 30px;
  color: #334155;
  font-size: 16px;
  line-height: 1.8;
  text-shadow: 0 1px 10px rgba(255, 255, 255, 0.8);
}

.search-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 10px 10px 10px 22px;
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 22px;
  background: rgba(255, 255, 255, 0.94);
  box-shadow: 0 24px 60px -24px rgba(15, 23, 42, 0.42);
  backdrop-filter: blur(18px);
}

.search-bar__icon {
  display: grid;
  flex: 0 0 auto;
  width: 24px;
  height: 24px;
  place-items: center;
  color: #64748b;
}

.search-bar__icon svg {
  width: 22px;
  height: 22px;
}

.search-bar__input {
  min-width: 0;
  flex: 1;
  border: 0;
  outline: 0;
  background: transparent;
  color: #0f172a;
  font-size: 16px;
}

.search-bar__input::placeholder {
  color: #94a3b8;
}

.search-bar__submit {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 8px;
  padding: 15px 28px;
  border: 0;
  border-radius: 16px;
  background: linear-gradient(135deg, #2f80ed, #1668dc);
  color: #fff;
  font-size: 16px;
  font-weight: 800;
  cursor: pointer;
  box-shadow: 0 14px 28px -12px rgba(22, 104, 220, 0.8);
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}

.search-bar__submit:hover {
  transform: translateY(-1px);
  box-shadow: 0 18px 34px -12px rgba(22, 104, 220, 0.9);
}

.search-bar__submit svg {
  width: 19px;
  height: 19px;
}

.destination-section {
  position: relative;
  z-index: 2;
  box-sizing: border-box;
  width: 100%;
  min-height: 0;
  margin: 0;
  padding: 34px clamp(20px, 4vw, 56px) 32px;
  border: 0;
  border-radius: 0;
  background: linear-gradient(
    to bottom,
    rgba(234, 246, 255, 0) 0%,
    rgba(234, 246, 255, 0.72) 132px,
    #eaf6ff 260px
  );
  box-shadow: none;
  scroll-margin-top: 76px;
  animation: destination-in 0.58s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.destination-section::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 0;
  background: url('@/assets/destination-world-bg.png') center center / cover no-repeat;
  filter: saturate(1.08) contrast(1.04);
  -webkit-mask-image: linear-gradient(to bottom, transparent 0, rgba(0, 0, 0, 0.72) 150px, #000 260px);
  mask-image: linear-gradient(to bottom, transparent 0, rgba(0, 0, 0, 0.72) 150px, #000 260px);
  pointer-events: none;
}

@keyframes destination-in {
  from {
    opacity: 0;
    transform: translateY(28px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.destination-section :deep(.search-page) {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 1680px;
  margin: 0 auto;
  padding: 0;
}

.destination-permission {
  padding: 48px 24px;
  text-align: center;
  color: #475569;
}

.destination-permission h2 {
  margin: 0 0 10px;
  color: #0f172a;
}

.admin-entries {
  position: relative;
  z-index: 2;
  width: min(1280px, calc(100% - 48px));
  margin: 0 auto 42px;
  padding: 28px;
  border: 1px solid rgba(255, 255, 255, 0.72);
  border-radius: 24px;
  background: rgba(255, 255, 255, 0.82);
  backdrop-filter: blur(18px);
}

.admin-entries__label {
  margin: 0 0 14px;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.16em;
}

.admin-entries__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 14px;
}

.admin-card {
  display: grid;
  gap: 7px;
  padding: 20px;
  border: 1px solid #e2e8f0;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.9);
  color: inherit;
  text-decoration: none;
  transition: transform 0.2s ease, border-color 0.2s ease, box-shadow 0.2s ease;
}

.admin-card:hover {
  transform: translateY(-2px);
  border-color: rgb(37 99 235 / 45%);
  box-shadow: 0 14px 34px rgb(37 99 235 / 14%);
}

.admin-card__tag {
  color: #2563eb;
  font-size: 11px;
  font-weight: 800;
  letter-spacing: 0.12em;
}

.admin-card h2 {
  margin: 0;
  font-size: 17px;
}

.admin-card p {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.7;
}

.admin-card__more {
  margin-top: 4px;
  color: #2563eb;
  font-size: 13px;
  font-weight: 700;
}

@media (max-width: 640px) {
  .home {
    width: calc(100% + 32px);
    min-height: calc(100vh - 48px);
    margin: -16px -16px -16px;
    background-attachment: scroll;
  }

  .hero {
    min-height: clamp(320px, 44vh, 440px);
    padding: 44px 18px 18px;
  }

  .search-bar {
    flex-wrap: wrap;
    padding: 14px;
    border-radius: 20px;
  }

  .search-bar__input {
    flex-basis: calc(100% - 36px);
  }

  .search-bar__submit {
    width: 100%;
    justify-content: center;
  }

  .destination-section {
    min-height: 0;
    padding: 24px 16px 24px;
  }

  .admin-entries {
    width: calc(100% - 24px);
    padding: 20px 16px;
    border-radius: 22px;
  }
}
</style>
