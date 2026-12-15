import { describe, expect, it } from 'vitest'
import { fmtInt, fullTime, groupCites, usageTip } from './chatFormat'

describe('chatFormat 展示格式化', () => {
  it('fullTime 空值返回占位符，正常时间戳输出完整年月日时分秒', () => {
    expect(fullTime(undefined)).toBe('—')
    const ts = new Date(2026, 0, 2, 3, 4, 5).getTime()
    expect(fullTime(ts)).toBe('2026-01-02 03:04:05')
  })

  it('fmtInt 千分位格式化，空值按 0 处理', () => {
    expect(fmtInt(1234567)).toBe('1,234,567')
    expect(fmtInt(undefined)).toBe('0')
  })

  it('groupCites 按文件名分组并保留未知文档兜底', () => {
    const groups = groupCites([
      { fileName: 'a.pdf', chunkIndex: 0, preview: 'x' },
      { fileName: 'b.pdf', chunkIndex: 1 },
      { fileName: 'a.pdf', chunkIndex: 2 }
    ])
    expect(groups.map(g => g.name)).toEqual(['a.pdf', 'b.pdf'])
    expect(groups[0].segs).toHaveLength(2)
    expect(groupCites([{ chunkIndex: 0 }])[0].name).toBe('(未知文档)')
  })

  it('usageTip 汇总输入/输出/合计 token 与模型耗时', () => {
    const tip = usageTip({ promptTokens: 1000, completionTokens: 500, durationMs: 1500, model: 'qwen' })
    expect(tip).toContain('输入 1,000 tokens')
    expect(tip).toContain('输出 500 tokens')
    expect(tip).toContain('合计 1,500 tokens')
    expect(tip).toContain('模型 qwen')
    expect(tip).toContain('耗时 1.50 秒')
  })
})
