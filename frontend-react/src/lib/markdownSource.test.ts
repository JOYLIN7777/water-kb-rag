import { describe, expect, it } from 'vitest'
import { prepareMarkdown, CITE_OPEN, CITE_CLOSE, CODE_OPEN, CODE_CLOSE } from './markdownSource'
import type { CiteSource } from '@/types'

const sources: CiteSource[] = [
  { fileName: 'a.pdf', chunkIndex: 1, preview: '' },
  { fileName: 'b.docx', chunkIndex: 2, preview: '' }
]

const prep = (text: string, src = sources) =>
  prepareMarkdown(text, src, (lang, code) => `<CODE:${lang}>${code}</CODE>`)

describe('prepareMarkdown 输入规范化（切换 react-markdown 后必须保留）', () => {
  it('推荐追问标记块被剥离', () => {
    expect(prep('正文。【推荐追问】\n- 问题一？\n【推荐追问结束】').text.trim()).toBe('正文。')
  })

  it('流式半成品标记不闪出', () => {
    expect(prep('正文。【推荐追').text.trim()).toBe('正文。')
  })

  it('代码块摘成占位符，正文不再有代码内容', () => {
    const r = prep('前\n```json\n{"a":1}\n```\n后')
    expect(r.text).toContain(CODE_OPEN + '0' + CODE_CLOSE)
    expect(r.text).not.toContain('{"a":1}')
    expect(r.codeBlocks[0]).toContain('<CODE:json>')
  })

  it('流式未闭合围栏也摘成占位符', () => {
    const r = prep('```java\nint a = 1;')
    expect(r.text).toContain(CODE_OPEN + '0' + CODE_CLOSE)
    expect(r.codeBlocks[0]).toContain('int a = 1;')
  })

  it('四反引号内联代码块（```` ```echarts ``` ````）不被误切成两个代码块', () => {
    // 模型原文：其中可能包含 ```` ```echarts\n{...}\n``` ```` 格式的图表数据块；
    // 这是 Markdown 表示"字面量三反引号"的标准写法。旧正则只认三个反引号，
    // 会把里面的三反引号当代码块摘走、剩余两个反引号又配成一对，渲染出两个空代码块。
    const text = '字段解释：其中可能包含 ```` ```echarts\\n{...}\\n``` ```` 格式的图表数据块；'
    const r = prep(text)
    expect(r.codeBlocks).toHaveLength(0)             // 不该产生任何代码块
    expect(r.text).toContain('```echarts')           // 三反引号作为字面量保留在正文
    expect(r.text).toContain('格式的图表数据块')
  })

  it('四反引号真代码块（长围栏包代码）正常摘取', () => {
    const r = prep('````markdown\n```js\ncode\n```\n````')
    expect(r.codeBlocks).toHaveLength(1)
    expect(r.codeBlocks[0]).toContain('```js')
    expect(r.text).not.toContain('```js')
  })

  it('空引用括号清理', () => {
    expect(prep('答【】案【　】').text.replace(/\s/g, '')).toBe('答案')
  })

  it('裸"片段N"去掉，括号内片段转角标占位符', () => {
    const r = prep('片段1指出（片段2）也可（来源：片段1、2）')
    expect(r.text).not.toContain('片段1指出')
    expect(r.text).toContain(CITE_OPEN + '2' + CITE_CLOSE)
    expect(r.text).toContain(CITE_OPEN + '1,2' + CITE_CLOSE)
  })

  it('[1][2] 新格式转角标占位符，去重且校验范围', () => {
    const r = prep('见[1][2][1]和[99]')
    expect(r.text).toContain(CITE_OPEN + '1,2' + CITE_CLOSE)
    expect(r.text).not.toContain('[99]')
    expect(r.text).not.toContain('[1]')
  })

  it('没有引用来源时裸编号直接去掉', () => {
    const r = prep('见[1][2]结论', [])
    expect(r.text).not.toContain('[1]')
    expect(r.text).toBe('见结论')
  })

  it('裸域名包成尖括号自动链接，防 autolink 吞中文', () => {
    // escapeBareUrls 只处理前面是空白或（【「等边界的域名，紧贴中文的不动（原逻辑）
    const r = prep('见 www.mwr.gov.cn）、广西 slt.gxzf.gov.cn 官网')
    expect(r.text).toContain('<http://www.mwr.gov.cn>')
    expect(r.text).toContain('<http://slt.gxzf.gov.cn>')
  })

  it('标题补空格、•转列表符、并列加粗小标题去列表符', () => {
    const r = prep('###一、标题\n• 要点\n- **预报**：内容')
    expect(r.text).toContain('### 一、标题')
    expect(r.text).toContain('- 要点')
    expect(r.text).toContain('**预报**：内容')
    expect(r.text).not.toContain('- **预报**')
  })

  it('含全角括号的加粗预转 strong 标签（marked 与 react-markdown 都解析不了，补丁必须保留）', () => {
    const r = prep('**知识大模型（如大禹知水）**很关键')
    expect(r.text).toContain('<strong>知识大模型（如大禹知水）</strong>')
  })

  it('空格对齐伪表格补成标准 Markdown 表格', () => {
    const r = prep('站点    水位\n水库A   45.50\n水库B   46.20')
    expect(r.text).toContain('| 站点 | 水位 |')
    expect(r.text).toContain('| --- | --- |')
  })
})
