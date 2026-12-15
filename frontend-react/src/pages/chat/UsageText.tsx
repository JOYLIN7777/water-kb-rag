/** 本次调用消耗内联展示：主显示"合计 token + 耗时"，明细放 title 悬浮提示。 */
import { fmtInt, usageTip } from '@/lib/chatFormat'
import type { UsageInfo } from '@/types'

export default function UsageText({ usage }: { usage: UsageInfo }) {
  const sec = (usage.durationMs || 0) / 1000
  const d = sec >= 10 ? Math.round(sec) + 's' : sec.toFixed(1) + 's'
  const total = usage.totalTokens ?? (Number(usage.promptTokens || 0) + Number(usage.completionTokens || 0))
  return <span title={usageTip(usage)}>本次消耗<b>{fmtInt(total)}</b> tokens，耗时{d}</span>
}
