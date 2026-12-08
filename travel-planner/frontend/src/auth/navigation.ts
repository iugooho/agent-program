/**
 * 顶部导航的唯一配置源。
 *
 * 菜单显不显示完全由权限决定：`module` 对应权限树里的模块目录（catalog.xxx），
 * `permission` 对应模块下的具体方法。两者都没配的条目对所有人可见（首页）。
 * App.vue 只负责按这份配置渲染，路由守卫用同一套判断，避免「菜单藏了但地址还能进」。
 *
 * `audience` 是权限之外的第二道闸门，管的是「这个人是哪种身份」而不是「他有没有这项授权」：
 * 进后台的人本来也能拿到行程与检索的权限，但后台账号不该再出现在游客视角的页面里——
 * 一边看运营数据、一边给自己排行程，导航会变成两套产品拼在一行。
 */
export type NavigationAudience = 'user' | 'admin'

export interface NavigationItem {
  /** 展示文案 */
  label: string
  /** 跳转地址 */
  to: string
  /** 模块键：没有该模块授权就整块隐藏 */
  module?: string
  /** 方法权限码：动作级闸门 */
  permission?: string
  /** 身份闸门：user 只给前台账号，admin 只给后台账号，不填则不限 */
  audience?: NavigationAudience
  /** 是否要求登录 */
  requiresAuth?: boolean
}

export const NAVIGATION_ITEMS: NavigationItem[] = [
  {
    label: '行程规划',
    to: '/planner',
    module: 'trip',
    audience: 'user',
    requiresAuth: true
  },
  {
    label: '景点检索',
    to: '/search',
    module: 'trip',
    audience: 'user',
    requiresAuth: true
  },
  { label: '首页', to: '/', audience: 'user' },
  {
    label: '个人中心',
    to: '/profile',
    module: 'user',
    permission: 'user.profile.read',
    requiresAuth: true
  },
  {
    label: '用户画像',
    to: '/portrait',
    module: 'user',
    permission: 'user.profile.read',
    audience: 'admin',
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
    label: '在线客服',
    to: '/admin/support',
    permission: 'admin.console.access',
    audience: 'admin',
    requiresAuth: true
  },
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
  /** 是否是后台账号（能进运营后台即为后台） */
  isAdmin: boolean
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
    if (item.audience === 'user' && guard.isAdmin) {
      return false
    }
    if (item.audience === 'admin' && !guard.isAdmin) {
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

/**
 * 身份闸门挡住时该落到哪。
 *
 * 菜单藏起来只挡得住点击，挡不住地址栏、收藏夹和上一轮的浏览器前进后退，
 * 所以路由守卫要用同一份判断把人送走。这里返回路由名，null 表示放行。
 *
 * @param audience 路由上标注的身份
 * @param isAdmin 当前是否后台账号
 * @returns 目标路由名：后台误入前台页送回数据大屏，前台误入后台页去 403；放行时为 null
 */
export function audienceRedirect(
  audience: unknown,
  isAdmin: boolean
): 'dashboard' | 'forbidden' | null {
  if (audience === 'user' && isAdmin) {
    return 'dashboard'
  }
  if (audience === 'admin' && !isAdmin) {
    return 'forbidden'
  }
  return null
}

/**
 * 登录成功后落哪个页面。
 *
 * @param isAdmin 是否后台账号
 * @param canPlan 是否有行程权限
 * @returns 目标路由名
 */
export function landingRoute(
  isAdmin: boolean,
  canPlan: boolean
): 'dashboard' | 'planner' | 'home' {
  if (isAdmin) {
    return 'dashboard'
  }
  return canPlan ? 'planner' : 'home'
}
