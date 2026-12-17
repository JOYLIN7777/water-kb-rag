import { describe, expect, it } from 'vitest'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import MarkdownView from './MarkdownView'
import type { CiteSource } from '@/types'

const sources: CiteSource[] = [
  { fileName: 'a.pdf', chunkIndex: 7, preview: '' },   // 弹框显示「第8段」
  { fileName: 'b.docx', chunkIndex: 2, preview: '' }  // 弹框显示「第3段」
]

/** SSR 渲染组件，验证输出 HTML 结构（组件是纯渲染，SSR 足够） */
const render = (text: string, src = sources, streaming = false) =>
  renderToStaticMarkup(createElement(MarkdownView, { text, sources: src, streaming }))

describe('MarkdownView 组件化渲染（9 项回归）', () => {
  it('① 引用角标显示文档内切片号（纯数字），data-cite 仍为命中序号', () => {
    const html = render('见（片段1、2）')
    expect(html).toContain('class="cite-tag"')
    expect(html).toContain('data-cite="1,2"')       // 点击过滤仍按命中序号
    expect(html).toContain('title="a.pdf / b.docx"')
    expect(html).toContain('>8、3</span>')           // chunkIndex 7+1=8、2+1=3，与弹框「第8段/第3段」一致
    expect(html).not.toContain('片段8')
  })

  it('② 推荐追问（li 问句）渲染成 .ask-suggest，带 data-q', () => {
    const html = render('- 水库汛限水位如何确定？\n- 普通说明文字')
    expect(html).toContain('class="ask-suggest"')
    expect(html).toContain('data-q="水库汛限水位如何确定？"')
    expect(html.match(/ask-suggest/g)).toHaveLength(1)   // 普通说明不能被误标
  })

  it('③ 代码块渲染：语言标签、行号、JSON 格式化', () => {
    const html = render('```json\n{"a":1}\n```')
    expect(html).toContain('json')
    expect(html).toContain('>1</span>')          // 行号
    expect(html).toContain('"a": 1')             // 格式化后带空格（dangerouslySetInnerHTML 原样输出）
  })

  it('④ GFM 表格渲染', () => {
    const html = render('| 站点 | 水位 |\n|---|---|\n| 水库A | 45.50 |')
    expect(html).toContain('<table>')
    expect(html).toContain('45.50')
  })

  it('⑤ 裸域名自动链接、新标签页、rel=noopener', () => {
    const html = render('见 www.mwr.gov.cn 官网')
    expect(html).toContain('href="http://www.mwr.gov.cn"')
    expect(html).toContain('target="_blank"')
    expect(html).toContain('rel="noopener noreferrer"')
  })

  it('⑥ 全角括号加粗经预处理后显示为 strong', () => {
    const html = render('**知识大模型（如大禹知水）**关键')
    expect(html).toContain('<strong>知识大模型（如大禹知水）</strong>')
  })

  it('⑦ •项目符号渲染成列表', () => {
    const html = render('• 要点一\n• 要点二')
    expect(html).toContain('<ul>')
    expect(html).toContain('要点一')
  })

  it('⑧ 空引用括号清理干净', () => {
    const html = render('答【】案【　】')
    expect(html).not.toContain('【】')
    expect(html).toContain('答案')
  })

  it('⑨ 流式时追加光标 span', () => {
    expect(render('正文', sources, true)).toContain('class="cursor"')
    expect(render('正文', sources, false)).not.toContain('class="cursor"')
  })

  it('XSS 净化：模型夹带的 onerror/script 不进入输出', () => {
    const html = render('<img src=x onerror="alert(1)">危险<script>alert(2)</script>')
    expect(html).not.toContain('onerror')
    expect(html).not.toContain('<script')
    expect(html).toContain('危险')
  })

  it('无引用来源时裸编号不渲染成角标', () => {
    const html = render('见[1][2]结论', [])
    expect(html).not.toContain('cite-tag')
    expect(html).toContain('见结论')
  })
})
