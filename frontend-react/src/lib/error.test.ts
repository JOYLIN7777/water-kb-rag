import { describe, expect, it } from 'vitest'
import { errMsg } from './error'

describe('errMsg', () => {
  it('取 Error 实例的 message', () => {
    expect(errMsg(new Error('网络异常'))).toBe('网络异常')
  })

  it('取普通对象的 message 字段', () => {
    expect(errMsg({ message: '接口超时' })).toBe('接口超时')
  })

  it('字符串原样返回', () => {
    expect(errMsg('非法参数')).toBe('非法参数')
  })

  it('无法识别时回落到默认文案', () => {
    expect(errMsg(null, '操作失败')).toBe('操作失败')
    expect(errMsg(undefined, '操作失败')).toBe('操作失败')
    expect(errMsg(42, '操作失败')).toBe('操作失败')
  })

  it('message 为空串时使用默认文案', () => {
    expect(errMsg(new Error(''), '操作失败')).toBe('操作失败')
  })
})
