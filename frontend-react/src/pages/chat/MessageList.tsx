/** 消息列表：用户气泡（含图片 chip）+ 助手回答卡片（引用/用量/追问/重试）。 */
import { Fragment, type ReactNode } from 'react'
import { safeGet } from '@/lib/storage'
import { fullTime, groupCites } from '@/lib/chatFormat'
import { renderMarkdown } from '@/lib/markdown'
import { copyAnswer, copyWithImages } from '@/lib/clipboard'
import { parseFollowUps } from '@/lib/chatText'
import UsageText from './UsageText'
import type { AttachImage } from './types'
import type { ChatMessageExt } from '@/store/chat'
import type { CiteSource } from '@/types'

export interface CompactingState { text: string; detail?: string; done?: boolean }

export default function MessageList({
  msgs, compacting, isRetried, onRetry, onShowPreview, onHidePreview, onOpenCites, onFill
}: {
  msgs: ChatMessageExt[]
  compacting: CompactingState
  isRetried: (m: ChatMessageExt) => boolean
  onRetry: (m: ChatMessageExt, prevContent: string) => void
  onShowPreview: (chip: HTMLElement, att: AttachImage, previewList?: string[]) => void
  onHidePreview: () => void
  onOpenCites: (sources: CiteSource[]) => void
  onFill: (q: string) => void
}) {
  /**
   * 聊天框用户气泡内容：按图片位置占位符 \uE000 把图片 chip 插回文字原位置，
   * 与输入框显示保持一致。老消息没有占位符时，图片仍堆在文字末尾（向后兼容）。
   */
  function renderUserContent(content: string, images?: string[], imageNames?: string[]) {
    const chips = (url: string, idx: number, name?: string) => {
      // 优先用发送时存入的真实文件名，与输入框一致；历史消息无文件名则显示"图片N"
      const imgName = name || imageNames?.[idx] || '图片' + (idx + 1)
      return <span className="inline-img-chip" key={'chip-' + idx}
        onMouseEnter={e => onShowPreview(e.currentTarget, { url, name: imgName }, images)}
        onMouseLeave={onHidePreview}>
        <span className="attach-chip-label">
          <span className="attach-chip-icon">▧</span>
          <span className="attach-chip-name">{imgName}</span>
        </span>
      </span>
    }
    const parts = content.split('\uE000')
    if (parts.length === 1) {
      // 无占位符：文字原样 + 图片堆末尾（历史消息兼容）
      return <>{content}{!!images?.length && images.map((src, i) => chips(src, i))}</>
    }
    // 有占位符：文字段与图片 chip 交替渲染
    const out: ReactNode[] = []
    let imgIdx = 0
    parts.forEach((part, i) => {
      if (part) out.push(<Fragment key={'t-' + i}>{part}</Fragment>)
      if (i < parts.length - 1 && images && imgIdx < images.length) {
        out.push(chips(images[imgIdx], imgIdx))
        imgIdx++
      }
    })
    // 占位符比图片多的异常情况：剩下的图片补到末尾
    while (imgIdx < (images?.length || 0)) {
      out.push(chips(images![imgIdx], imgIdx))
      imgIdx++
    }
    return <>{out}</>
  }

  return (
    <div className="messages" id="messages">
      {msgs.map((m, i) => m.role === 'user' ? (
        <div className="msg-group user" key={i}>
          {m.branchSeal && <div className="branch-seal"><span>↳ 接着这一轮换了个问法 · 以下为新分支（上面的原对话保留）</span></div>}
          <div className="user-ask">
            <div className="user-bubble">{renderUserContent(m.content, m.images, m.imageNames)}</div>
            <div className="ask-meta">
              <span className="ask-time">{fullTime(m.ts)}</span>
              <button className="ask-copy" type="button" title="复制这条提问（含图片）"
                onClick={() => { void copyWithImages(m.content, m.images); }}>⧉ 复制</button>
            </div>
          </div>
        </div>
      ) : (
        <div className="msg-group ai" key={i}>
          <div className={'ai-card' + (m.streaming ? ' streaming' : '')}>
            {/* 头部从提问发出起就显示： badge/助手名/时间/运行中状态；
                token 消耗要等 done 事件才有值，所以它自然在回答结束后出现。 */}
            <div className="ai-card-head">
              <span className="ai-badge">水</span><span className="ai-card-name">水利知识库助手</span>
              {m.branch && <span className="branch-chip">分支</span>}
              {m.streaming && <span className="ai-state" style={{ color: 'var(--primary)' }}>生成中…</span>}
              {m.finishedAt && <span className="ai-time">{fullTime(m.finishedAt)}</span>}
              <span className="ai-card-actions">
                {m.usage && safeGet('wrk_pref_usage') !== '0' &&
                  <span className="ai-usage"><UsageText usage={m.usage} /></span>}
                {!m.streaming && !!m.sources?.length && !m.usage?.usedTool && <button className="icon-btn ai-cite-count" title="点击查看全部引用片段"
                  onClick={() => onOpenCites(m.sources || [])}>▤ {groupCites(m.sources).length} 文档 / {m.sources.length} 片段</button>}
                <button className="icon-btn" title="复制回答到剪贴板"
                  onClick={() => { void copyAnswer(m.content); }}>复制</button>
              </span>
            </div>
            {/* 压缩状态内联在回答卡片里：压缩时先于回答文本出现，压缩完即消失、回答接着输出。 */}
            {m.streaming && i === msgs.length - 1 && compacting.text &&
              <div className={'compacting-inline' + (compacting.done ? ' is-done' : '')}>
                <span className="compacting-icon">
                  {compacting.done ? '✓' : <span className="compacting-spinner" />}
                </span>
                <span className="compacting-title">{compacting.text}</span>
                {compacting.detail && <span className="compacting-detail">{compacting.detail}</span>}
              </div>}
            <div className="ai-card-body"
              onClick={e => {
                const cite = (e.target as HTMLElement).closest('.cite-tag') as HTMLElement | null
                if (cite) {
                  const nums = (cite.getAttribute('data-cite') || '').split(',').map(Number)
                  onOpenCites((m.sources || []).filter((_s, idx) => nums.includes(idx + 1)))
                  return
                }
                const el = (e.target as HTMLElement).closest('.ask-suggest') as HTMLElement | null
                if (!el) return
                onFill(el.getAttribute('data-q') || String(el.textContent || '').trim())
              }}
              dangerouslySetInnerHTML={{ __html: renderMarkdown(m.content, m.sources) + (m.streaming ? '<span class="cursor"></span>' : '') }} />
            {/* 推荐追问放最下面：追问是下一步引导，作收尾 */}
            {!m.streaming && i === msgs.length - 1 &&
              (m.suggestions?.length ? m.suggestions : parseFollowUps(m.content)).length > 0 &&
              <div className="followup-zone">
                <span className="followup-label">你可以继续问</span>
                {(m.suggestions?.length ? m.suggestions : parseFollowUps(m.content)).map((q, qi) =>
                  <button className="followup-chip" key={qi} onClick={() => onFill(q)}>{q}</button>)}
              </div>}
          </div>
          {!m.streaming && (m.content || '').includes('回答生成失败') && i > 0 && !isRetried(m) &&
            <button type="button" className="retry-inline" title="重新生成本轮回答"
              onClick={() => onRetry(m, String(msgs[i - 1]?.content || ''))}>↻ 重试</button>}
        </div>
      ))}
    </div>
  )
}
