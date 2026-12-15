/** 问答展示格式化纯函数：完整时间、千分位、引用分组、用量悬浮提示。 */
import { tsLocal } from '@/lib/ui'
import type { UsageInfo, CiteSource } from '@/types'

export interface CiteGroup {
  name: string
  segs: Array<{ fileName?: string; chunkIndex?: number; preview?: string }>
}

/** 问答时间统一显示完整年月日时分秒：提问在气泡上方、回答在卡片头部，层级分明 */
export function fullTime(ts?: number): string {
  if (!ts) return '—'
  const d = new Date(ts)
  if (isNaN(d.getTime())) return tsLocal(ts)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

/** 千分位格式化。 */
export function fmtInt(n?: number): string {
  return Number(n || 0).toLocaleString('en-US')
}

export function usageTip(u: UsageInfo): string {
  const sec = (u.durationMs || 0) / 1000
  return '本次调用消耗：输入 ' + fmtInt(u.promptTokens) + ' tokens / 输出 ' + fmtInt(u.completionTokens)
    + ' tokens，合计 ' + fmtInt(u.totalTokens ?? (Number(u.promptTokens || 0) + Number(u.completionTokens || 0)))
    + ' tokens · 模型 ' + (u.model || '-') + ' · 耗时 ' + sec.toFixed(2) + ' 秒'
}

export function groupCites(src: CiteSource[]): CiteGroup[] {
  const map = new Map<string, CiteGroup['segs']>()
  for (const s of src || []) {
    const name = s.fileName || '(未知文档)'
    if (!map.has(name)) map.set(name, [])
    map.get(name)!.push(s)
  }
  return Array.from(map, ([name, segs]) => ({ name, segs }))
}
