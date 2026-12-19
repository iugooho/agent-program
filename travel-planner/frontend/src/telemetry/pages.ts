import type { TrackTarget } from '@/telemetry/track'

const PAGE_NAMES: Record<string, string> = {
  home: '首页',
  planner: '智能规划',
  trips: '我的行程',
  profile: '个人中心',
  portrait: '用户画像',
  dashboard: '数据大屏',
  admin: '运营配置',
  'admin-console': '企业后台',
  'admin-support': '在线客服',
  'admin-segments': '用户分群',
  'admin-rbac': '权限分配',
  'admin-agent-trace': '智能体调试',
  knowledge: '知识图谱',
  forbidden: '访问受限',
  login: '登录',
  register: '注册'
}

/** 路由名转为稳定的页面埋点对象；不把查询串、会话 id 或搜索词写进页面标识。 */
export function pageTargetOf(name: unknown): TrackTarget {
  const key = typeof name === 'string' && name.trim() ? name.trim() : 'unknown'
  return {
    targetType: 'PAGE',
    targetId: key.slice(0, 64),
    targetName: (PAGE_NAMES[key] ?? key).slice(0, 200)
  }
}

/** 只统计实际浏览的业务页面；登录表单、403 与尚未解析的路由不算用户兴趣。 */
export function isPageTrackable(name: unknown): name is string {
  return (
    typeof name === 'string' &&
    name.trim() !== '' &&
    !['login', 'register', 'forbidden', 'unknown'].includes(name.trim())
  )
}
