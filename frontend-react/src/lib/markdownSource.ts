/**
 * Markdown 渲染前的文本预处理：纯函数，无 React / DOM 依赖。
 *
 * 从原 renderMarkdown 里拆出「输入规范化」部分——这些补丁是给模型不规范输出擦屁股的，
 * 与具体渲染框架无关，换成 react-markdown 后必须原样保留：
 *   - 推荐追问标记块剥离（含流式半成品隐藏）
 *   - 代码块摘取（用私有区占位符，避免后续正则误伤代码内容）
 *   - 空引用括号 / 裸「片段N」清理
 *   - 引用角标转成占位符（组件层再渲染成可点击 span，不再用字符串拼 HTML）
 *   - 裸域名 / 标题 / 列表符号 / 伪表格规范化
 */
import type { CiteSource } from '@/types'
import {
  normalizeMarkdown, normalizeTables, stripFollowUpBlock, escapeBareUrls
} from '@/lib/chatText'

/** 私有区占位符：不会被 markdown 解析、也不会与用户正文冲突 */
export const CITE_OPEN = '\uE100'
export const CITE_CLOSE = '\uE101'
export const CODE_OPEN = '\uE102'
export const CODE_CLOSE = '\uE103'

export interface PreparedMarkdown {
  /** 可直接交给 react-markdown 的文本 */
  text: string
  /** 代码块占位符对应的渲染结果（HTML 字符串，已在组件层安全插入） */
  codeBlocks: string[]
}

/**
 * 预处理回答正文。
 *
 * @param text    模型原始输出
 * @param sources 本轮引用片段（用于校验角标序号是否在范围内）
 * @param renderCode 把代码块渲染成 HTML 的回调（保留在组件层，避免本模块依赖 DOM）
 */
export function prepareMarkdown(
  text: string,
  sources: CiteSource[] | undefined,
  renderCode: (lang: string, code: string) => string
): PreparedMarkdown {
  let clean = stripFollowUpBlock(text)
  const codeBlocks: string[] = []

  // 代码块先摘出来：避免 URL / 表格 / 角标正则误伤代码内容。
  // 按 CommonMark 规则：围栏至少 3 个反引号，闭合围栏长度 ≥ 开始长度，且围栏在行首。
  // 旧正则写死 3 个反引号，遇到模型输出的 ```` ```echarts ````（表示字面量三反引号）
  // 会把内部的 ``` 当代码块摘走、剩下两个反引号又配成一对，渲染出两个空代码块。
  // 结尾允许是闭合围栏或文本末尾——流式输出围栏未闭合时也要先把框架渲染出来。
  // 用 RegExp 构造：闭合围栏 \2 精确匹配开始围栏的反引号数量。
  // 两个关键约束解决误切：① 围栏必须在行首；② 围栏后必须紧跟换行——
  // 这样 ```` ```echarts ```` 这种行内四反引号（后面是代码内容不是换行）不会被当代码块。
  const FENCE_RE = new RegExp(
    '(^|\\n)(`{3,})([\\w+-]*)[ \\t]*\\r?\\n([\\s\\S]*?)(?:\\n\\2[ \\t]*(?:\\n|$)|$)', 'g')
  clean = clean.replace(FENCE_RE,
    (_m, prefix: string, _fence: string, lang: string, code: string) => {
      codeBlocks.push(renderCode(lang.trim(), code))
      return prefix + CODE_OPEN + (codeBlocks.length - 1) + CODE_CLOSE
    })

  // 空引用括号（【】【】）：括号里可能夹全角空格/零宽字符，\s 覆盖不到，单独列出来。
  // 半角 [] 保留——正文里的数组字面量与任务列表都可能合法使用。
  clean = clean.replace(/【[\s\u3000\u2000-\u200F\uFEFF]*】/g, '')

  // 正文裸写「片段1」当主语（如"片段1指出…"）不展示；任何括号内的片段号都留给下面的角标转换。
  // 注意：不能用"前一个字符是（"判断——（来源：片段1、2）里前面是冒号；
  // 也不能清掉"片段1、"后只留"2"——角标会变成只剩 2。这里按括号深度判断最稳。
  let depth = 0
  clean = clean.replace(/[（(]|[）)]|片段\d+/g, (m) => {
    if (m === '（' || m === '(') { depth++; return m }
    if (m === '）' || m === ')') { depth = Math.max(0, depth - 1); return m }
    return depth > 0 ? m : ''   // 括号外的裸"片段N"才清掉
  })

  if (sources?.length) {
    // （片段2）/（来源：片段5）/ 新格式 [1][2] → 私有区占位符，组件层渲染成 .cite-tag
    clean = clean.replace(/[（(](?:来源[:：]\s*)?片段([\d、,，\s]+)[）)]/g, (_m, ids: string) => {
      const nums = ids.split(/[、,，\s]+/).map(x => Number(x.trim()))
        .filter(n => n >= 1 && n <= sources.length)
      return nums.length ? CITE_OPEN + [...new Set(nums)].join(',') + CITE_CLOSE : ''
    })
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, m => {
      const nums = Array.from(new Set((m.match(/\d+/g) || []).map(Number)))
        .filter(n => n >= 1 && n <= sources.length)
      return nums.length ? CITE_OPEN + nums.join(',') + CITE_CLOSE : ''
    })
  } else {
    // 没有可对应的引用来源时，裸编号没有意义，直接去掉
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, '')
  }

  // 输入规范化补丁（与渲染框架无关，必须保留）
  return {
    text: normalizeTables(normalizeMarkdown(escapeBareUrls(clean))),
    codeBlocks
  }
}
