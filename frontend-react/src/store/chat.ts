/** 问答会话状态：多会话消息隔离，对齐旧版 storeOf(id)/cacheMessages */
import { create } from 'zustand'
import { chatApi } from '@/api'
import { normalizeTs, shouldKeepCached, finishedAtFrom } from '@/lib/chatText'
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
  suggestionPoolIndex: number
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
  suggestionPoolIndex: 0,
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
    // 空会话只作为"当前编辑态"，不进历史列表、不落后端——与旧版一致：提问后才生成会话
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
      const msgs: ChatMessageExt[] = (list || []).map((m, i) => {
        const ts = normalizeTs(m.ts)
        return {
          role: m.role === 'assistant' ? 'assistant' : 'user',
          content: m.content || '', sources: m.sources,
          usage: m.usage || undefined,
          nodeId: m.id, parentId: m.parentId,
          ts,
          images: m.role === 'assistant' ? undefined : (() => {
            const matched = attachments.filter(a => a.question === (m.content || ''))
            return matched.length ? matched.map(a => a.content) : undefined
          })(),
          // 回答完成时刻 = 开始时间 + 本次耗时：切会话/刷新后用它恢复卡片时间
          finishedAt: m.role === 'assistant' ? finishedAtFrom(ts, m.usage?.durationMs) : undefined,
          id: `${id}-${i}`
        }
      })
      // 切走再切回的保护：内存里若比服务端多消息，说明有尚未落库的流式回答
      // （提问+部分回答已在内存，服务端 done 前还没写库）。此时若用服务端旧历史覆盖，
      // 刚在回答的那轮就会消失。条数追平（回答完成已落库）后才允许服务端覆盖。
      const cached = get().bySession[id] || []
      if (shouldKeepCached(cached.length, msgs.length)) {
        // 用内存流式态恢复视图：不恢复的话 messages 还停在切走前的那个会话，
        // 切回来就是空的/别人的记录——这正是"切走再切回看不到刚回答的内容"。
        set({ messages: [...cached] })
        return
      }
      set(s => ({ messages: msgs, bySession: { ...s.bySession, [id]: msgs } }))
    } catch { /* 服务端暂不可用，保留内存过渡态 */ }
    finally { set({ switching: false }) }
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
    // 本地兜底批次：换一批时先瞬时轮换，不等后端，避免首次建池时的卡顿感
    const pools = [
      ['云溪水库的汛限水位是多少？', '闸门开启有哪些操作原则？', '水库调度遵循哪些基本原则？', '数字孪生在水利中有哪些应用？'],
      ['大王滩水库的主要功能是什么？', '防洪限制水位如何动态调整？', '水库溢洪道有哪些调度规则？', '水质监测数据如何解读？'],
      ['洪水预报调度包含哪些关键环节？', '设备预警的触发条件是什么？', '水利工程除险加固有哪些要求？', '水土保持设计遵循哪些规范？'],
      ['知识库支持哪些文档格式？', '如何实现多轮追问与会话分支？', '引用片段如何定位到原文？', '系统支持图片问答吗？']
    ]
    const idx = refresh ? (get().suggestionPoolIndex + 1) % pools.length : get().suggestionPoolIndex
    if (refresh) {
      set({ suggestionPoolIndex: idx, suggestions: pools[idx] })  // 先本地瞬时切换
    }
    try {
      const list = await chatApi.suggestions(refresh)
      if (Array.isArray(list) && list.length) set({ suggestions: list.slice(0, 4) })
    } catch { /* 本地兜底已显示，后端失败不影响 */ }
  },

  reset: () => {
    set({ sessions: [], currentId: '', messages: [], bySession: {}, busyIds: new Set(), aborters: {}, sending: false })
    // 一次性清理旧版会话缓存：服务端已是唯一数据源，本地残留只会造成"诈尸"/串号
    try {
      const keys = Object.keys(localStorage)
      keys.filter(k => /:sessions$/.test(k) || /:msgs:/.test(k)).forEach(k => localStorage.removeItem(k))
    } catch { /* 隐私模式 */ }
  }
}))
