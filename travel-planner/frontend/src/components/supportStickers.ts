/**
 * 客服聊天里的表情包目录。
 *
 * <p>只登记 id 和文件名，不存图片本身：消息体里传的是 id（服务端也会按 id 形状校验），
 * 图片走 `public/stickers` 静态资源。这样一条表情消息在数据库里只有十几个字节，
 * 换图、加图都不用改历史数据。</p>
 *
 * <p>素材本身是逐帧动画 WebP（每张 36 帧、12fps、无限循环），播放由浏览器解码完成，
 * 不再依赖 CSS 关键帧，所以这里不再有 motion 字段。</p>
 */

/** 一个表情：id 进消息体，label 给读屏和悬停提示用。 */
export interface SupportSticker {
  id: string
  label: string
  file: string
}

/** 表情列表，顺序即面板里的展示顺序。 */
export const SUPPORT_STICKERS: SupportSticker[] = [
  { id: 'waving', label: '打招呼', file: 'waving.webp' },
  { id: 'thumbs-up', label: '点赞', file: 'thumbs-up.webp' },
  { id: 'puzzle', label: '疑惑', file: 'puzzle.webp' },
  { id: 'cry', label: '大哭', file: 'cry.webp' },
  { id: 'thanks', label: '感谢', file: 'thanks.webp' },
  { id: 'yawn', label: '好困', file: 'yawn.webp' }
]

const BASE = (import.meta.env.BASE_URL || '/').replace(/\/$/, '')

const BY_ID = new Map(SUPPORT_STICKERS.map((item) => [item.id, item]))

/** 表情图片地址；未知 id 返回 null，调用方退化成显示文字，不要拼出不存在的路径。 */
export function stickerSrc(id: string): string | null {
  const sticker = BY_ID.get(id)
  return sticker ? `${BASE}/stickers/${sticker.file}` : null
}

/** 表情的中文名，用于 img 的 alt 和会话列表的预览。 */
export function stickerLabel(id: string): string | null {
  return BY_ID.get(id)?.label ?? null
}

/**
 * 会话列表里的最后一条消息预览。
 *
 * <p>表情在库里存的是 id，直接显示 `thumbs-up` 很别扭，列表里换成「[点赞]」。</p>
 */
export function previewOf(content: string | null | undefined, contentType?: string | null): string {
  if (!content) {
    return ''
  }
  if (contentType === 'STICKER') {
    const label = stickerLabel(content)
    return label ? `[${label}]` : '[表情]'
  }
  return content
}
