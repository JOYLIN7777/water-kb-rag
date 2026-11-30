/**
 * 限流并发执行：用于批量上传等 I/O 密集任务。
 * 串行耗时 = 所有任务之和；并发 limit 个后，耗时接近 总任务数/limit × 单个耗时。
 * 单项失败不影响其它任务，结果按原顺序返回。
 */

export interface ItemResult<T, R> {
  index: number
  item: T
  ok: boolean
  value?: R
  error?: unknown
}

/**
 * 以最多 limit 个并发执行 worker，全部完成后按输入顺序返回结果。
 * @param onStart 任务开始时的回调（第几个、共几个、任务项），用于实时进度提示
 */
export async function mapWithConcurrency<T, R>(
  items: T[],
  limit: number,
  worker: (item: T, index: number) => Promise<R>,
  onStart?: (index: number, total: number, item: T) => void
): Promise<Array<ItemResult<T, R>>> {
  const total = items.length
  const results: Array<ItemResult<T, R>> = new Array(total)
  let next = 0
  const lanes = Math.max(1, Math.min(limit, total || 1))

  async function runLane(): Promise<void> {
    while (true) {
      const i = next++
      if (i >= total) return
      const item = items[i]
      onStart?.(i, total, item)
      try {
        const value = await worker(item, i)
        results[i] = { index: i, item, ok: true, value }
      } catch (error) {
        results[i] = { index: i, item, ok: false, error }
      }
    }
  }

  await Promise.all(Array.from({ length: lanes }, () => runLane()))
  return results
}
