import { describe, expect, it } from 'vitest'
import { mapWithConcurrency } from './concurrent'

describe('mapWithConcurrency', () => {
  it('按输入顺序返回结果', async () => {
    const out = await mapWithConcurrency([1, 2, 3], 2, async n => n * 2)
    expect(out.map(r => r.value)).toEqual([2, 4, 6])
    expect(out.map(r => r.index)).toEqual([0, 1, 2])
    expect(out.every(r => r.ok)).toBe(true)
  })

  it('单项失败不影响其它任务，失败项带 error', async () => {
    const out = await mapWithConcurrency([1, 2, 3], 2, async n => {
      if (n === 2) throw new Error('boom')
      return n
    })
    expect(out[0].ok).toBe(true)
    expect(out[1].ok).toBe(false)
    expect((out[1].error as Error).message).toBe('boom')
    expect(out[2].ok).toBe(true)
  })

  it('并发数不超过 limit', async () => {
    let running = 0
    let peak = 0
    const worker = async (n: number) => {
      running++
      peak = Math.max(peak, running)
      await new Promise(r => setTimeout(r, 5))
      running--
      return n
    }
    await mapWithConcurrency([1, 2, 3, 4, 5, 6], 2, worker)
    expect(peak).toBeLessThanOrEqual(2)
  })

  it('onStart 对每个任务各回调一次', async () => {
    const seen: number[] = []
    await mapWithConcurrency([1, 2, 3], 2, async n => n, i => seen.push(i))
    expect(seen.sort()).toEqual([0, 1, 2])
  })

  it('空数组直接返回空结果', async () => {
    const out = await mapWithConcurrency([], 3, async () => 1)
    expect(out).toEqual([])
  })

  it('yieldEvery 不影响结果顺序', async () => {
    const out = await mapWithConcurrency([1, 2, 3, 4], 2, async n => n, undefined, 1)
    expect(out.map(r => r.value)).toEqual([1, 2, 3, 4])
  })
})
