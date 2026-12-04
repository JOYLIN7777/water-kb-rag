/**
 * 问答文本纯函数：Markdown 规范化、推荐问题识别、时间戳归一化。
 * 无 React / DOM 依赖，独立成模块便于单测。
 */

/** 推荐追问专用标记（与后端 prompt / RagChatService 一致） */
export const FOLLOWUP_BEGIN = '【推荐追问】'
export const FOLLOWUP_END = '【推荐追问结束】'
export const ANALYSIS_BEGIN = '【分析依据】'
export const ANALYSIS_END = '【分析依据结束】'

/** 从正文提取分析依据块，返回干净正文与依据文本 */
export function splitAnalysisBlock(text: string): { body: string; analysis: string } {
  const s = String(text || '')
  const begin = s.indexOf(ANALYSIS_BEGIN)
  if (begin < 0) return { body: s, analysis: '' }
  const end = s.indexOf(ANALYSIS_END, begin + ANALYSIS_BEGIN.length)
  const analysis = end < 0
    ? s.slice(begin + ANALYSIS_BEGIN.length)
    : s.slice(begin + ANALYSIS_BEGIN.length, end)
  const body = (s.slice(0, begin) + (end < 0 ? '' : s.slice(end + ANALYSIS_END.length))).trim()
  return { body, analysis: analysis.trim() }
}

/** 剥掉正文里的推荐追问标记块，避免把标记文字渲染给用户 */
export function stripFollowUpBlock(text: string): string {
  // 模型偶尔在标记中间加空格（【推荐追问 结束】），统一去掉空格后再按标准标记清理
  let s = String(text || '').replace(/【推荐追问\s*(开始|结束)?】/g, m => m.replace(/\s+/g, ''))
  s = s.replace(/【推荐追问开始】/g, FOLLOWUP_BEGIN)
  const begin = s.lastIndexOf(FOLLOWUP_BEGIN)
  if (begin < 0) return stripPartialMarker(s)
  const end = s.indexOf(FOLLOWUP_END, begin + FOLLOWUP_BEGIN.length)
  // 结束标记还没流式到齐：正文只取标记块之前的部分，避免「【推荐追问结束」半成品闪出来
  if (end < 0) return s.slice(0, begin).trim()
  return (s.slice(0, begin) + s.slice(end + FOLLOWUP_END.length)).trim()
}

/** 流式逐字到达时，隐藏尚未凑齐的追问标记前缀（如「【推荐追」），避免闪一堆无意义文本 */
function stripPartialMarker(s: string): string {
  // 只看结尾 2~7 字符：必须是以「【推」开头且是已知标记的真前缀才截，
  // 正常正文里的「【片段3】」不受影响
  for (let len = 2; len <= 7 && len <= s.length; len++) {
    const tail = s.slice(s.length - len)
    if (tail.startsWith('【推') &&
        (FOLLOWUP_BEGIN.startsWith(tail) || FOLLOWUP_END.startsWith(tail))) {
      return s.slice(0, s.length - len)
    }
  }
  return s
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
  let s = String(text || '').replace(/^([ \t]*)(#{1,6})[ \t\u3000]*(?=\S)/gm, '$1$2 ')
  // 模型常用 • / ‣ 当项目符号，marked 只认 -/*/+；不转会导致整行不按列表渲染、加粗也跟着失效
  s = s.replace(/^([ \t]*)[•‣·][ \t]*/gm, '$1- ')
  // 并列加粗小标题（**预报**：/ **预警**：…）模型有时加 - 有时不加，
  // marked 会把带 - 的渲染成带圆点列表项、不带的顶格，同一层级显示不一致。
  // 统一去掉这类行的列表符号，全部顶格加粗。
  s = s.replace(/^[ \t]*(?:[-*+]|\d+\.)[ \t]+(\*\*[^*\n]+\*\*[：:])/gm, '$1')
  // marked 的 GFM 规则：加粗内容含全角括号（如「**知识大模型（如大禹知水）**」）时
  // 不会识别为 strong，直接显示 **。先转成 HTML 标签，DOMPurify 会保留 strong。
  s = s.replace(/\*\*([^*\n]+)\*\*/g, (_m, inner: string) => {
    if (!/[（）()]/.test(inner)) return `**${inner}**`   // 普通加粗交给 marked
    return `<strong>${inner}</strong>`
  })
  return s
}

/**
 * 把裸域名转成显式 Markdown 链接，防止 marked 的 autolink 把后面整段中文吞进链接。
 * 实测：marked 遇到「www.mwr.gov.cn）、广西水利厅官网（slt.gxzf.gov.cn）或其他…」
 * 会生成一个横跨整段的 <a>，把无关正文全染成蓝色链接。显式 [text](url) 可精确界定边界。
 */
export function escapeBareUrls(text: string): string {
  let out = String(text || '')
  // ① 完整 URL（http/https，可带端口、路径、#、?）先显式包成 Markdown 链接。
  //    marked 的 autolink 遇到「https://host:port/path#login）属于…」会把后面整段中文
  //    吞进 <a>，整段变蓝。显式 [url](url) 能精确界定边界。
  //    终止条件排除中文、全角标点与常见半角标点，避免把「）、，。」算进 URL。
  // 用尖括号自动链接而不是 [url](url)：后者在下一轮 ① 替换中，
  // 括号内的 URL 前正好是 '('，会被再次包成链接，形成 [[url](url)](url)，
  // marked 解析失败后把源码原样吐给用户（页面上出现「[https://…](https://…)」）。
  out = out.replace(/(^|[\s（(【「])(https?:\/\/[^\s<>)（）【」，。；、]+)/g, (_m, pre, url) => {
    // 去掉 URL 末尾可能粘连的半角标点
    const clean = url.replace(/[.,;:!?]+$/, '')
    return `${pre}<${clean}>`
  })
  // ② 裸域名（www.xxx 或 xxx.gov.cn）同样用自动链接，`<` 不会成为下一轮的边界
  const bare = /(^|[\s（(【「])((?:www\.)?[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,})/g
  return out.replace(bare, (m, pre, domain) => {
    return `${pre}<http://${domain}>`
  })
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
  // 处理 <p> 内 <br> 分隔的行：两类可点击
  //   ①圆点/数字列举的问句行（单条即可）
  //   ②成组出现的纯问句行（一组≥2 条都是问句）——模型常把推荐追问写成裸问句换行，
  //     而"是否现在开始？"这类孤立确认句不会成组，仍不被误标。
  out = out.replace(/<p>([\s\S]*?)<\/p>/g, (m: string, inner: string) => {
    if (!/<br\s*\/?>/i.test(inner)) return m
    const parts = inner.split(/(<br\s*\/?>)/i)
    const lineParts = parts.map((part, idx) => {
      if (/^<br/i.test(part)) return { part, idx, q: null as string | null, listed: false }
      const txt = part.replace(/<[^>]+>/g, '').trim()
      const m2 = txt.match(/^[•·▪◦\-*]\s*(.+)$/) || txt.match(/^\d+[.、]\s*(.+)$/)
      const q = m2 ? m2[1].trim() : txt
      const listed = !!m2
      return { part, idx, q: isRealQuestion(q) ? q : null, listed }
    })
    // 统计成组问句：同一段里≥2 条问句行（至少一条带列举符号，或全是裸问句）
    const qCount = lineParts.filter(x => x.q && !x.listed).length
    const hasGroup = qCount >= 2
    const marked = lineParts.map(x => {
      if (!x.q) return x.part
      if (x.listed || hasGroup) {
        return `<span class="ask-suggest" data-q="${x.q.replace(/"/g, '&quot;')}">${x.part}</span>`
      }
      return x.part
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
