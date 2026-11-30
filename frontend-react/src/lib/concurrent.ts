/**
 * 限流并发执行：用于批量上传等 I/O 密集任务。
 * 串行耗时 = 所有任务之和；并发 limit 个后，耗时接近 总任务数/limit × 单个耗时。
 * 单项失败不影响其它任务，结果按原顺序返回。
 *
 * yieldEvery：每处理 N 个任务主动让出一次主线程（setTimeout 0），
 * 让浏览器有机会渲染进度、响应用户操作，避免超大批量（几万）时页面假死。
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
  onStart?: (index: number, total: number, item: T) => void,
  yieldEvery = 0
): Promise<Array<ItemResult<T, R>>> {
  const total = items.length
  const results: Array<ItemResult<T, R>> = new Array(total)
  let next = 0
  let sinceYield = 0
  const lanes = Math.max(1, Math.min(limit, total || 1))

  async function runLane(): Promise<void> {
    while (true) {
      const i = next++
      if (i >= total) return
      const item = items[i]
      // 大批量时定期让出主线程：否则几万个任务的同步循环会让页面假死
      if (yieldEvery > 0 && ++sinceYield >= yieldEvery) {
        sinceYield = 0
        await new Promise(r => setTimeout(r, 0))
      }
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
