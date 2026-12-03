/**
 * 相对时间格式化：把毫秒时间戳转成「刚刚 / N分钟前 / N小时前」这类文案。
 */
export function fmtTime(ts?: number): string {
  if (!ts) return ''
  const d = new Date(ts)
  const now = new Date()
  if (isNaN(d.getTime())) return ''
  let diff = now.getTime() - d.getTime()
  if (diff < 0) diff = 0
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min}分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24) return `${hour}小时前`
  const day = Math.floor(hour / 24)
  if (day < 30) return `${day}天前`
  const month = Math.floor(day / 30)
  if (month < 12) return `${month}个月前`
  return `${Math.floor(month / 12)}年前`
}
