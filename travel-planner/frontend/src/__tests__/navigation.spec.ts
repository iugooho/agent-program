import { describe, expect, it } from 'vitest'

import { NAVIGATION_ITEMS, visibleNavigation, type NavigationGuard } from '@/auth/navigation'

/** 造一个按权限码判定的守卫，模拟某个人登录后的授权。 */
function guardOf(permissions: string[], authenticated = true): NavigationGuard {
  const codes = new Set(permissions)
  return {
    authenticated,
    can: (code) => codes.has(code),
    canAccessModule: (moduleKey) =>
      codes.has(`catalog.${moduleKey}`) ||
      [...codes].some((code) => code.startsWith(`${moduleKey}.`))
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

describe('导航按权限隐藏', () => {
  it('未登录只剩公开的首页', () => {
    const visible = visibleNavigation(NAVIGATION_ITEMS, guardOf([], false))
    expect(visible.map((item) => item.label)).toEqual(['首页'])
  })

  it('普通用户看不到后台模块', () => {
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(USER_PERMISSIONS)).map(
      (item) => item.label
    )
    expect(labels).toContain('行程规划')
    expect(labels).not.toContain('实时对话')
    expect(labels).toContain('个人中心')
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
    expect(labels).not.toContain('智能规划')
  })

  it('管理员能看到全部后台入口', () => {
    const labels = visibleNavigation(NAVIGATION_ITEMS, guardOf(ADMIN_PERMISSIONS)).map(
      (item) => item.label
    )
    expect(labels).toEqual([
      '行程规划',
      '景点检索',
      '首页',
      '个人中心',
      '我的画像',
      '数据大屏',
      '运营配置',
      '权限验证',
      '权限分配',
      '智能体调试',
      '知识库'
    ])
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
