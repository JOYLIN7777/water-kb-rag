/**
 * 会话附件（图片）与历史消息的配对。
 *
 * 背景：附件表只按会话存，一条附件行只记了提问文本，没有消息 id。
 * 早期实现用 `attachments.filter(a => a.question === m.content)` 配对，
 * 而纯图提问落库的文本都是同一句引导语，于是每条纯图消息都把整个会话的图片全吃进来
 * ——只发了 4 张、刷新页面后显示 33 张。
 *
 * 现在改由「消息自带的图片文件名个数」决定这一轮吃几张，附件按时间顺序依次分配；
 * 再用提问文本分桶做一次校正，避免某一轮附件上传失败后整条会话错位。
 */

export interface AttachmentRow {
  /** 落库时的提问文本（已去掉图片占位符） */
  question?: string
  /** data URL */
  content: string
}

const SLOT = '\uE000'

/** 把带占位符的提问原文还原成纯文本，用于和附件行的 question 比对 */
export function plainQuestion(content: string): string {
  return (content || '').replace(/\uE000/g, '').trim()
}

/**
 * 生成分配器：对每条消息调用一次，传入该消息的提问原文与本轮图片张数，返回图片 data URL。
 * 内部持有游标，必须按历史消息的先后顺序调用。
 */
export function createAttachmentAllocator(rows: AttachmentRow[]) {
  const buckets = new Map<string, string[]>()
  for (const r of rows) {
    const key = (r.question || '').trim()
    const arr = buckets.get(key)
    if (arr) arr.push(r.content)
    else buckets.set(key, [r.content])
  }
  const cursor = new Map<string, number>()
  let fallbackAt = 0

  return function pick(messageText: string, need: number): string[] {
    if (need <= 0) return []
    // 先按提问文本精确命中（同一句话多轮时按出现顺序往后取）
    const key = plainQuestion(messageText)
    const bucket = buckets.get(key) || []
    const at = cursor.get(key) ?? 0
    const picked = bucket.slice(at, at + need)
    if (picked.length === need) {
      cursor.set(key, at + need)
      return picked
    }
    // 分桶没命中（纯图提问的文本是引导语、或该轮附件当时上传失败）：
    // 退回按全会话附件顺序取，仍能对上绝大多数情况
    const byOrder = rows.slice(fallbackAt, fallbackAt + need).map(r => r.content)
    fallbackAt += byOrder.length
    return byOrder
  }
}

/** 纯图提问的气泡文字应为空（只显示图片 chip），与输入框保持一致 */
export function bubbleTextFor(content: string, hasImages: boolean): string {
  if (!hasImages) return content || ''
  const text = plainQuestion(content)
  return !text || text === '请描述这张图片的内容' ? '' : (content || '')
}

export { SLOT as IMAGE_SLOT }
