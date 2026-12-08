<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'

import { NAVIGATION_ITEMS, visibleNavigation } from '@/auth/navigation'
import SupportChatWidget from '@/components/SupportChatWidget.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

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
  void auth.restore()
})

onBeforeUnmount(() => {
  window.removeEventListener('travel-planner:auth-expired', handleExpired)
})
</script>

<template>
  <header class="app-header">
    <strong>travel-planner</strong>
    <nav>
      <RouterLink v-for="item in navigation" :key="item.to" :to="item.to">
        {{ item.label }}
      </RouterLink>
    </nav>
    <div class="account">
      <span v-if="auth.user" class="user-summary">
        {{ auth.user.nickname || auth.user.username }}
        <span class="role-badge">{{ roleLabel() }}</span>
      </span>
      <button v-if="auth.authenticated" type="button" @click="handleLogout">退出登录</button>
      <template v-else>
        <RouterLink to="/login">登录</RouterLink>
        <RouterLink to="/register">注册</RouterLink>
      </template>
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
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 16px 24px;
  border-bottom: 1px solid #e5e7eb;
  background: #ffffff;
}

.app-header > strong {
  white-space: nowrap;
  flex-shrink: 0;
}

.app-header nav {
  display: flex;
  gap: 16px;
  font-size: 14px;
  /* 菜单项多到挤的时候宁可横向滚动，也别让"知识库"被压成两行竖排 */
  flex-wrap: nowrap;
  min-width: 0;
  overflow-x: auto;
  white-space: nowrap;
}

.app-header nav a {
  color: #4b5563;
  white-space: nowrap;
}

.app-header nav a.router-link-active {
  color: #1d4ed8;
  font-weight: 600;
}

nav {
  display: flex;
  gap: 16px;
}

.account {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
  white-space: nowrap;
}

.account button {
  cursor: pointer;
}

.user-summary {
  display: flex;
  align-items: center;
  gap: 8px;
}

.role-badge {
  padding: 3px 7px;
  background: #eef2f7;
  color: #475569;
  font-size: 12px;
}

.app-main {
  padding: 24px;
}
</style>
