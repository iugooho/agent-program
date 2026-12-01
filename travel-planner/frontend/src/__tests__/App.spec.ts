import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'

import App from '@/App.vue'
import HomeView from '@/views/HomeView.vue'

// 选了 ECharts 时 App.vue 顶部会多一个指向 /dashboard 的导航，
// 这里放一个占位路由，避免单测里刷 "No match found for location" 警告。
const DashboardStub = { name: 'DashboardStub', render: () => null }
const TripsStub = { name: 'TripsStub', render: () => null }
const PlannerStub = { name: 'PlannerStub', render: () => null }
const ChatStub = { name: 'ChatStub', render: () => null }
const LoginStub = { name: 'LoginStub', render: () => null }
const RegisterStub = { name: 'RegisterStub', render: () => null }
const AdminAccessStub = { name: 'AdminAccessStub', render: () => null }
const RbacAdminStub = { name: 'RbacAdminStub', render: () => null }
const SegmentsStub = { name: 'SegmentsStub', render: () => null }
const ConsoleStub = { name: 'ConsoleStub', render: () => null }
const ForbiddenStub = { name: 'ForbiddenStub', render: () => null }

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: HomeView },
    { path: '/planner', component: PlannerStub },
    { path: '/dashboard', component: DashboardStub },
    { path: '/trips', component: TripsStub },
    { path: '/chat/:conversationId?', component: ChatStub },
    { path: '/admin/access', component: AdminAccessStub },
    { path: '/admin/rbac', component: RbacAdminStub },
    { path: '/admin/segments', component: SegmentsStub },
    { path: '/admin/console', component: ConsoleStub },
    { path: '/403', component: ForbiddenStub },
    { path: '/login', component: LoginStub },
    { path: '/register', component: RegisterStub }
  ]
})

describe('App', () => {
  it('渲染项目标题与首页内容', async () => {
    await router.push('/')
    await router.isReady()

    const wrapper = mount(App, { global: { plugins: [createPinia(), router] } })

    expect(wrapper.text()).toContain('travel-planner')
  })
})
