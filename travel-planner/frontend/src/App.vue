<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'

import { NAVIGATION_ITEMS, visibleNavigation } from '@/auth/navigation'
import SupportChatWidget from '@/components/SupportChatWidget.vue'
import { useAuthStore } from '@/stores/auth'
import brandLogo from '@/assets/tripstar-logo-icon.png'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const headerScrolled = ref(false)

const isHomePage = computed(() => route.name === 'home' || route.path === '/')

function updateHeaderScroll(): void {
  headerScrolled.value = window.scrollY > 24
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

/** 能进运营后台就算后台账号：行程规划、景点检索、首页只留给前台账号。 */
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

onMounted(() => {
  window.addEventListener('travel-planner:auth-expired', handleExpired)
  window.addEventListener('scroll', updateHeaderScroll, { passive: true })
  updateHeaderScroll()
  void auth.restore()
})

onBeforeUnmount(() => {
  window.removeEventListener('travel-planner:auth-expired', handleExpired)
  window.removeEventListener('scroll', updateHeaderScroll)
})
</script>

<template>
  <header
    class="app-header"
    :class="{
      'app-header--home': isHomePage,
      'app-header--scrolled': isHomePage && headerScrolled
    }"
  >
    <RouterLink class="brand" to="/" aria-label="旅行智能规划平台首页">
      <img class="brand__logo" :src="brandLogo" alt="" />
      <span class="brand__name">旅行智能规划平台</span>
      <span class="sr-only">travel-planner</span>
    </RouterLink>
    <nav class="header-nav" aria-label="主导航">
      <RouterLink v-for="item in headerNavigation" :key="item.to" :to="item.to">
        {{ item.label }}
      </RouterLink>
    </nav>
    <div class="account">
      <RouterLink v-if="auth.user" class="user-summary" to="/profile">
        {{ auth.user.nickname || auth.user.username }}
        <span class="role-badge">{{ roleLabel() }}</span>
      </RouterLink>
      <button v-if="auth.authenticated" class="logout-button" type="button" @click="handleLogout">
        退出
      </button>
      <RouterLink v-else class="login-button" to="/login">登录</RouterLink>
    </div>
  </header>

  <main class="app-main">
    <RouterView />
  </main>

  <!-- 只有前台账号看得到客服气泡：管理员走「在线客服」页，不需要自己找自己聊 -->
  <SupportChatWidget v-if="auth.authenticated && !isAdmin" />
</template>

<style scoped>
.app-header {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  gap: 34px;
  height: 76px;
  padding: 0 42px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.58);
  background: linear-gradient(180deg, rgba(239, 248, 255, 0.94), rgba(239, 248, 255, 0.72));
  box-shadow: 0 8px 30px -20px rgba(15, 23, 42, 0.35);
  backdrop-filter: blur(18px);
  transition:
    background 0.25s ease,
    border-color 0.25s ease,
    box-shadow 0.25s ease,
    backdrop-filter 0.25s ease;
}

.app-header--home {
  border-bottom-color: transparent;
  background: transparent;
  box-shadow: none;
  backdrop-filter: none;
}

.app-header--home.app-header--scrolled {
  border-bottom-color: rgba(255, 255, 255, 0.58);
  background: linear-gradient(180deg, rgba(239, 248, 255, 0.92), rgba(239, 248, 255, 0.72));
  box-shadow: 0 8px 30px -20px rgba(15, 23, 42, 0.35);
  backdrop-filter: blur(18px);
}

.brand {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 11px;
  color: #0f172a;
  text-decoration: none;
}

.brand__logo {
  width: 43px;
  height: 43px;
  overflow: hidden;
  border-radius: 50%;
  object-fit: cover;
  mix-blend-mode: multiply;
}

.brand__name {
  font-size: 22px;
  font-weight: 900;
  letter-spacing: -0.02em;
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
  gap: 38px;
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
  padding: 8px 2px;
  color: #1e293b;
  font-size: 16px;
  font-weight: 700;
  text-decoration: none;
  transition: color 0.2s ease;
}

.header-nav a:hover,
.header-nav a.router-link-active {
  color: #1668dc;
}

.header-nav a.router-link-active::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: -2px;
  width: 22px;
  height: 3px;
  border-radius: 999px;
  background: #2f80ed;
  transform: translateX(-50%);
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
  color: #334155;
  font-size: 14px;
  font-weight: 700;
  text-decoration: none;
}

.role-badge {
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(37, 99, 235, 0.1);
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 800;
}

.logout-button {
  padding: 8px 14px;
  border: 1px solid rgba(100, 116, 139, 0.28);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.62);
  color: #475569;
  font-weight: 700;
  cursor: pointer;
}

.login-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 82px;
  padding: 10px 24px;
  border-radius: 999px;
  background: linear-gradient(135deg, #2f80ed, #1668dc);
  color: #fff;
  font-size: 15px;
  font-weight: 800;
  text-decoration: none;
  box-shadow: 0 12px 24px -12px rgba(22, 104, 220, 0.85);
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}

.login-button:hover {
  transform: translateY(-1px);
  box-shadow: 0 16px 28px -12px rgba(22, 104, 220, 0.9);
}

.app-main {
  padding: 24px;
}

@media (max-width: 900px) {
  .app-header {
    gap: 18px;
    padding: 0 20px;
  }

  .brand__name {
    font-size: 18px;
  }

  .header-nav {
    gap: 22px;
  }

  .header-nav a {
    font-size: 14px;
  }

  .user-summary .role-badge {
    display: none;
  }
}

@media (max-width: 680px) {
  .app-header {
    height: 64px;
    padding: 0 14px;
  }

  .brand__logo {
    width: 36px;
    height: 36px;
  }

  .brand__name {
    font-size: 16px;
  }

  .header-nav {
    display: none;
  }

  .app-main {
    padding: 16px;
  }
}
</style>
