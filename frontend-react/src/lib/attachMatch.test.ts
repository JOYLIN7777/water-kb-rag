import { describe, it, expect } from 'vitest'
import { createAttachmentAllocator, bubbleTextFor, plainQuestion } from './attachMatch'

const img = (n: string) => 'data:image/jpeg;base64,' + n
const rows = (list: Array<[string, number]>): Array<{ question: string; content: string }> => {
  const out: Array<{ question: string; content: string }> = []
  for (const [q, n] of list) for (let i = 0; i < n; i++) out.push({ question: q, content: img(q + i) })
  return out
}

describe('附件与消息配对', () => {
  it('纯图多轮：每轮只吃自己那几张，不会把整个会话的图都塞进来', () => {
    // 两轮纯图提问，落库文本都是同一句引导语；共 4 + 2 张
    const all = rows([['请描述这张图片的内容', 4], ['请描述这张图片的内容', 2]])
    const pick = createAttachmentAllocator(all)
    expect(pick('请描述这张图片的内容', 4)).toHaveLength(4)
    expect(pick('请描述这张图片的内容', 2)).toHaveLength(2)
  })

  it('带文字的多轮：按提问原文精确命中各自的附件', () => {
    const all = rows([['第一轮问题', 2], ['第二轮问题', 3]])
    const pick = createAttachmentAllocator(all)
    expect(pick('第一轮问题', 2)).toEqual([img('第一轮问题0'), img('第一轮问题1')])
    expect(pick('第二轮问题', 3)).toEqual([
      img('第二轮问题0'), img('第二轮问题1'), img('第二轮问题2')
    ])
  })

  it('提问原文带图片占位符时也能和附件行对上', () => {
    const all = rows([['看图说话', 1]])
    const pick = createAttachmentAllocator(all)
    expect(pick('看\uE000图\uE000说话', 1)).toEqual([img('看图说话0')])
  })

  it('附件行缺失（上传失败）时退回顺序取，不会整轮空掉', () => {
    const all = rows([['A', 1], ['B', 1]])
    const pick = createAttachmentAllocator(all)
    expect(pick('A', 1)).toEqual([img('A0')])
    // C 那轮的附件没上传成功，按顺序兜底拿到 B 的图，但不会引发后续整体错位
    expect(pick('C', 1)).toHaveLength(1)
  })

  it('没有图片消息不消耗附件', () => {
    const all = rows([['A', 2]])
    const pick = createAttachmentAllocator(all)
    expect(pick('纯文字问题', 0)).toEqual([])
    expect(pick('A', 2)).toHaveLength(2)
  })
})

describe('纯图提问的气泡文字', () => {
  it('只剩占位符时文字为空', () => {
    expect(bubbleTextFor('\uE000\uE000', true)).toBe('')
  })
  it('旧数据的引导语也显示为空', () => {
    expect(bubbleTextFor('请描述这张图片的内容', true)).toBe('')
  })
  it('有真实文字时保留原文', () => {
    expect(bubbleTextFor('帮我看看\uE000这两张', true)).toBe('帮我看看\uE000这两张')
  })
  it('没图片时原样返回', () => {
    expect(bubbleTextFor('普通问题', false)).toBe('普通问题')
  })
})

describe('plainQuestion', () => {
  it('去掉占位符并修剪空白', () => {
    expect(plainQuestion('  \uE000你好\uE000 ')).toBe('你好')
  })
})
