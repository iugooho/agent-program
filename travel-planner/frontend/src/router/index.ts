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
 * 'admin' 是后台页面，前台账号进来直接 403。
 * 首页、行程规划、我的行程不标身份：后台账号也要排行程、也要看首页，两种身份都放行，
 * 只由模块与方法权限把关；景点检索（旧地址）仍只给前台账号。
 */
const routes: RouteRecordRaw[] = [
  {
    path: '/',
    name: 'home',
    component: HomeView
  },
  {
    path: '/planner',
    name: 'planner',
    component: () => import('@/features/planner/views/PlannerView.vue'),
    meta: { requiresAuth: true, module: 'trip' }
  },
  {
    path: '/dashboard',
    name: 'dashboard',
    component: () => import('@/views/DashboardView.vue'),
    meta: { requiresAuth: true, permission: 'admin.dashboard.access' }
  },
  {
    path: '/admin',
    name: 'admin',
    component: () => import('@/views/AdminConfigView.vue'),
    meta: { requiresAuth: true, permission: 'admin.prompt.read' }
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
    meta: { requiresAuth: true, permission: 'admin.support.access', audience: 'admin' }
  },
  {
    path: '/admin/segments',
    name: 'admin-segments',
    component: () => import('@/views/UserSegmentsView.vue'),
    meta: { requiresAuth: true, permission: 'admin.dashboard.access' }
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
    meta: { requiresAuth: true, module: 'trip' }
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
    // 旧的「权限验证」落地页已下线：地址保留为跳转，历史链接与收藏直接落到企业后台。
    // 权限没走丢——/admin/console 自己带 admin.console.access，守卫照旧拦。
    path: '/admin/access',
    redirect: () => ({ name: 'admin-console' })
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
    meta: { requiresAuth: true, permission: 'runtime.log.read' }
  },
  {
    // 日志中心已下线；旧地址统一回到企业后台管理台，避免收藏夹里留死链。
    path: '/admin/logs',
    redirect: () => ({ name: 'admin-console' })
  },
  {
    // 知识图谱独立成页：与后台配置分开放，规划时也方便切过去查点
    path: '/knowledge',
    name: 'knowledge',
    component: () => import('@/views/KnowledgeView.vue'),
    meta: { requiresAuth: true, permission: 'knowledge.node.read' }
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
    // 已登录用户访问登录页时统一回首页。
    return { name: landingRoute() }
  }
  return true
})

export default router
