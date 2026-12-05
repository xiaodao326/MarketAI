import dayjs from 'dayjs'

/**
 * 中文相对时间：刚刚 / N 分钟前 / N 小时前 / N 天前，超过 7 天显示 MM-DD。
 * 使用 dayjs 的 diff，不注册 zh-cn 语言包，避免影响应用全局 locale。
 */
export function formatRelativeTime(value: string): string {
  if (!value) return ''
  const target = dayjs(value)
  if (!target.isValid()) return ''
  const now = dayjs()
  const minutes = now.diff(target, 'minute')
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = now.diff(target, 'hour')
  if (hours < 24) return `${hours} 小时前`
  const days = now.diff(target, 'day')
  if (days < 7) return `${days} 天前`
  return target.format('MM-DD')
}
