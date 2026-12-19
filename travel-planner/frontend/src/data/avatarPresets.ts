export interface AvatarPreset {
  id: string
  name: string
  caption: string
  image: string
  tone: string
}

/** 可选的夜航旅行头像：素材随项目本地发布，选中后由现有头像上传接口保存为用户专属头像。 */
export const AVATAR_PRESETS: AvatarPreset[] = [
  {
    id: 'compass',
    name: '探索者',
    caption: '循着星光找方向',
    image: '/avatars/preset-compass.png',
    tone: '#ffda9d'
  },
  {
    id: 'mountain',
    name: '山野旅人',
    caption: '一步一步向高处',
    image: '/avatars/preset-mountain.png',
    tone: '#9ce5d2'
  },
  {
    id: 'island',
    name: '海岛漫游者',
    caption: '把烦恼交给海风',
    image: '/avatars/preset-island.png',
    tone: '#7edce9'
  },
  {
    id: 'flight',
    name: '云端飞行家',
    caption: '下一站，远方',
    image: '/avatars/preset-flight.png',
    tone: '#b7d8ff'
  },
  {
    id: 'camp',
    name: '露营玩家',
    caption: '在星空下扎营',
    image: '/avatars/preset-camp.png',
    tone: '#a6e7a4'
  },
  {
    id: 'sunrise',
    name: '追光者',
    caption: '总在日出前出发',
    image: '/avatars/preset-sunrise.png',
    tone: '#ffbd91'
  },
  {
    id: 'camera',
    name: '时光取景师',
    caption: '把旅途装进镜头',
    image: '/avatars/preset-camera.png',
    tone: '#d2b9ff'
  },
  {
    id: 'backpack',
    name: '远行者',
    caption: '背上行囊就出发',
    image: '/avatars/preset-backpack.png',
    tone: '#ffd08e'
  }
]

export const AVATAR_VIEWPORT = 300
export const AVATAR_OUTPUT_SIZE = 512
export const AVATAR_MAX_BYTES = 2 * 1024 * 1024
export const AVATAR_TYPES = ['image/jpeg', 'image/png'] as const

export function validateAvatarFile(file: Pick<File, 'type' | 'size'>): string {
  if (!AVATAR_TYPES.includes(file.type as (typeof AVATAR_TYPES)[number])) {
    return '头像仅支持 JPEG 或 PNG'
  }
  if (file.size > AVATAR_MAX_BYTES) {
    return '头像图片不能超过 2MB'
  }
  return ''
}
