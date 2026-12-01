/** 后台管理台共用的展示格式化，避免每个面板各写一份。 */

/** 把后端返回的 `2026-12-01T09:30:00` 显示成 `2026-12-01 09:30:00`。 */
export function timeText(value: string | null | undefined): string {
  return value ? value.replace('T', ' ') : '—'
}

/** 只显示到分钟，表格里省空间。 */
export function minuteText(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  const normalized = value.replace('T', ' ')
  return normalized.length >= 16 ? normalized.slice(0, 16) : normalized
}

/** 耗时显示：不到 1 秒给毫秒，超过给秒。 */
export function durationText(millis: number): string {
  return millis >= 1000 ? `${(millis / 1000).toFixed(2)} s` : `${millis} ms`
}
