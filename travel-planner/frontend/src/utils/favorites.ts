import { computed, ref } from 'vue'

/**
 * 本地收藏夹。
 *
 * <p>收藏是画像里权重最高的一类主动行为（FAVORITE 权重 5，是点击的 5 倍），
 * 所以在检索页必须真的有「收藏」这个动作，而不是只发一条假的埋点。
 * 后端暂无收藏表，这里先用 localStorage 落地，换设备不跟着走，
 * 但足以支撑「收藏 → 画像加权 → 下次推荐」这条链路跑通。</p>
 */

/** 收藏条目，字段取得克制：列表页要的都在，详情随时能再查。 */
export interface FavoriteItem {
  id: number
  title: string
  /** attraction / restaurant / hotel */
  category: string
  city?: string
  imageUrl?: string
  savedAt: string
}

const STORAGE_KEY = 'travel-planner:favorites'
/** 收藏数量上限，防止 localStorage 被单用户撑爆。 */
const MAX_ITEMS = 200

const items = ref<FavoriteItem[]>([])

/* 模块加载时读一次；SSR / 测试环境下 localStorage 可能不存在，读失败就当空。 */
try {
  const raw = typeof localStorage === 'undefined' ? null : localStorage.getItem(STORAGE_KEY)
  if (raw) {
    const parsed: unknown = JSON.parse(raw)
    if (Array.isArray(parsed)) {
      items.value = parsed as FavoriteItem[]
    }
  }
} catch {
  items.value = []
}

function persist(): void {
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(items.value))
    }
  } catch {
    // 隐私模式或存储写满：收藏只在本次会话有效，不影响主流程
  }
}

/**
 * 判断某条结果是否已收藏。
 *
 * @param id 条目主键
 */
export function isFavorite(id: number): boolean {
  return items.value.some((item) => item.id === id)
}

/**
 * 切换收藏状态。
 *
 * @param item 要收藏的条目
 * @returns 切换后是否处于已收藏状态；true 表示本次是「新增收藏」
 */
export function toggleFavorite(item: Omit<FavoriteItem, 'savedAt'>): boolean {
  const index = items.value.findIndex((entry) => entry.id === item.id)
  if (index >= 0) {
    items.value = items.value.filter((entry) => entry.id !== item.id)
    persist()
    return false
  }
  items.value = [{ ...item, savedAt: new Date().toISOString() }, ...items.value].slice(0, MAX_ITEMS)
  persist()
  return true
}

/** 只读的收藏列表，最近的在前。 */
export const favorites = computed(() => items.value)

/**
 * 收藏条目数。
 */
export const favoriteCount = computed(() => items.value.length)

/** 仅供测试：清空收藏。 */
export function clearFavoritesForTest(): void {
  items.value = []
  persist()
}
