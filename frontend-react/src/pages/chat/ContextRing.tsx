/** 上下文用量圆环：圆环 + 点击展开明细/构成/档位滑杆。 */
import { useRef, useState, type RefObject } from 'react'
import { formatWindow } from '@/lib/contextWindow'

const SEGMENTS = [
  ['system', '回答规则', '#6366f1'],
  ['tools', '工具及子智能体', '#10b981'],
  ['history', '对话消息', '#f59e0b'],
  ['retrieval', '检索片段', '#a855f7'],
  ['question', '当前问题', '#ec4899']
] as const

export default function ContextRing({
  wrapRef, open, onToggle, pct, used, windowSize, breakdown, steps, activeModelId, onSelectWindow
}: {
  wrapRef: RefObject<HTMLSpanElement>
  open: boolean
  onToggle: () => void
  pct: number
  used: number
  windowSize: number
  breakdown: Record<string, number>
  steps: number[]
  activeModelId?: number
  onSelectWindow: (target: number) => Promise<void>
}) {
  const [draft, setDraft] = useState<number | null>(null)
  const committingRef = useRef(false)
  const idx = Math.max(0, steps.indexOf(windowSize))
  const shown = draft ?? idx

  const commit = () => {
    if (committingRef.current) return
    if (draft == null || !activeModelId) return
    const target = steps[draft]
    setDraft(null)
    if (target === undefined || target === windowSize) return
    // 同步锁：onPointerUp/onKeyUp/onBlur 可能同一交互里连续触发，
    // setState 是异步的，必须靠 ref 立即置位才能防重复请求
    committingRef.current = true
    void onSelectWindow(target).finally(() => { committingRef.current = false })
  }

  return (
    <span ref={wrapRef} className="ctx-ring-wrap" onClick={onToggle}
      role="button" tabIndex={0} aria-expanded={open} aria-label={`本轮上下文已用 ${pct}%，点击查看明细`}
      onKeyDown={e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); onToggle() } }}
      title={`本轮上下文已用 ${pct}%`}>
      <svg viewBox="0 0 36 36" className="ctx-ring" aria-hidden="true">
        <circle className="ctx-ring-bg" cx="18" cy="18" r="15" />
        <circle className="ctx-ring-fg" cx="18" cy="18" r="15"
          strokeDasharray={`${pct} ${100 - pct}`} />
      </svg>
      {open && <div className="ctx-ring-tip" onClick={e => e.stopPropagation()}>
        <b>本轮上下文用量 {pct}%</b>
        <span className="ctx-used-line">本轮已用 {(used / 1000).toFixed(1)}K / {(windowSize / 1000).toFixed(1)}K</span>
        <div className="ctx-bar" title="彩色为已占用，灰白为窗口剩余空间">
          {SEGMENTS.map(([key, label, color]) => {
            // 段宽 = 该项占本轮用量的比例 × 整体占用率。
            // 彩色总宽正好 = pct%，剩余部分露出 .ctx-bar 的底色（灰白），即窗口未占用空间。
            const share = used > 0 ? Number(breakdown[key] || 0) / used : 0
            const width = share * pct
            return width > 0 ? <i key={key} style={{ width: width + '%', background: color }}
              title={`${label}：本轮 ${(share * 100).toFixed(1)}%`} /> : null
          })}
        </div>
        <div className="ctx-legend">
          {SEGMENTS.map(([key, label, color]) => {
            const sharePct = used > 0 ? Math.round((Number(breakdown[key] || 0) / used) * 1000) / 10 : 0
            return <div key={key}><i style={{ background: color }} /><span>{label}</span><b>{sharePct}%</b></div>
          })}
        </div>
        <div className="ctx-foot">{(windowSize / 1000).toFixed(0)}K 上下文 · {windowSize >= 200000 ? '超长' : '标准'}</div>
        {steps.length > 0 && <div className="ctx-slider-wrap">
          <input type="range" min={0} max={steps.length - 1} step={1}
            aria-label="调整上下文窗口档位"
            value={shown} disabled={!activeModelId}
            onChange={e => setDraft(Number(e.target.value))}
            onPointerUp={commit} onKeyUp={commit} onBlur={commit} />
          <div className="ctx-slider-labels">{steps.map((n, i) =>
            <span key={n} className={i === shown ? 'on' : ''}>{formatWindow(n)}</span>)}</div>
        </div>}
      </div>}
    </span>
  )
}
