import { afterEach, describe, expect, it, vi } from 'vitest'
import { safeGet, safeRemove, safeSet } from './storage'

function stubStorage(impl: Partial<Storage>) {
  vi.stubGlobal('localStorage', impl)
}

describe('storage', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('正常读写与删除', () => {
    const store = new Map<string, string>()
    stubStorage({
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => void store.set(k, v),
      removeItem: (k: string) => void store.delete(k),
    })

    safeSet('token', 'abc')
    expect(safeGet('token')).toBe('abc')
    safeRemove('token')
    expect(safeGet('token')).toBeNull()
  })

  it('存储抛异常时静默降级，不影响主流程', () => {
    stubStorage({
      getItem: () => { throw new Error('denied') },
      setItem: () => { throw new Error('denied') },
      removeItem: () => { throw new Error('denied') },
    })

    expect(() => safeSet('k', 'v')).not.toThrow()
    expect(safeGet('k')).toBeNull()
    expect(() => safeRemove('k')).not.toThrow()
  })

  it('localStorage 完全不可用时读取返回 null', () => {
    vi.stubGlobal('localStorage', undefined)
    expect(safeGet('anything')).toBeNull()
  })
})
