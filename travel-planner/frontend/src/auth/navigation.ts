/**
 * 顶部导航的唯一配置源。
 *
 * 菜单显不显示完全由权限决定：`module` 对应权限树里的模块目录（catalog.xxx），
 * `permission` 对应模块下的具体方法。两者都没配的条目对所有人可见（首页）。
 * App.vue 只负责按这份配置渲染，路由守卫用同一套判断，避免「菜单藏了但地址还能进」。
 */
export interface NavigationItem {
  /** 展示文案 */
  label: string
  /** 跳转地址 */
  to: string
  /** 模块键：没有该模块授权就整块隐藏 */
  module?: string
  /** 方法权限码：动作级闸门 */
  permission?: string
  /** 是否要求登录 */
  requiresAuth?: boolean
}

export const NAVIGATION_ITEMS: NavigationItem[] = [
  { label: '行程规划', to: '/planner', module: 'trip', requiresAuth: true },
  { label: '景点检索', to: '/search', module: 'trip', requiresAuth: true },
  { label: '首页', to: '/' },
  {
    label: '个人中心',
    to: '/profile',
    module: 'user',
    permission: 'user.profile.read',
    requiresAuth: true
  },
  {
    label: '我的画像',
    to: '/portrait',
    module: 'user',
    permission: 'user.profile.read',
    requiresAuth: true
  },
  {
    label: '数据大屏',
    to: '/dashboard',
    permission: 'admin.console.access',
    requiresAuth: true
  },
  { label: '运营配置', to: '/admin', permission: 'admin.console.access', requiresAuth: true },
  {
    label: '权限验证',
    to: '/admin/access',
    permission: 'admin.console.access',
    requiresAuth: true
  },
  { label: '权限分配', to: '/admin/rbac', permission: 'admin.rbac.manage', requiresAuth: true },
  {
    label: '智能体调试',
    to: '/admin/agent-trace',
    permission: 'admin.console.access',
    requiresAuth: true
  },
  {
    label: '知识库',
    to: '/knowledge',
    permission: 'knowledge.node.read',
    requiresAuth: true
  }
]

/** 判定一份授权下某个导航项是否可见。 */
export interface NavigationGuard {
  authenticated: boolean
  can: (permissionCode: string) => boolean
  canAccessModule: (moduleKey: string) => boolean
}

/**
 * 计算当前授权下应该显示的导航项。
 *
 * @param items 导航配置
 * @param guard 授权判定
 * @returns 可见的导航项
 */
export function visibleNavigation(
  items: NavigationItem[],
  guard: NavigationGuard
): NavigationItem[] {
  return items.filter((item) => {
    if (item.requiresAuth && !guard.authenticated) {
      return false
    }
    if (item.permission && !guard.can(item.permission)) {
      return false
    }
    if (item.module && !guard.canAccessModule(item.module)) {
      return false
    }
    return true
  })
}
