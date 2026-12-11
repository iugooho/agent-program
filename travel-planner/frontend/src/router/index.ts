import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'

import { audienceRedirect, landingRoute } from '@/auth/navigation'
import { getAccessToken } from '@/auth/tokenStorage'
import { useAuthStore } from '@/stores/auth'
import HomeView from '@/views/HomeView.vue'

/**
 * 路由与权限的对应关系。
 *
 * meta.module 是模块闸门（catalog.xxx），meta.permission 是方法闸门，
 * 两个都要满足才放行；菜单按同一套配置隐藏，所以正常情况下用户看不到进不去的入口。
 *
 * meta.audience 是身份闸门：'user' 是前台页面，后台账号进来会被送回数据大屏；
 * 'admin' 是后台页面，前台账号进来直接 403。后台账号也有行程与检索的权限，
 * 但后台不做游客的事；前台也不需要看后台的用户画像，门得从路由这里关。
 */
const routes: RouteRecordRaw[] = [
  {
    path: '/',
    name: 'home',
    component: HomeView,
    meta: { audience: 'user' }
  },
  {
    path: '/planner',
    name: 'planner',
    component: () => import('@/features/planner/views/PlannerView.vue'),
    meta: { requiresAuth: true, module: 'trip', audience: 'user' }
  },
  {
    path: '/dashboard',
    name: 'dashboard',
    component: () => import('@/views/DashboardView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    path: '/admin',
    name: 'admin',
    component: () => import('@/views/AdminConfigView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    path: '/admin/console',
    name: 'admin-console',
    component: () => import('@/views/AdminConsoleView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    path: '/admin/support',
    name: 'admin-support',
    component: () => import('@/views/AdminSupportView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access', audience: 'admin' }
  },
  {
    path: '/admin/segments',
    name: 'admin-segments',
    component: () => import('@/views/UserSegmentsView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    // 实时对话已并入行程规划：PlannerView 同时承担聊天与生成行程。
    // 旧地址保留为跳转，历史链接和收藏不会 404。
    path: '/chat/:conversationId?',
    redirect: () => ({ name: 'planner' })
  },
  {
    path: '/trips',
    name: 'trips',
    component: () => import('@/views/MyTripsView.vue'),
    meta: { requiresAuth: true, module: 'trip', audience: 'user' }
  },
  {
    path: '/profile',
    name: 'profile',
    component: () => import('@/views/ProfileView.vue'),
    meta: { requiresAuth: true, module: 'user', permission: 'user.profile.read' }
  },
  {
    path: '/portrait',
    name: 'portrait',
    component: () => import('@/views/PortraitView.vue'),
    meta: { requiresAuth: true, module: 'user', permission: 'user.profile.read', audience: 'admin' }
  },
  {
    path: '/admin/access',
    name: 'admin-access',
    component: () => import('@/views/AdminAccessView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    path: '/admin/rbac',
    name: 'admin-rbac',
    component: () => import('@/views/RbacAdminView.vue'),
    meta: { requiresAuth: true, permission: 'admin.rbac.manage' }
  },
  {
    path: '/admin/agent-trace',
    name: 'admin-agent-trace',
    component: () => import('@/views/AgentTraceView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    // 知识图谱独立成页：与后台配置分开放，规划时也方便切过去查点
    path: '/knowledge',
    name: 'knowledge',
    component: () => import('@/views/KnowledgeView.vue'),
    meta: { requiresAuth: true, permission: 'admin.console.access' }
  },
  {
    // 目的地检索已并入首页滚动区；保留旧地址、分享链接和 name 跳转。
    path: '/search',
    name: 'search',
    redirect: (to) => ({
      path: '/',
      query: { ...to.query, section: 'destinations' }
    }),
    meta: { requiresAuth: true, module: 'trip', permission: 'tool.attraction', audience: 'user' }
  },
  {
    path: '/403',
    name: 'forbidden',
    component: () => import('@/views/ForbiddenView.vue')
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue')
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/RegisterView.vue')
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  if (to.meta.requiresAuth && !getAccessToken()) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  const auth = useAuthStore()
  if (getAccessToken() && !auth.user) {
    await auth.restore()
  }
  const requiredModule = typeof to.meta.module === 'string' ? to.meta.module : undefined
  if (requiredModule && !auth.canAccessModule(requiredModule)) {
    return { name: 'forbidden' }
  }
  const requiredPermission = typeof to.meta.permission === 'string' ? to.meta.permission : undefined
  if (requiredPermission && !auth.can(requiredPermission)) {
    return { name: 'forbidden' }
  }
  // 后台账号进前台页面不算错，只是走错了门：送回数据大屏，别甩 403
  const audienceTarget = audienceRedirect(to.meta.audience, auth.can('admin.console.access'))
  if (audienceTarget) {
    return { name: audienceTarget }
  }
  if ((to.name === 'login' || to.name === 'register') && getAccessToken()) {
    // 已登录用户访问登录页时，普通用户回到搜索式首页，后台账号回到数据大屏。
    return { name: landingRoute(auth.can('admin.console.access')) }
  }
  return true
})

export default router
