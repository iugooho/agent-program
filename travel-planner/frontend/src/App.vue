<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'

import { NAVIGATION_ITEMS, visibleNavigation } from '@/auth/navigation'
import SplashIntro from '@/components/SplashIntro.vue'
import SupportChatWidget from '@/components/SupportChatWidget.vue'
import { useAuthStore } from '@/stores/auth'
import { enterDwell, flush, leaveDwell, trackPageView } from '@/telemetry/track'
import { isPageTrackable, pageTargetOf } from '@/telemetry/pages'
import { playSplash } from '@/utils/splash'
import brandLogo from '@/assets/tripstar-logo-icon.png'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const headerScrolled = ref(false)
const progressBar = ref<HTMLElement | null>(null)
const cursorGlow = ref<HTMLElement | null>(null)
let scrollFrame = 0

const isHomePage = computed(() => route.name === 'home' || route.path === '/')
/** 全站统一夜航视觉；业务页保留各自布局与信息密度，只共享深色玻璃语言。 */
const isNocturne = computed(() => true)

function updateHeaderScroll(): void {
  if (scrollFrame) return
  scrollFrame = requestAnimationFrame(() => {
    scrollFrame = 0
    const position = window.scrollY
    const collapsed = position > 24
    // 只有跨过透明/磨砂阈值才更新响应式状态，其余帧直接写合成层进度条。
    if (headerScrolled.value !== collapsed) headerScrolled.value = collapsed
    const scrollable = document.documentElement.scrollHeight - window.innerHeight
    const progress = scrollable > 0 ? Math.min(1, Math.max(0, position / scrollable)) : 0
    if (progressBar.value) progressBar.value.style.transform = `scale3d(${progress}, 1, 1)`
  })
}

const marketingNavigation = [
  { label: '首页', to: '/' },
  { label: '智能规划', to: '/planner' },
  { label: '我的行程', to: '/trips' }
]

function displayLabel(label: string): string {
  if (label === '行程规划') return '智能规划'
  if (label === '景点检索') return '目的地'
  return label
}

/** 能进运营后台就算后台账号：只用于区分后台专属入口，不再限制前台公共页。 */
const isAdmin = computed(() => auth.can('admin.console.access'))

/** 菜单项由权限驱动：没有模块授权就没有入口，和禅道的模块维护一个语义。 */
const navigation = computed(() =>
  visibleNavigation(NAVIGATION_ITEMS, {
    authenticated: auth.authenticated,
    can: auth.can,
    canAccessModule: auth.canAccessModule,
    isAdmin: isAdmin.value
  })
)

const headerNavigation = computed(() => {
  if (!auth.authenticated && !isAdmin.value) {
    return marketingNavigation
  }
  return navigation.value
    .filter((item) => item.to !== '/profile')
    .map((item) => ({ ...item, label: displayLabel(item.label) }))
})

async function handleLogout(): Promise<void> {
  // 退出前先结算停留并冲刷，否则最后一段页面行为会随着令牌清除而无法归属。
  leaveDwell()
  await flush()
  await auth.logout()
  await router.push('/login')
}

function handleExpired(): void {
  auth.clearSession()
  if (router.currentRoute.value.name !== 'login') {
    void router.push({ name: 'login', query: { redirect: router.currentRoute.value.fullPath } })
  }
}

function roleLabel(): string {
  if (auth.hasRole('SUPER_ADMIN')) {
    return '超级管理员'
  }
  if (auth.hasRole('ADMIN')) {
    return '管理员'
  }
  return '普通用户'
}

function handleBrandClick(): void {
  if (isHomePage.value) playSplash()
}

let glowFrame = 0
let glowX = 0
let glowY = 0

/** 光标柔光：合并到下一帧只改 transform，不在 pointermove 里触发布局。 */
function handlePointerMove(event: PointerEvent): void {
  if (!isNocturne.value || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  glowX = event.clientX
  glowY = event.clientY
  if (glowFrame) return
  glowFrame = requestAnimationFrame(() => {
    glowFrame = 0
    if (cursorGlow.value) {
      cursorGlow.value.style.transform = `translate3d(${glowX - 260}px, ${glowY - 260}px, 0)`
    }
  })
}

watch(
  isNocturne,
  (enabled) => {
    document.documentElement.classList.toggle('ts-nocturne', enabled)
  },
  { immediate: true }
)

/** 页面浏览与停留统一在壳层记录：每个已登录用户进入页面只记一次 VIEW，切页/隐藏时结算 DWELL。 */
function syncPageTracking(name: unknown, authenticated: boolean): void {
  leaveDwell()
  void flush()
  if (!authenticated || !isPageTrackable(name)) {
    return
  }
  const target = pageTargetOf(name)
  trackPageView(target.targetId, target.targetName ?? target.targetId)
  enterDwell(target)
}

watch(
  [() => route.name, () => auth.authenticated],
  ([name, authenticated]) => {
    syncPageTracking(name, authenticated)
  },
  { immediate: true, flush: 'sync' }
)

onMounted(() => {
  window.addEventListener('travel-planner:auth-expired', handleExpired)
  window.addEventListener('scroll', updateHeaderScroll, { passive: true })
  if (typeof window.matchMedia === 'function' && window.matchMedia('(hover: hover)').matches) {
    window.addEventListener('pointermove', handlePointerMove, { passive: true })
  }
  updateHeaderScroll()
  void auth.restore()
})

onBeforeUnmount(() => {
  window.removeEventListener('travel-planner:auth-expired', handleExpired)
  window.removeEventListener('scroll', updateHeaderScroll)
  window.removeEventListener('pointermove', handlePointerMove)
  if (glowFrame) cancelAnimationFrame(glowFrame)
  if (scrollFrame) cancelAnimationFrame(scrollFrame)
  document.documentElement.classList.remove('ts-nocturne')
})
</script>

<template>
  <div class="app-shell" :class="{ 'app-shell--nocturne': isNocturne }">
    <SplashIntro />
    <div ref="cursorGlow" class="cursor-glow" aria-hidden="true"></div>
    <div class="site-atmosphere" aria-hidden="true">
      <span class="site-atmosphere__orb site-atmosphere__orb--one"></span>
      <span class="site-atmosphere__orb site-atmosphere__orb--two"></span>
      <span class="site-atmosphere__beam"></span>
    </div>

    <header
      class="app-header"
      :class="{
        'app-header--home': isHomePage,
        'app-header--scrolled': isHomePage && headerScrolled,
        'app-header--dense': auth.authenticated && isAdmin
      }"
    >
      <RouterLink
        class="brand"
        to="/"
        aria-label="旅行智能规划平台首页"
        title="TripStar · 回到首页，再次点击重播开场"
        @click="handleBrandClick"
      >
        <span class="brand__mark">
          <img class="brand__logo" :src="brandLogo" alt="" />
        </span>
        <span class="brand__copy">
          <span class="brand__name">旅行智能规划平台</span>
          <span class="brand__caption">TRIPSTAR · INTELLIGENT VOYAGE</span>
        </span>
        <span class="sr-only">travel-planner</span>
      </RouterLink>
      <nav class="header-nav" aria-label="主导航">
        <RouterLink v-for="item in headerNavigation" :key="item.to" :to="item.to">
          {{ item.label }}
        </RouterLink>
      </nav>
      <div class="account">
        <RouterLink v-if="auth.user" class="user-summary" to="/profile">
          <span class="user-summary__dot" aria-hidden="true"></span>
          {{ auth.user.nickname || auth.user.username }}
          <span class="role-badge">{{ roleLabel() }}</span>
        </RouterLink>
        <button v-if="auth.authenticated" class="logout-button" type="button" @click="handleLogout">
          退出
        </button>
        <RouterLink v-else class="login-button" to="/login">
          <span>登录</span>
          <svg
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            aria-hidden="true"
          >
            <path d="M5 12h14M13 6l6 6-6 6" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </RouterLink>
      </div>
      <span class="app-header__progress" aria-hidden="true">
        <i ref="progressBar"></i>
      </span>
    </header>

    <main class="app-main">
      <RouterView v-slot="{ Component, route: currentRoute }">
        <Transition name="page-reveal" mode="out-in">
          <component :is="Component" :key="String(currentRoute.name || 'page')" />
        </Transition>
      </RouterView>
    </main>

    <!-- 只有前台账号看得到客服气泡：管理员走「在线客服」页，不需要自己找自己聊 -->
    <SupportChatWidget v-if="auth.authenticated && !isAdmin" />
  </div>
</template>

<style scoped>
.app-shell {
  position: relative;
  min-height: 100vh;
  isolation: isolate;
}

.cursor-glow {
  position: fixed;
  top: 0;
  left: 0;
  z-index: 2;
  display: none;
  width: 520px;
  height: 520px;
  border-radius: 50%;
  pointer-events: none;
  background: radial-gradient(
    circle,
    rgba(255, 196, 124, 0.105),
    rgba(74, 219, 201, 0.035) 38%,
    transparent 68%
  );
}

.app-shell--nocturne .cursor-glow {
  display: block;
}

.site-atmosphere {
  position: fixed;
  inset: 0;
  z-index: 0;
  display: none;
  overflow: hidden;
  pointer-events: none;
}

.app-shell--nocturne .site-atmosphere {
  display: block;
}

.site-atmosphere__orb {
  position: absolute;
  border-radius: 50%;
  opacity: 0.56;
}

.site-atmosphere__orb--one {
  top: -32%;
  left: -24%;
  width: 78vw;
  height: 78vw;
  background: radial-gradient(
    circle,
    rgba(34, 158, 144, 0.32),
    rgba(34, 158, 144, 0.12) 36%,
    transparent 69%
  );
}

.site-atmosphere__orb--two {
  right: -23%;
  bottom: -40%;
  width: 72vw;
  height: 72vw;
  background: radial-gradient(
    circle,
    rgba(221, 137, 74, 0.25),
    rgba(221, 137, 74, 0.09) 38%,
    transparent 69%
  );
}

.site-atmosphere__beam {
  position: absolute;
  top: -24%;
  left: 30%;
  width: 46vw;
  height: 130vh;
  opacity: 0.28;
  background: linear-gradient(180deg, transparent, rgba(255, 223, 173, 0.24) 34%, transparent 76%);
  transform: rotate(24deg);
}

.app-header {
  position: sticky;
  top: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  gap: clamp(22px, 3.2vw, 44px);
  height: 78px;
  padding: 0 clamp(20px, 4vw, 58px);
  border-bottom: 1px solid rgba(255, 222, 169, 0.13);
  background: linear-gradient(
    100deg,
    rgba(3, 17, 22, 0.88),
    rgba(6, 30, 35, 0.72) 54%,
    rgba(4, 20, 25, 0.82)
  );
  box-shadow:
    0 16px 40px -28px rgba(0, 0, 0, 0.9),
    inset 0 1px 0 rgba(255, 255, 255, 0.045);
  -webkit-backdrop-filter: blur(14px) saturate(125%);
  backdrop-filter: blur(14px) saturate(125%);
  transition:
    background 0.3s ease,
    box-shadow 0.3s ease,
    border-color 0.3s ease;
}

.app-header--home {
  position: fixed;
  right: 0;
  left: 0;
  border-bottom-color: transparent;
  background: linear-gradient(180deg, rgba(2, 13, 18, 0.42), transparent);
  box-shadow: none;
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}

.app-header--home.app-header--scrolled {
  border-bottom-color: rgba(255, 222, 169, 0.13);
  background: linear-gradient(
    100deg,
    rgba(3, 17, 22, 0.88),
    rgba(6, 30, 35, 0.72) 54%,
    rgba(4, 20, 25, 0.82)
  );
  box-shadow: 0 16px 40px -28px rgba(0, 0, 0, 0.9);
  -webkit-backdrop-filter: blur(14px) saturate(125%);
  backdrop-filter: blur(14px) saturate(125%);
}

.brand {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 12px;
  color: #f8f1e3;
  text-decoration: none;
}

.brand__mark {
  position: relative;
  display: grid;
  flex: 0 0 auto;
  width: 44px;
  height: 44px;
  overflow: hidden;
  place-items: center;
  border: 1px solid rgba(255, 232, 195, 0.42);
  border-radius: 50%;
  background: rgba(255, 248, 232, 0.94);
  box-shadow:
    0 0 0 4px rgba(255, 223, 170, 0.065),
    0 10px 28px -10px rgba(255, 187, 107, 0.7);
  transition:
    transform 0.45s cubic-bezier(0.22, 1, 0.36, 1),
    box-shadow 0.45s ease;
}

.brand:hover .brand__mark {
  box-shadow:
    0 0 0 6px rgba(255, 223, 170, 0.09),
    0 14px 32px -10px rgba(255, 187, 107, 0.85);
  transform: rotate(-8deg) scale(1.045);
}

.brand__logo {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
}

.brand__copy {
  display: grid;
  gap: 2px;
}

.brand__name {
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 21px;
  font-weight: 700;
  letter-spacing: 0.045em;
  line-height: 1.1;
  white-space: nowrap;
}

.brand__caption {
  color: rgba(255, 218, 163, 0.64);
  font-family: 'Aptos', 'Segoe UI', sans-serif;
  font-size: 8px;
  font-weight: 600;
  letter-spacing: 0.2em;
  line-height: 1.2;
  white-space: nowrap;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

.header-nav {
  display: flex;
  align-items: center;
  gap: clamp(20px, 2.6vw, 38px);
  min-width: 0;
  margin-left: auto;
  overflow-x: auto;
  white-space: nowrap;
  scrollbar-width: none;
}

.header-nav::-webkit-scrollbar {
  display: none;
}

.header-nav a {
  position: relative;
  padding: 9px 1px;
  color: rgba(234, 242, 229, 0.68);
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.035em;
  text-decoration: none;
  transition:
    color 0.25s ease,
    transform 0.25s ease;
}

.header-nav a::after {
  position: absolute;
  right: 0;
  bottom: -1px;
  left: 0;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, #64e1d2, #ffd69b);
  box-shadow: 0 0 12px rgba(255, 204, 137, 0.55);
  content: '';
  opacity: 0;
  transform: scaleX(0.35);
  transition:
    opacity 0.28s ease,
    transform 0.35s cubic-bezier(0.22, 1, 0.36, 1);
}

.header-nav a:hover {
  color: #fff6e6;
  transform: translateY(-1px);
}

.header-nav a:hover::after,
.header-nav a.router-link-active::after {
  opacity: 1;
  transform: scaleX(1);
}

.header-nav a.router-link-active {
  color: #ffe1af;
}

.account {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}

.user-summary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: rgba(243, 242, 228, 0.88);
  font-size: 13px;
  font-weight: 600;
  text-decoration: none;
}

.user-summary__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #7fe4d4;
  box-shadow: 0 0 10px rgba(127, 228, 212, 0.8);
}

.role-badge {
  padding: 4px 9px;
  border: 1px solid rgba(255, 222, 168, 0.18);
  border-radius: 999px;
  background: rgba(255, 213, 153, 0.09);
  color: #ffdfac;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.05em;
}

.logout-button {
  padding: 8px 15px;
  border: 1px solid rgba(255, 235, 204, 0.18);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.055);
  color: rgba(244, 240, 225, 0.8);
  font-weight: 600;
  cursor: pointer;
  transition:
    border-color 0.25s ease,
    background 0.25s ease,
    color 0.25s ease;
}

.logout-button:hover {
  border-color: rgba(255, 214, 152, 0.5);
  background: rgba(255, 214, 152, 0.1);
  color: #fff1db;
}

.login-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 102px;
  padding: 10px 19px 10px 23px;
  border: 1px solid rgba(255, 244, 219, 0.38);
  border-radius: 999px;
  background: linear-gradient(125deg, #ffe4b8 0%, #f5c37f 48%, #e8a55f 100%);
  color: #092127;
  font-size: 14px;
  font-weight: 800;
  letter-spacing: 0.04em;
  box-shadow:
    0 12px 28px -12px rgba(255, 174, 93, 0.75),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
  text-decoration: none;
  transition:
    transform 0.3s cubic-bezier(0.22, 1, 0.36, 1),
    box-shadow 0.3s ease,
    filter 0.3s ease;
}

.login-button svg {
  width: 16px;
  height: 16px;
  transition: transform 0.28s ease;
}

.login-button:hover {
  filter: brightness(1.045);
  box-shadow:
    0 18px 34px -12px rgba(255, 174, 93, 0.9),
    inset 0 1px 0 rgba(255, 255, 255, 0.62);
  transform: translateY(-2px);
}

.login-button:hover svg {
  transform: translateX(3px);
}

.app-header__progress {
  position: absolute;
  right: 0;
  bottom: -1px;
  left: 0;
  height: 2px;
  overflow: hidden;
  pointer-events: none;
}

.app-header__progress i {
  display: block;
  width: 100%;
  height: 100%;
  background: linear-gradient(90deg, #51d9c8, #ffe0a3 62%, #ffae72);
  box-shadow: 0 0 14px rgba(255, 205, 139, 0.52);
  transform-origin: left center;
  will-change: transform;
}

.app-main {
  position: relative;
  z-index: 1;
  padding: 24px;
}

:global(html.ts-nocturne) {
  color-scheme: dark;
}

@media (max-width: 1440px) {
  .brand__caption {
    display: none;
  }

  .app-header {
    gap: clamp(14px, 1.8vw, 26px);
    padding: 0 clamp(20px, 2.8vw, 42px);
  }

  .brand__name {
    font-size: 19px;
  }

  .brand__mark {
    width: 40px;
    height: 40px;
  }

  .header-nav {
    gap: clamp(12px, 1.55vw, 22px);
  }

  .header-nav a {
    font-size: 13px;
  }

  .user-summary .role-badge {
    display: none;
  }
}

@media (max-width: 1120px) {
  .header-nav {
    gap: 22px;
  }

  /* 管理员菜单多，窄一些时把导航换到第二行，既不截字也不挤出玻璃顶栏。 */
  .app-header--dense {
    height: auto;
    min-height: 78px;
    flex-wrap: wrap;
    row-gap: 0;
    padding-top: 10px;
    padding-bottom: 0;
  }

  .app-header--dense .header-nav {
    flex: 1 0 100%;
    flex-wrap: wrap;
    gap: 2px clamp(12px, 1.6vw, 20px);
    margin-left: 0;
    padding: 2px 0 10px;
    overflow: visible;
    white-space: normal;
  }

  .app-header--dense .account {
    margin-left: auto;
  }
}

@media (max-width: 900px) {
  .app-header {
    gap: 18px;
    padding: 0 20px;
  }

  .brand__name {
    font-size: 18px;
  }

  .header-nav a {
    font-size: 13px;
  }

  .user-summary .role-badge {
    display: none;
  }
}

@media (max-width: 680px) {
  .app-header {
    height: 68px;
    padding: 0 14px;
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
    background: rgba(3, 17, 22, 0.94);
  }

  .app-header--home {
    background: linear-gradient(180deg, rgba(2, 13, 18, 0.62), transparent);
  }

  .app-header--home.app-header--scrolled {
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
    background: rgba(3, 17, 22, 0.94);
  }

  .app-header--dense {
    height: 68px;
    min-height: 68px;
    flex-wrap: nowrap;
    padding-top: 0;
  }

  .brand {
    gap: 9px;
  }

  .brand__mark {
    width: 37px;
    height: 37px;
  }

  .brand__name {
    font-size: 16px;
    letter-spacing: 0.025em;
  }

  .header-nav {
    display: none;
  }

  .account {
    margin-left: auto;
  }

  .login-button {
    min-width: 84px;
    padding: 8px 15px 8px 18px;
    font-size: 13px;
  }

  .app-main {
    padding: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .site-atmosphere__orb,
  .app-header__progress i {
    animation: none;
    transition: none;
  }

  .brand__mark,
  .brand__logo,
  .login-button,
  .header-nav a {
    transition: none;
  }
}
</style>
