/** 统一错误文案提取：catch 变量一律用 unknown，不再用 any。 */
export function errMsg(e: unknown, fallback = ''): string {
  if (e instanceof Error) return e.message || fallback
  if (e && typeof e === 'object' && 'message' in e) {
    const m = (e as { message?: unknown }).message
    if (typeof m === 'string') return m || fallback
  }
  if (typeof e === 'string') return e || fallback
  return fallback
}
