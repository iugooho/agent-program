import { afterEach, describe, expect, it } from 'vitest'

import { clearFavoritesForTest, favorites, isFavorite, toggleFavorite } from '@/utils/favorites'

describe('首页地图收藏夹', () => {
  afterEach(() => clearFavoritesForTest())

  it('字符串景点 id 可收藏与取消，查询状态与实际列表一致', () => {
    const item = {
      id: 'explorer:badaling',
      title: '八达岭长城',
      category: 'attraction',
      city: '北京',
      imageUrl: '/explorer/badaling.jpg'
    }
    expect(isFavorite(item.id)).toBe(false)
    expect(toggleFavorite(item)).toBe(true)
    expect(isFavorite(item.id)).toBe(true)
    expect(favorites.value[0]).toMatchObject({ id: item.id, title: '八达岭长城' })

    expect(toggleFavorite(item)).toBe(false)
    expect(isFavorite(item.id)).toBe(false)
    expect(favorites.value).toHaveLength(0)
  })
})
