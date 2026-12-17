/**
 * 回答正文渲染：react-markdown + remark-gfm + rehype-sanitize。
 *
 * 替换掉原来「marked 出 HTML 字符串 → 多次正则改 HTML → dangerouslySetInnerHTML」的链路。
 * 现在角标、代码块、推荐追问都在 React 组件层用节点渲染，不再有正则二次加工 HTML 的脆弱操作。
 *
 * 保留的能力（回归清单）：
 *   ① 引用角标 data-cite 可点击  ② 推荐追问 data-q 可点击
 *   ③ 代码块行号/语言/JSON格式化 ④ GFM 表格 ⑤ URL 新标签页
 *   ⑥ 全角括号加粗 ⑦ •项目符号 ⑧ 空括号清理 ⑨ 流式逐字不闪屏
 */
import { Children, cloneElement, Fragment, isValidElement, type ReactNode } from 'react'
import ReactMarkdown, { type Components } from 'react-markdown'
import remarkGfm from 'remark-gfm'
import rehypeRaw from 'rehype-raw'
import rehypeSanitize, { defaultSchema } from 'rehype-sanitize'
import type { CiteSource } from '@/types'
import { isRealQuestion } from '@/lib/chatText'
import { prepareMarkdown, CITE_OPEN, CITE_CLOSE, CODE_OPEN, CODE_CLOSE } from '@/lib/markdownSource'
import { renderCodeBlock } from '@/lib/markdown'

/** rehype-sanitize 默认 schema 允许 className/data-*，这里显式放开 cite/ask 需要的属性 */
const schema = {
  ...defaultSchema,
  attributes: {
    ...defaultSchema.attributes,
    span: [...(defaultSchema.attributes?.span || []), 'className', 'dataCite', 'title'],
    li: [...(defaultSchema.attributes?.li || []), 'className', 'dataQ'],
    a: [...(defaultSchema.attributes?.a || []), 'target', 'rel']
  }
}

/** 把 children 扁平化成纯文本（判断是否是推荐问句用） */
function plainText(nodes: ReactNode): string {
  return Children.toArray(nodes).map(n => {
    if (typeof n === 'string' || typeof n === 'number') return String(n)
    if (isValidElement(n)) return plainText((n.props as { children?: ReactNode }).children)
    return ''
  }).join('').trim()
}

/**
 * 递归遍历 React children，把文本节点里的占位符替换成真实节点：
 *  - CITE_OPEN<n[,m]>CITE_CLOSE → 可点击角标 span
 *  - CODE_OPEN<i>CODE_CLOSE     → 代码块 div（dangerouslySetInnerHTML，内容由 renderCodeBlock 自行转义）
 *
 * 只在 p / li 等容器里调用；代码块内部不会走到这里（预处理已摘出）。
 */
function expandPlaceholders(
  nodes: ReactNode,
  sources: CiteSource[] | undefined,
  codeBlocks: string[]
): ReactNode {
  return Children.map(nodes, (child, idx) => {
    if (typeof child === 'string') {
      const out: ReactNode[] = []
      const re = new RegExp(`(${CITE_OPEN}[\\d,]+${CITE_CLOSE}|${CODE_OPEN}\\d+${CODE_CLOSE})`, 'g')
      let last = 0
      let m: RegExpExecArray | null
      while ((m = re.exec(child))) {
        if (m.index > last) out.push(child.slice(last, m.index))
        const token = m[0]
        if (token.startsWith(CITE_OPEN)) {
          const ids = token.slice(CITE_OPEN.length, -CITE_CLOSE.length)
          const nums = ids.split(',').map(Number).filter(n => n >= 1 && n <= (sources?.length || 0))
          if (nums.length) {
            const tip = nums.map(n => sources?.[n - 1]?.fileName || '未知').join(' / ')
            out.push(<span key={'c' + idx + '-' + m.index} className="cite-tag"
              data-cite={nums.join(',')} title={tip}>
              {/* 与弹框统一口径：显示文档内切片号（chunkIndex 是 0-based，+1 后与弹框「第N段」一致）；
                  data-cite 仍存命中序号，点击过滤逻辑不变。用户要纯数字，去掉「片段」前缀。 */}
              {nums.map(n => Number(sources?.[n - 1]?.chunkIndex || 0) + 1).join('、')}
            </span>)
          }
        } else {
          const ci = Number(token.slice(CODE_OPEN.length, -CODE_CLOSE.length))
          const html = codeBlocks[ci]
          if (html) {
            out.push(<div key={'b' + idx + '-' + m.index} dangerouslySetInnerHTML={{ __html: html }} />)
          }
        }
        last = m.index + token.length
      }
      if (last < child.length) out.push(child.slice(last))
      return out.length ? out : null
    }
    if (isValidElement(child)) {
      // 不递归进 pre/code——代码块内容不该被当正文处理
      const tag = child.type as { name?: string } | string
      const name = typeof tag === 'string' ? tag : tag?.name
      if (name === 'pre' || name === 'code') return child
      // 必须 cloneElement 保留原元素（<a href>、<strong> 等）——
      // 之前用 Fragment 包 children 会把元素的 props 全丢掉，导致链接/加粗消失。
      return cloneElement(child as React.ReactElement<{ children?: ReactNode }>, { key: 'f' + idx },
        expandPlaceholders((child.props as { children?: ReactNode }).children, sources, codeBlocks))
    }
    return child
  })
}

/**
 * 把推荐问句标成可点击：
 *  - li 整行是问句 → 给 li 加 class/data-q
 *  - p 内 <br> 分隔的多行 → 问句行包成 span.ask-suggest（保留 br）
 * 关键约束：孤立确认句（"是否现在开始？"）不标，此前误判的根源。
 */
function markQuestionNodes(nodes: ReactNode): ReactNode {
  return Children.map(nodes, (child, idx) => {
    if (!isValidElement(child)) return child
    const tag = child.type as { name?: string } | string
    const name = typeof tag === 'string' ? tag : tag?.name
    const props = child.props as { children?: ReactNode; className?: string }

    if (name === 'li') {
      const q = plainText(props.children)
      return isRealQuestion(q)
        ? <li key={'q' + idx} className={[props.className, 'ask-suggest'].filter(Boolean).join(' ')} data-q={q}>
          {props.children}
        </li>
        : child
    }

    if (name === 'p') {
      const parts = Children.toArray(props.children)
      const brCount = parts.filter(p => isValidElement(p) && (p.type === 'br')).length
      if (!brCount) return child
      // 按 <br> 切段，先算问句总数，≥2 条才标（成组），单条必须是列举符号开头
      const segs: ReactNode[][] = [[]]
      parts.forEach(p => {
        if (isValidElement(p) && p.type === 'br') segs.push([])
        else segs[segs.length - 1].push(p)
      })
      const questions = segs.map(seg => {
        const txt = plainText(seg)
        const listed = /^[•·▪◦\-*]\s*|^\d+[.、]\s*/.test(txt)
        const q = listed ? txt.replace(/^[•·▪◦\-*]\s*|^\d+[.、]\s*/, '') : txt
        return isRealQuestion(q) ? { q, listed } : null
      })
      const group = questions.filter(x => x && !x.listed).length >= 2
      const marked = segs.flatMap((seg, si) => {
        const q = questions[si]
        const node = <Fragment key={'s' + si}>{seg}</Fragment>
        if (q && (q.listed || group)) {
          return [<span key={'m' + si} className="ask-suggest" data-q={q.q}>{seg}</span>]
        }
        return [node]
      })
      // 把 <br> 插回段之间
      const withBr: ReactNode[] = []
      marked.forEach((n, i) => {
        if (i > 0) withBr.push(<br key={'br' + i} />)
        withBr.push(n)
      })
      return cloneElement(child as React.ReactElement<{ children?: ReactNode }>, { key: 'p' + idx }, withBr)
    }
    return child
  })
}

export default function MarkdownView({ text, sources, streaming }: {
  text: string
  sources?: CiteSource[]
  streaming?: boolean
}) {
  const prepared = prepareMarkdown(text, sources, renderCodeBlock)

  // components 里做节点级替换——不再有"HTML 字符串 → 正则改 → 再插入"的环节
  const components: Components = {
    p({ children, node: _node, ...props }) {
      const expanded = expandPlaceholders(children, sources, prepared.codeBlocks)
      return <p {...props}>{markQuestionNodes(expanded)}</p>
    },
    li({ children, node: _node, ...props }) {
      const expanded = expandPlaceholders(children, sources, prepared.codeBlocks)
      const marked = markQuestionNodes(<li {...props}>{expanded}</li>)
      return <>{marked}</>
    },
    a({ children, node: _node, ...props }) {
      return <a {...props} target="_blank" rel="noopener noreferrer">{children}</a>
    },
    // marked 时代的 <strong>含全角括号</strong> 预转换已不需要：remark-gfm 能正确解析；
    // 若模型输出仍带字面 <strong>，rehype-sanitize 会保留该标签，由 React 正常渲染。
    code({ children, className, ...props }) {
      const match = /language-([\w+-]+)/.exec(className || '')
      if (!match) return <code {...props} className={className}>{children}</code>
      const code = String(children).replace(/\n$/, '')
      return <div dangerouslySetInnerHTML={{ __html: renderCodeBlock(match[1], code) }} />
    }
  }

  return <>
    <ReactMarkdown
      remarkPlugins={[remarkGfm]}
      // 顺序关键：rehypeRaw 先把预处理生成的 <strong> 等 HTML 解析成节点，
      // rehypeSanitize 再净化（防模型夹带 script/onerror 等），最后才到 React 渲染。
      rehypePlugins={[rehypeRaw, [rehypeSanitize, schema]]}
      components={components}
    >{prepared.text}</ReactMarkdown>
    {streaming && <span className="cursor" />}
  </>
}
