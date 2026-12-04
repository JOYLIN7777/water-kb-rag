import { describe, expect, it } from 'vitest'
import { fmtTime } from './time'

const MINUTE = 60_000
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

describe('fmtTime', () => {
  it('空值与非法值返回空串', () => {
    expect(fmtTime()).toBe('')
    expect(fmtTime(0)).toBe('')
    expect(fmtTime(NaN)).toBe('')
  })

  it('一分钟内显示刚刚', () => {
    expect(fmtTime(Date.now() - 30_000)).toBe('刚刚')
  })

  it('分钟级显示 N分钟前', () => {
    expect(fmtTime(Date.now() - 5 * MINUTE)).toBe('5分钟前')
  })

  it('小时级显示 N小时前', () => {
    expect(fmtTime(Date.now() - 3 * HOUR)).toBe('3小时前')
  })

  it('天级显示 N天前', () => {
    expect(fmtTime(Date.now() - 5 * DAY)).toBe('5天前')
  })

  it('未来时间按刚刚处理', () => {
    expect(fmtTime(Date.now() + 10 * MINUTE)).toBe('刚刚')
  })
})
