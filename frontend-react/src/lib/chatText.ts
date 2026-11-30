/**
 * 问答文本纯函数：Markdown 规范化、推荐问题识别、时间戳归一化。
 * 无 React / DOM 依赖，独立成模块便于单测。
 */

/** 推荐追问专用标记（与后端 prompt / RagChatService 一致） */
export const FOLLOWUP_BEGIN = '【推荐追问】'
export const FOLLOWUP_END = '【推荐追问结束】'

/** 剥掉正文里的推荐追问标记块，避免把标记文字渲染给用户 */
export function stripFollowUpBlock(text: string): string {
  const s = String(text || '')
  const begin = s.lastIndexOf(FOLLOWUP_BEGIN)
  if (begin < 0) return s
  const end = s.indexOf(FOLLOWUP_END, begin + FOLLOWUP_BEGIN.length)
  if (end < 0) return s.slice(0, begin) + s.slice(begin + FOLLOWUP_BEGIN.length)
  return (s.slice(0, begin) + s.slice(end + FOLLOWUP_END.length)).trim()
}

/** 从标记块解析推荐问题；只认专用标记，不猜正文问句 */
export function parseFollowUps(text: string): string[] {
  const s = String(text || '')
  const begin = s.lastIndexOf(FOLLOWUP_BEGIN)
  if (begin < 0) return []
  const end = s.indexOf(FOLLOWUP_END, begin + FOLLOWUP_BEGIN.length)
  if (end < 0) return []
  return s.slice(begin + FOLLOWUP_BEGIN.length, end)
    .split('\n')
    .map(l => l.trim().replace(/^[-–—•*·\d一二三四五六七八九十、.\s]+/, '').trim())
    .filter(l => l && l.length <= 60)
    .slice(0, 3)
    .map(q => /[？?]$/.test(q) ? q : q + '？')
}

/** 模型偶尔输出「###一、标题」这类标题后不空格的 Markdown，只规范化行首标题，不动正文里的 #。 */
export function normalizeMarkdown(text: string): string {
  return String(text || '').replace(/^([ \t]*)(#{1,6})[ \t\u3000]*(?=\S)/gm, '$1$2 ')
}

/** 模型常把表格输出成空格对齐的纯文本，补成标准 Markdown 表格再交给 marked 渲染。 */
export function normalizeTables(text: string): string {
  const lines = String(text || '').split('\n')
  const isRow = (s: string) => {
    const t = s.trim()
    if (!t || t.length > 200) return false
    const parts = t.split(/\s{2,}/)
    return parts.length >= 2 && parts.every(p => p.length > 0 && p.length < 40 && !/[。；，：]$/.test(p))
  }
  const out: string[] = []
  let i = 0
  while (i < lines.length) {
    if (isRow(lines[i])) {
      const rows: string[][] = []
      while (i < lines.length && isRow(lines[i])) { rows.push(lines[i].trim().split(/\s{2,}/).map(s => s.trim())); i++ }
      const cols = rows[0].length
      if (rows.length >= 2 && rows.every(r => r.length === cols)) {
        out.push('| ' + rows[0].join(' | ') + ' |')
        out.push('| ' + Array(cols).fill('---').join(' | ') + ' |')
        rows.slice(1).forEach(r => out.push('| ' + r.join(' | ') + ' |'))
      } else out.push(...rows.map(r => r.join('  ')))
      continue
    }
    out.push(lines[i]); i++
  }
  return out.join('\n')
}

/** 只认「独立成行、以问号结尾的短问句」；说明文字/网址/引用片段一律不算推荐问题。 */
export function isRealQuestion(txt: string): boolean {
  const s = String(txt || '').trim()
  if (s.length < 4 || s.length > 60) return false
  if (!/[？?]$/.test(s)) return false
  if (/https?:\/\/|www\.|片段\d|【片段|\([^)]{0,40}\)/.test(s)) return false
  if ((s.match(/[，,]/g) || []).length >= 3) return false
  return true
}

/**
 * 把「明确列举」的推荐问句标记为蓝色可点击（ask-suggest）。
 * 两类来源：①真正的 <li>；②模型用 •/-/数字. 开头、<br> 分隔的问句行
 * （marked 会把它们渲染成 <p> 内文本，不是 <li>）。
 * 关键约束：只认带列举符号的行，普通段落问句（如"是否现在开始？"）一律不碰——
 * 这是之前误判的根源。更准确的推荐问题走模型专用标记块。
 */
export function markSuggestions(html: string): string {
  let out = html.replace(/<li>([\s\S]*?)<\/li>/g, (m: string, inner: string) => {
    const txt = String(inner).replace(/<[^>]+>/g, '').trim()
    return isRealQuestion(txt) ? `<li class="ask-suggest" data-q="${txt.replace(/"/g, '&quot;')}">${inner}</li>` : m
  })
  // 处理 <p> 内用 <br> 分隔的圆点列举行：只给「以列举符号开头且是问句」的行加标记
  out = out.replace(/<p>([\s\S]*?)<\/p>/g, (m: string, inner: string) => {
    if (!/<br\s*\/?>/i.test(inner)) return m
    const parts = inner.split(/(<br\s*\/?>)/i)
    const marked = parts.map(part => {
      if (/^<br/i.test(part)) return part
      const txt = part.replace(/<[^>]+>/g, '').trim()
      const m2 = txt.match(/^[•·▪◦\-*]\s*(.+)$/) || txt.match(/^\d+[.、]\s*(.+)$/)
      if (!m2) return part
      const q = m2[1].trim()
      if (!isRealQuestion(q)) return part
      return `<span class="ask-suggest" data-q="${q.replace(/"/g, '&quot;')}">${part}</span>`
    })
    return '<p>' + marked.join('') + '</p>'
  })
  return out
}

/**
 * 从后端 history 的时间戳 + 耗时推导回答完成时刻。
 * 后端存的是开始时间与 usage.durationMs，切会话/刷新后内存里的 finishedAt 已丢失，
 * 必须在这里重建，否则回答卡片的时间会变空。
 */
export function finishedAtFrom(startTs: number | undefined, durationMs: number | undefined): number | undefined {
  if (startTs == null || !Number.isFinite(startTs)) return undefined
  if (durationMs == null || !Number.isFinite(durationMs) || durationMs < 0) return startTs
  return startTs + durationMs
}

/** 排队项（只依赖 sid 字段，避免与 hook 内部类型循环依赖） */
export interface QueuedLike { sid: string; text: string }

/** 只取某个会话的排队项，带上全局下标供删除 */
export function queuedForSession<T extends QueuedLike>(list: T[], sid: string): Array<{ item: T; i: number }> {
  return list.map((item, i) => ({ item, i })).filter(x => x.item.sid === sid)
}

/**
 * 切回会话时是否保留内存态而非服务端历史。
 * 内存条数多于服务端 = 有尚未落库的流式消息（提问+部分回答），
 * 此时用服务端旧历史覆盖会让"刚在回答的那轮"消失，必须保留内存。
 */
export function shouldKeepCached(cachedLen: number, serverLen: number): boolean {
  return cachedLen > serverLen
}

/**
 * 后端 history 返回的是 ISO 纳秒字符串（2026-11-26T10:56:55.233589571），
 * Number() 会变 NaN、Date 也不认 9 位小数；统一截到毫秒再转时间戳。
 */
export function normalizeTs(v: unknown): number | undefined {
  if (v == null) return undefined
  if (typeof v === 'number') return Number.isFinite(v) ? v : undefined
  const s = String(v)
  const m = s.match(/^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})\.(\d{1,9})(.*)$/)
  const iso = m ? `${m[1]}.${m[2].slice(0, 3)}${m[3]}` : s
  const t = Date.parse(iso)
  return isNaN(t) ? undefined : t
}
