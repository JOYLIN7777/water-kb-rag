import { describe, expect, it } from 'vitest'
import { formatJson, isFlat, reindent, renderCodeBlock } from './markdown'

describe('markdown 代码块工具', () => {
  it('formatJson 将压缩 JSON 格式化为 2 空格缩进', () => {
    expect(formatJson('{"a":1,"b":[2,3]}')).toBe('{\n  "a": 1,\n  "b": [\n    2,\n    3\n  ]\n}')
  })

  it('formatJson 自动修复尾逗号', () => {
    expect(formatJson('{"a":1,}')).toBe('{\n  "a": 1\n}')
  })

  it('formatJson 解析失败时原样返回', () => {
    expect(formatJson('not json')).toBe('not json')
  })

  it('isFlat 仅在多行且全部无前导空白时返回 true', () => {
    expect(isFlat('a\nb')).toBe(true)
    expect(isFlat('a\n  b')).toBe(false)
    expect(isFlat('a')).toBe(false)
  })

  it('reindent 按括号层级重排缩进并保留空行', () => {
    const out = reindent('function f() {\nif (x) {\nreturn 1\n}\n\nreturn 0\n}')
    expect(out).toBe('function f() {\n  if (x) {\n    return 1\n  }\n\n  return 0\n}')
  })

  it('renderCodeBlock 转义 HTML 并带语言标签与行号', () => {
    const html = renderCodeBlock('html', '<div>&</div>')
    expect(html).toContain('html')
    expect(html).toContain('&lt;div&gt;&amp;&lt;/div&gt;')
    expect(html).toContain('>1</span>')
  })
})
