/** 右侧提问快捷跳转：最小化为竖条，hover 展开历史提问列表。 */
import type { RefObject } from 'react'

export default function AskJump({
  userMsgs, effectiveJump, jumpStart, windowSize, center, listRef,
  onHoverChange, onSelect
}: {
  userMsgs: Array<{ content: string }>
  effectiveJump: number
  jumpStart: number
  windowSize: number
  center: number
  listRef: RefObject<HTMLDivElement>
  onHoverChange: (open: boolean) => void
  onSelect: (gi: number) => void
}) {
  return (
    <div className="ask-jump" id="askJump"
      onMouseLeave={() => onHoverChange(false)}
      onMouseEnter={() => {
        onHoverChange(true)
        // 展开后把当前项滚到和最小化窗口内相同的位置（第 center+1 条），
        // 这样最小化的第N条横线 ↔ 展开的第N条文字，视角对应
        if (effectiveJump < 0) return
        const list = listRef.current
        if (!list) return
        const el = list.children[effectiveJump] as HTMLElement | undefined
        if (!el) return
        requestAnimationFrame(() => {
          const itemH = (el as HTMLElement).offsetHeight || 28
          list.scrollTop = Math.max(0, el.offsetTop - center * itemH)
        })
      }}>
      <div className="ask-jump-hint">提问 {userMsgs.length}</div>
      <div className="ask-jump-list" ref={listRef}>
        {userMsgs.map((m, gi) => {
          const isCurrent = effectiveJump >= 0 && gi === effectiveJump
          const outside = gi < jumpStart || gi >= jumpStart + windowSize
          return <button key={gi}
            className={'ask-jump-item' + (isCurrent ? ' ask-jump-current' : '') + (outside ? ' jump-outside' : '')}
            title={m.content}
            aria-label={'跳转到提问：' + m.content.slice(0, 30)}
            onClick={() => onSelect(gi)}>
            <span className="ask-jump-text">{m.content.length > 18 ? m.content.slice(0, 18) + '…' : m.content}</span>
            <span className="ask-jump-dash" />
          </button>
        })}
      </div>
    </div>
  )
}
