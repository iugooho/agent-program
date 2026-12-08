import { describe, expect, it } from 'vitest'

import {
  NAVIGATION_ITEMS,
  audienceRedirect,
  landingRoute,
  visibleNavigation,
  type NavigationGuard
} from '@/auth/navigation'

/** 造一个按权限码判定的守卫，模拟某个人登录后的授权。 */
function guardOf(permissions: string[], authenticated = true): NavigationGuard {
  const codes = new Set(permissions)
  return {
    authenticated,
    can: (code) => codes.has(code),
    canAccessModule: (moduleKey) =>
      codes.has(`catalog.${moduleKey}`) ||
      [...codes].some((code) => code.startsWith(`${moduleKey}.`)),
    // 与 App.vue 的判定一致：能进运营后台就算后台账号
    isAdmin: codes.has('admin.console.access')
  }
}

/** 普通用户的权限：前台四个模块 + 行程与个人资料的方法。 */
const USER_PERMISSIONS = [
  'catalog.user',
  'catalog.trip',
  'catalog.chat',
  'catalog.tool',
  'user.profile.read',
  'user.profile.update',
  'trip.create',
  'trip.read',
  'trip.delete',
  'chat.use',
  'chat.delete'
]

/** 管理员的权限：再加后台入口与权限管理。 */
const ADMIN_PERMISSIONS = [
  ...USER_PERMISSIONS,
  'catalog.system',
  'catalog.user-admin',
  'catalog.audit',
  'catalog.rbac',
  'admin.console.access',
  'admin.user.read',
  'admin.audit.read',
  'admin.rbac.manage',
  'knowledge.node.read',
  'knowledge.node.write'
]

describe('导航按权限与身份隐藏', () => {
  it('未登录只剩公开的首页', () => {
    const visible = visibleNavigation(NAVIGATION_ITEMS, guardOf([], false))
    expect(visible.map((item) => item.label)).toEqual(['首页'])
  })

  it('普通用户看得到行程、检索与首页，看不到后台模块与用户画像', () => {
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(USER_PERMISSIONS)).map(
      (item) => item.label
    )
    expect(labels).toContain('行程规划')
    expect(labels).toContain('景点检索')
    expect(labels).toContain('首页')
    expect(labels).toContain('个人中心')
    expect(labels).not.toContain('用户画像')
    expect(labels).not.toContain('实时对话')
    expect(labels).not.toContain('智能规划')
    expect(labels).not.toContain('数据大屏')
    expect(labels).not.toContain('运营配置')
    expect(labels).not.toContain('权限分配')
  })

  it('没有行程模块授权时行程入口整块隐藏', () => {
    const codes = USER_PERMISSIONS.filter(
      (code) => !code.startsWith('trip') && code !== 'catalog.trip'
    )
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(codes)).map((item) => item.label)
    expect(labels).not.toContain('行程规划')
    expect(labels).not.toContain('景点检索')
    expect(labels).not.toContain('智能规划')
  })

  it('管理员只剩后台入口：行程规划、景点检索、首页都不出现', () => {
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(ADMIN_PERMISSIONS)).map(
      (item) => item.label
    )
    expect(labels).toEqual([
      '个人中心',
      '用户画像',
      '数据大屏',
      '运营配置',
      '在线客服',
      '权限验证',
      '权限分配',
      '智能体调试',
      '知识库'
    ])
  })

  it('管理员即使被直接授权了行程模块，也不会长出行程入口', () => {
    // 后台账号被人顺手勾上 catalog.trip / tool.attraction 的情况：权限够了，身份不够
    const codes = [...ADMIN_PERMISSIONS, 'catalog.trip', 'tool.attraction', 'trip.read']
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(codes)).map((item) => item.label)
    expect(labels).not.toContain('行程规划')
    expect(labels).not.toContain('景点检索')
    expect(labels).not.toContain('首页')
  })

  it('只有后台入口、没有图谱权限时知识库入口隐藏', () => {
    const codes = ADMIN_PERMISSIONS.filter((code) => !code.startsWith('knowledge.'))
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(codes)).map((item) => item.label)
    expect(labels).toContain('运营配置')
    expect(labels).not.toContain('知识库')
  })

  it('有后台入口但没权限管理权限时，权限分配仍然隐藏', () => {
    const codes = ADMIN_PERMISSIONS.filter((code) => code !== 'admin.rbac.manage')
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(codes)).map((item) => item.label)
    expect(labels).toContain('运营配置')
    expect(labels).not.toContain('权限分配')
  })
})

describe('前台页面的身份守卫', () => {
  it('后台账号打开前台页面会被送回数据大屏', () => {
    expect(audienceRedirect('user', true)).toBe('dashboard')
  })

  it('前台账号打开后台页面会去 403，后台账号自己进得去', () => {
    expect(audienceRedirect('admin', false)).toBe('forbidden')
    expect(audienceRedirect('admin', true)).toBeNull()
  })

  it('普通用户与没有身份标注的页面都放行', () => {
    expect(audienceRedirect('user', false)).toBeNull()
    expect(audienceRedirect(undefined, true)).toBeNull()
    expect(audienceRedirect(undefined, false)).toBeNull()
  })

  it('登录落点：后台去大屏，普通用户优先去行程规划', () => {
    expect(landingRoute(true, true)).toBe('dashboard')
    expect(landingRoute(true, false)).toBe('dashboard')
    expect(landingRoute(false, true)).toBe('planner')
    expect(landingRoute(false, false)).toBe('home')
  })
})