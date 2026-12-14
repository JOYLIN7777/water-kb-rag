/** 问答会话状态：多会话消息隔离。 */
import { create } from 'zustand'
import { chatApi } from '@/api'
import { normalizeTs, shouldKeepCached, finishedAtFrom } from '@/lib/chatText'
import { createAttachmentAllocator, bubbleTextFor } from '@/lib/attachMatch'
import type { SessionItem, ChatMessage, UsageInfo } from '@/types'

export interface ChatMessageExt extends ChatMessage {
  nodeId?: string
  parentId?: string
  branch?: boolean
  branchSeal?: boolean
  /** 问答时间（毫秒时间戳）：后端 history 的 ts 字段，本地新发消息用 Date.now() */
  ts?: number
  /** 回答完成的时刻（毫秒时间戳）：与提问时刻 ts 区分 */
  finishedAt?: number
  usage?: UsageInfo
}

interface ChatState {
  sessions: SessionItem[]
  currentId: string
  messages: ChatMessageExt[]          // 当前会话消息（视图）
  bySession: Record<string, ChatMessageExt[]> // 多会话缓存
  busyIds: Set<string>
  /** 每个会话正在进行的流式请求；删除会话时必须先 abort，否则回调还在写已删除的会话 */
  aborters: Record<string, AbortController>
  setAborter: (id: string, ac: AbortController) => void
  removeAborter: (id: string) => void
  abortSession: (id: string) => void
  sending: boolean
  /** 切换会话加载历史中：避免空消息时闪欢迎页 */
  switching: boolean
  suggestions: string[]
  syncSessions: () => Promise<void>
  bootstrap: () => Promise<void>
  newSession: () => string
  switchSession: (id: string) => Promise<void>
  removeSession: (id: string) => Promise<void>
  touchSession: (id: string, title: string, fullQ: string) => void
  cacheMessages: (id: string, msgs: ChatMessageExt[]) => void
  loadSuggestions: (refresh?: boolean) => Promise<void>
  reset: () => void
}

export const useChatStore = create<ChatState>((set, get) => ({
  sessions: [],
  currentId: '',
  messages: [],
  bySession: {},
  busyIds: new Set(),
  aborters: {},
  setAborter: (id, ac) => set(s => ({ aborters: { ...s.aborters, [id]: ac } })),
  removeAborter: (id) => set(s => { const a = { ...s.aborters }; delete a[id]; return { aborters: a } }),
  abortSession: (id) => {
    const ac = get().aborters[id]
    if (ac) ac.abort()
    get().removeAborter(id)
  },
  sending: false,
  switching: false,
  suggestions: [],

  cacheMessages: (id, msgs) => {
    // 只更新内存：服务端是唯一持久化源，不再写 localStorage
    set(s => ({
      bySession: { ...s.bySession, [id]: msgs },
      messages: s.currentId === id ? [...msgs] : s.messages
    }))
  },

  /** 首屏：一次拉会话清单 + 各会话消息，服务端为唯一数据源 */
  /** 首屏：只拉会话清单，消息交给 switchSession 按需加载当前会话 */
  bootstrap: async () => {
    try {
      const list = await chatApi.bootstrap()
      if (Array.isArray(list)) set({ sessions: list })
    } catch { /* 保留当前内存态 */ }
  },

  syncSessions: async () => {
    try {
      const list = await chatApi.sessions()
      if (Array.isArray(list)) set({ sessions: list })
    } catch { /* 服务端不可用时保留当前视图，不再清空 */ }
  },

  newSession: () => {
    // 空会话只作为"当前编辑态"，不进历史列表、不落后端：提问后才生成会话
    const id = `session-${Date.now()}`
    set({ currentId: id, messages: [] })
    return id
  },

  switchSession: async (id: string) => {
    // 切换瞬间先用该会话的内存缓存顶上：绝不能留着上一个会话的消息，
    // 否则用户会看到"旧记录赖着不走、新记录迟迟不出来"。没缓存就先清空。
    const cachedNow = get().bySession[id] || []
    set({ currentId: id, messages: [...cachedNow], switching: true })
    try {
      const list = await chatApi.history(id)
      // 附件存服务端：一次拉取本会话全部图片，按问题文本匹配恢复（换设备也能看到）
      let attachments: Array<{ question?: string; content: string }> = []
      try {
        const { http } = await import('@/api/http')
        attachments = await http.get<Array<{ question?: string; content: string }>>(
          '/api/chat/attachments?sessionId=' + encodeURIComponent(id)) || []
      } catch { /* 附件接口异常不影响历史消息 */ }
      // 附件按「提问原文」分桶：以前直接 filter(question === content) 配图，
      // 而纯图提问落库的原文都是同一句引导语，结果每一轮都把整个会话的图片全吃进来
      // （只发了 4 张、刷新后变成 33 张）。配对规则抽到 lib/attachMatch（有单测）。
      const pickAttachments = createAttachmentAllocator(attachments)
      const msgs: ChatMessageExt[] = (list || []).map((m, i) => {
        const ts = normalizeTs(m.ts)
        const imageNames = m.role === 'assistant' ? undefined : (m.images?.length ? m.images : undefined)
        // 每条消息吃几张图由后端落库的文件名个数决定，不再靠文本猜
        const picked = imageNames ? pickAttachments(m.content || '', imageNames.length) : []
        const images = picked.length ? picked : undefined
        // 纯图提问时后端落库的提问原文是一串图片占位符（或旧数据的引导语），
        // 文字部分应为空：气泡里只显示图片 chip，与发送时的输入框一致。
        const content = bubbleTextFor(m.content || '', !!images?.length)
        return {
          role: m.role === 'assistant' ? 'assistant' : 'user',
          content, sources: m.sources,
          usage: m.usage || undefined,
          nodeId: m.id, parentId: m.parentId,
          ts,
          images, imageNames,
          // 回答完成时刻 = 开始时间 + 本次耗时：切会话/刷新后用它恢复卡片时间
          finishedAt: m.role === 'assistant' ? finishedAtFrom(ts, m.usage?.durationMs) : undefined,
          id: `${id}-${i}`
        }
      })
      // 切走再切回的保护：内存里若比服务端多消息，说明有尚未落库的流式回答
      // （提问+部分回答已在内存，服务端 done 前还没写库）。此时若用服务端旧历史覆盖，
      // 刚在回答的那轮就会消失。条数追平（回答完成已落库）后才允许服务端覆盖。
      const cached = get().bySession[id] || []
      // 异步返回时用户可能已切到别的会话：只写缓存，绝不覆盖当前视图
      // （否则快速 A→B 时，A 的慢响应会把 B 的历史顶掉，出现会话串台）
      const stale = get().currentId !== id
      if (stale || shouldKeepCached(cached.length, msgs.length)) {
        set(s => ({ bySession: { ...s.bySession, [id]: shouldKeepCached(cached.length, msgs.length) ? cached : msgs } }))
        if (!stale) set({ messages: [...cached] })
        return
      }
      set(s => ({ messages: msgs, bySession: { ...s.bySession, [id]: msgs } }))
    } catch { /* 服务端暂不可用，保留内存过渡态 */ }
    finally { if (get().currentId === id) set({ switching: false }) }
  },

  removeSession: async (id: string) => {
    let nextId = ''
    set(s => {
      const sessions = s.sessions.filter(x => x.id !== id)
      const wasCurrent = s.currentId === id
      nextId = wasCurrent ? (sessions[0]?.id || '') : s.currentId
      const bySession = { ...s.bySession }; delete bySession[id]
      // 删掉当前会话必须把视图切到新会话；之前写成 next === s.currentId，永远不成立
      return { sessions, currentId: nextId, messages: wasCurrent ? (bySession[nextId] || []) : s.messages, bySession }
    })
    try { await chatApi.clearSession(id) } catch { /* 服务端删除失败时下个账号同步会纠正 */ }
    // 消息区跟着跳过去：从服务端拉下一会话历史
    if (nextId) await get().switchSession(nextId)
    else set({ messages: [] })
  },

  touchSession: (id, title, _fullQ) => {
    set(s => {
      const exists = s.sessions.some(x => x.id === id)
      const sessions = exists
        ? s.sessions.map(x => x.id === id && !x.title ? { ...x, title, updatedAt: Date.now() } : x)
        : [{ id, title, updatedAt: Date.now() }, ...s.sessions]
      return { sessions }
    })
    void chatApi.createSession(id, title).catch(() => {})
  },

  loadSuggestions: async (refresh = false) => {
    // 推荐问题必须来自后端基于当前用户可见知识库生成；不再用硬编码假问题兜底，
    // 否则无文档用户也会看到假推荐。后端返回空就清空，界面据此不显示推荐区。
    try {
      const list = await chatApi.suggestions(refresh)
      set({ suggestions: Array.isArray(list) ? list.slice(0, 4) : [] })
    } catch {
      set({ suggestions: [] })   // 后端失败也不显示假推荐
    }
  },

  reset: () => {
    set({ sessions: [], currentId: '', messages: [], bySession: {}, busyIds: new Set(), aborters: {}, sending: false })
    // 一次性清理历史遗留的本地会话缓存：服务端已是唯一数据源，本地残留会造成"诈尸"/串号
    try {
      const keys = Object.keys(localStorage)
      keys.filter(k => /:sessions$/.test(k) || /:msgs:/.test(k)).forEach(k => localStorage.removeItem(k))
    } catch { /* 隐私模式 */ }
  }
}))
