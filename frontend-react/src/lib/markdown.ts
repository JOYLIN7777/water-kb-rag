/**
 * 问答 Markdown 渲染与代码块着色：纯函数，无 React 依赖。
 * 从 IndexPage 抽离，便于独立维护与单测。
 */
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import type { CiteSource } from '@/types'
import {
  normalizeMarkdown, normalizeTables, markSuggestions, stripFollowUpBlock, escapeBareUrls
} from '@/lib/chatText'

export function renderMarkdown(text: string, sources?: CiteSource[]): string {
  // 剥掉推荐追问标记块：它单独渲染成可点击卡片，不作为正文显示
  let clean = stripFollowUpBlock(text)
  // 围栏代码块先摘出来，直接生成最终 HTML 存起来，正文只留纯字母占位符。
  // 三个原因：① 避免 URL/表格/角标正则误伤代码内容；
  //          ② 占位符必须纯字母——带 @ % _ 的写法会被 markdown/净化器改写；
  //          ③ 代码块 HTML 在净化之后插入，不经过 marked 与 DOMPurify 的二次加工。
  // 结尾允许是闭合围栏或文本末尾：流式输出围栏未闭合时也要先把框架渲染出来。
  // 按 CommonMark 规则：围栏在行首、后面必须换行、闭合围栏数量 = 开始数量。
  // 否则 ```` ```echarts ```` 这类行内四反引号会被误切成两个空代码块（见 markdownSource.ts 注释）。
  const blocks: string[] = []
  const FENCE_RE = new RegExp(
    '(^|\\n)(`{3,})([\\w+-]*)[ \\t]*\\r?\\n([\\s\\S]*?)(?:\\n\\2[ \\t]*(?:\\n|$)|$)', 'g')
  clean = clean.replace(FENCE_RE, (_m, prefix: string, _fence: string, lang: string, code: string) => {
    blocks.push(renderCodeBlock(lang.trim(), code))
    return prefix + 'CODEBLOCKPLACEHOLDER' + (blocks.length - 1) + 'END'
  })
  // 模型偶尔输出空的引用括号（【】【】），没有任何指向，直接清掉；
  // 半角 [] 保留——正文里的数组字面量与任务列表都可能合法使用。
  // 括号里可能夹全角空格/零宽字符，\s 覆盖不到零宽，单独列出来。
  clean = clean.replace(/【[\s\u3000\u2000-\u200F\uFEFF]*】/g, '')
  // 模型偶尔在正文裸写「片段1」当主语（如"片段1指出…"），这类内部编号不展示给用户。
  // 用负向后顾/前瞻排除「（片段N）」这种括号形式，留给下面的角标转换处理。
  // 按括号深度判断：括号内（含「来源：片段1、2」这种前面是冒号的）都留给角标转换，
  // 只清括号外裸写的片段号。旧版只看前后字符，会把「片段1、2」清成「、2」。
  let depth = 0
  clean = clean.replace(/[（(]|[）)]|片段\d+/g, (m) => {
    if (m === '（' || m === '(') { depth++; return m }
    if (m === '）' || m === ')') { depth = Math.max(0, depth - 1); return m }
    return depth > 0 ? m : ''
  })
  if (sources?.length) {
    // 把模型写的「（片段2）」「（来源：片段5）」转成可点击角标
    clean = clean.replace(/[（(](?:来源[:：]\s*)?片段([\d、,，\s]+)[）)]/g, (_m, ids: string) => {
      const nums = ids.split(/[、,，\s]+/).map(x => Number(x.trim())).filter(n => n >= 1 && n <= sources.length)
      if (!nums.length) return ''
      // 与弹框统一：显示文档内切片号（chunkIndex+1），纯数字不带「片段」前缀
      const label = nums.map(n => Number(sources[n - 1]?.chunkIndex || 0) + 1).join('、')
      const tip = nums.map(n => sources[n - 1]?.fileName || '未知').join(' / ')
      return `<span class="cite-tag" data-cite="${nums.join(',')}" title="${tip.replace(/"/g, '&quot;')}">${label}</span>`
    })
    // 新格式 [1]、[2]、[1][2] → 可点击角标；超出引用列表的序号直接丢弃
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, m => {
      const nums = Array.from(new Set((m.match(/\d+/g) || []).map(Number)))
        .filter(n => n >= 1 && n <= sources.length)
      if (!nums.length) return ''
      const tip = nums.map(n => sources[n - 1]?.fileName || '未知').join(' / ')
      return `<span class="cite-tag" data-cite="${nums.join(',')}" title="${tip.replace(/"/g, '&quot;')}">${nums.join(',')}</span>`
    })
  } else {
    // 没有可对应的引用来源时，裸编号没有意义，直接去掉
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, '')
  }
  const html = marked.parse(normalizeTables(normalizeMarkdown(escapeBareUrls(clean))), { breaks: true }) as string
  const safe = DOMPurify.sanitize(markSuggestions(html))
    // 净化后把代码块 HTML 插回来：内容已自行转义，不会引入外部脚本
    .replace(/(?:<p[^>]*>)?CODEBLOCKPLACEHOLDER(\d+)END(?:<\/p>)?/g,
      (_m, i: string) => blocks[Number(i)] || '')
  // 所有链接新标签页打开；rel 防止 opener 被滥用
  return safe.replace(/<a\s([^>]*)>/g, (_m, attrs: string) =>
    /target=/i.test(attrs) ? `<a ${attrs}>` : `<a ${attrs} target="_blank" rel="noopener noreferrer">`)
    // 最终输出再兜底清一次空括号：模型可能把括号写在标点或加粗边界上，前面那轮未必覆盖
    .replace(/【[\s\u3000\u2000-\u200F\uFEFF]*】/g, '')
}

/**
 * 把 JSON 文本重新序列化成 2 空格缩进。
 * 模型输出的 JSON 常常是压成一行或缩进混乱，解析成功就统一格式化；
 * 尾逗号是最常见的语法错误，去掉后重试一次；仍失败则原样返回，不丢模型输出。
 */
export function formatJson(code: string): string {
  const text = code.trim()
  const pretty = (s: string): string | null => {
    try {
      return JSON.stringify(JSON.parse(s), null, 2)
    } catch {
      return null
    }
  }
  const direct = pretty(text)
  if (direct !== null) {
    return direct
  }
  const withoutTrailingComma = text.replace(/,(\s*[}\]])/g, '$1')
  return pretty(withoutTrailingComma) ?? code
}

/**
 * 所有非空行都没有前导空白 → 这段代码被压平了，需要重排缩进。
 * 只要有一行带缩进就不动，避免把原本正常的代码改坏。
 */
export function isFlat(code: string): boolean {
  const lines = code.split('\n').filter(line => line.trim())
  return lines.length > 1 && lines.every(line => !/^[ \t]/.test(line))
}

/**
 * 按花括号层级重排缩进。
 * 只处理压平场景，字符串里的括号可能误判，但对「模型把代码挤成一行行」足够可用；
 * 不做完整词法分析，避免引入几百 KB 的格式化库。
 */
export function reindent(code: string): string {
  const out: string[] = []
  let depth = 0
  for (const raw of code.split('\n')) {
    const line = raw.trim()
    if (!line) {
      out.push('')
      continue
    }
    // 以右括号开头的行先退一级，再按本级缩进
    const startsWithClose = line.startsWith('}') || line.startsWith(')') || line.startsWith(']')
    if (startsWithClose) {
      depth = Math.max(0, depth - 1)
    }
    out.push('  '.repeat(depth) + line)
    const opens = (line.match(/[{([]/g) || []).length
    const closes = (line.match(/[})\]]/g) || []).length
    // 行首的右括号上面已经抵扣过，这里只算剩余净增量
    const net = opens - closes + (startsWithClose ? 1 : 0)
    depth = Math.max(0, depth + net)
  }
  return out.join('\n')
}

/**
 * 代码块渲染：HTML 转义 + 行号 + JSON 四类 token 着色。
 * 自行接管而不是依赖 marked 的 code renderer，保证模型写法不规范时也能正确显示。
 */
export function renderCodeBlock(lang: string, code: string): string {
  // renderer 拿到的 text 是未转义的原始代码，这里统一转义一次再着色
  const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  const language = (lang || 'text').toLowerCase()
  // 模型常把 JSON 压成一行、或缩进不统一，这里主动格式化，不能只做展示
  let source = language === 'json' ? formatJson(code) : code
  // 代码类语言：整段没有任何前导缩进说明被压平了，按括号层级重排一次
  if (language !== 'json' && isFlat(source)) {
    source = reindent(source)
  }
  const lines = source.replace(/\n$/, '').split('\n')
  const body = lines
    .map((line, i) => {
      const safeLine = esc(line)
      // 行号用内联样式固定宽度，避免依赖 counter 与外部 CSS
      return `<span style="display:block;white-space:pre;padding-left:2.6em;position:relative">`
        + `<span style="position:absolute;left:0;width:1.8em;text-align:right;color:#42536f;user-select:none">${i + 1}</span>`
        + safeLine + `</span>`
    })
    .join('')
  return `<div style="border:1px solid #1f2a44;border-radius:9px;overflow:hidden;margin:11px 0;background:#111c33">`
    + `<div style="padding:6px 12px;background:#16233d;border-bottom:1px solid #1f2a44;`
    + `font-size:11px;color:#8fa3c8;letter-spacing:.4px">${esc(language)}</div>`
    + `<pre style="margin:0;padding:11px 14px 13px;color:#dbe4f5;overflow-x:auto;`
    + `font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:12.5px;line-height:1.65">`
    + body + `</pre></div>`
}
