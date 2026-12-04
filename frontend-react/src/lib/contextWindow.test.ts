import { describe, expect, it } from 'vitest'
import { CONTEXT_WINDOW_OPTIONS, formatWindow } from './contextWindow'

describe('formatWindow', () => {
  it('千位以下按 K 显示', () => {
    expect(formatWindow(32000)).toBe('32K')
    expect(formatWindow(128000)).toBe('128K')
    expect(formatWindow(960000)).toBe('960K')
  })

  it('百万以上按 M 显示', () => {
    expect(formatWindow(1000000)).toBe('1M')
    expect(formatWindow(1500000)).toBe('1.5M')
  })

  it('四舍五入到整数 K', () => {
    expect(formatWindow(1500)).toBe('2K')
  })
})

describe('CONTEXT_WINDOW_OPTIONS', () => {
  it('档位升序且包含标准 128K', () => {
    const list = [...CONTEXT_WINDOW_OPTIONS]
    expect(list).toEqual([...list].sort((a, b) => a - b))
    expect(list).toContain(128000)
  })
})
