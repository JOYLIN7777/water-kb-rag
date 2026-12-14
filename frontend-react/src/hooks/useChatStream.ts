/**
 * 问答流式发送 hook：承载发送、断线重试、排队、错误处理全流程。
 * UI 副作用（清空输入、滚动、重渲染）通过 options 回调交还组件，hook 只管数据流。
 * 所有 state 读取均走 useChatStore.getState()，避免 setTimeout/排队闭包拿到旧快照。
 */
import { useRef, useState } from 'react'
import { message } from 'antd'
import { streamChat } from '@/api'
import { http } from '@/api/http'
import { AppError } from '@/types'
import { scope } from '@/api/auth'
import { useChatStore, type ChatMessageExt } from '@/store/chat'
import { stripFollowUpBlock } from '@/lib/chatText'

export interface QueuedQuestion {
  text: string
  sid: string
  /** 排队时附带的图片 data URL 与文件名（纯文字排队时为空） */
  images?: string[]
  imageNames?: string[]
}

export interface UseChatStreamOptions {
  /** 本次回答选用的模型 id，null 表示服务端默认 */
  modelId: number | null
  /** 发送前由组件清空输入框、重置高度 */
  onBeforeSend: () => void
  /** 流式增量/完成时触发组件重渲染 */
  onUpdate: () => void
  /** 滚动到底部；force=true 时忽略用户上滚状态 */
  onScroll: (force?: boolean) => void
  /** 新提问发出时由组件解除"用户上滚锁定" */
  onResetScrollLock: () => void
  /** 本轮通过 save_memory 工具写入了记忆：组件据此刷新记忆列表 */
  onMemorySaved?: () => void
  /** 上下文压缩状态变化：text 为空表示隐藏；done=true 表示压缩已完成 */
  onCompacting?: (state: { text: string; detail?: string; done?: boolean }) => void
}

const MAX_RETRY = 3

export function useChatStream(opts: UseChatStreamOptions) {
  const { modelId, onBeforeSend, onUpdate, onScroll, onResetScrollLock, onMemorySaved, onCompacting } = opts
  const [error, setError] = useState('')
  const [queuedList, setQueuedList] = useState<QueuedQuestion[]>([])
  const queuedRef = useRef<QueuedQuestion[]>([])
  const lastSendRef = useRef<{ q: string; owner: string; at: number } | null>(null)
  const rafRef = useRef<number | null>(null)
  const compactTimerRef = useRef<number | null>(null)

  /** 流式刷新：每帧最多重渲染一次，既保持逐字效果又不让高频 token 打爆 React */
  function scheduleUpdate() {
    if (rafRef.current != null) return
    rafRef.current = requestAnimationFrame(() => {
      rafRef.current = null
      onUpdate()
      onScroll()
    })
  }

  function setBusy(id: string, busy: boolean) {
    const s = useChatStore.getState()
    const ids = new Set(s.busyIds)
    if (busy) ids.add(id); else ids.delete(id)
    useChatStore.setState({ busyIds: ids, sending: ids.has(s.currentId) })
  }

  function enqueue(text: string, images?: string[], imageNames?: string[]) {
    queuedRef.current = [...queuedRef.current, {
      text, sid: useChatStore.getState().currentId, images, imageNames
    }]
    setQueuedList([...queuedRef.current])
  }

  function dequeueAt(idx: number) {
    queuedRef.current = queuedRef.current.filter((_, i) => i !== idx)
    setQueuedList([...queuedRef.current])
  }

  function queuedCount() {
    return queuedRef.current.length
  }

  async function send(text?: string, images?: string[], imageNames?: string[]) {
    // 只附图不写字也允许发送：补一句默认引导语给模型，但聊天框显示保持空（只显示图片 chip），
    // 避免输入框没写字、聊天框却冒出"请描述这张图片的内容"造成不一致。
    const hasImages = !!images?.length
    // 图片位置占位符 \uE000 只用于聊天框显示（在文字原位置插回图片 chip），
    // 发给模型/检索的 question 必须去掉，否则污染检索词和提示词。
    const displayQuery = (text ?? '').trim()
    const cleanQuery = displayQuery.replace(/\uE000/g, '')
    const query = cleanQuery || (hasImages ? '请描述这张图片的内容' : '')
    const state = useChatStore.getState()
    const ownerId = state.currentId || state.newSession()
    if (!query || useChatStore.getState().busyIds.has(ownerId)) return
    // 后端 @Size(max=2000)：前端提前拦，避免发一半才报 400
    if (query.length > 2000) { message.warning('问题长度不能超过 2000 字'); return }
    const now = Date.now()
    if (lastSendRef.current && lastSendRef.current.q === query && lastSendRef.current.owner === ownerId && now - lastSendRef.current.at < 1500) return
    lastSendRef.current = { q: query, owner: ownerId, at: now }
    // 新一轮开始：清掉上一轮"已压缩"提示的延迟清空定时器
    if (compactTimerRef.current != null) {
      window.clearTimeout(compactTimerRef.current)
      compactTimerRef.current = null
    }
    onBeforeSend()
    setError('')
    try { localStorage.removeItem(`draft:${scope()}:${ownerId}`) } catch { /* 隐私模式 */ }

    const chat = useChatStore.getState()
    const title = cleanQuery || (hasImages ? '图片提问' : '新会话')
    chat.touchSession(ownerId, title.length > 18 ? title.slice(0, 18) + '…' : title, cleanQuery || query)
    const ac = new AbortController()
    chat.setAborter(ownerId, ac)
    setBusy(ownerId, true)

    // 必须读 store 最新值：排队问题由 setTimeout 闭包触发，闭包的 bySession 是旧快照，
    // 用它拼 next 会把已完成的上一轮问答覆盖掉（"推荐问题回答消失，刷新才回来"）
    const latest = useChatStore.getState()
    const store = latest.bySession[ownerId] || latest.messages
    const at = Date.now()
    // 消息显示用 displayQuery（纯图时为空，只显示图片 chip）；发给模型仍用 query
    const um: ChatMessageExt = { role: 'user', content: displayQuery, sources: [], ts: at, images, imageNames }
    // 图片存服务端。question 存"去掉图片占位符的提问原文"：与后端落库的提问原文
    // 去掉占位符后完全一致，刷新后据此把附件对回原来那一轮（表字段是 VARCHAR(2000)，截一下）。
    if (images?.length) {
      void http.post('/api/chat/attachments', {
        sessionId: ownerId, question: (cleanQuery || query).slice(0, 1900), images
      }).catch(() => {
        // 上传失败不能静默：图片只在本次内存里，刷新就没了，必须让用户知道
        message.warning('本轮图片未能保存到服务端，刷新后可能看不到这几张图')
      })
    }
    const ai: ChatMessageExt = { role: 'assistant', content: '', sources: [], streaming: true, ts: at }
    const next = [...store, um, ai]
    chat.cacheMessages(ownerId, next)
    if (useChatStore.getState().currentId === ownerId) {
      onResetScrollLock()
      onUpdate()
      onScroll(true)
    }

    let finished = false
    try {
      // 网络中断后自动重试：后端每次从 question 重新生成，重试时清掉已收内容重来
      for (let attempt = 0; attempt <= MAX_RETRY && !finished; attempt++) {
        if (attempt > 0) {
          if (ac.signal.aborted) break
          ai.content = ''
          setError(`连接中断，正在重连（${attempt}/${MAX_RETRY}）…`)
          // 等网络恢复再重连，最多等 15 秒
          for (let w = 0; w < 30 && !navigator.onLine && !ac.signal.aborted; w++) {
            await new Promise(r => setTimeout(r, 500))
          }
          await new Promise(r => setTimeout(r, 800))
        }
        let broken = false
        try {
          const streamCompleted = await streamChat(ownerId, query, (ev, data) => {
            if (useChatStore.getState().currentId === ownerId) scheduleUpdate()
            // 压缩提示：服务端在真正压缩前先发，用户知道这几秒在干什么
            if (ev === 'compacting') {
              let msg = '正在压缩历史上下文…'
              try { msg = (JSON.parse(data) as { message?: string }).message || msg } catch { /* 兼容纯文本 */ }
              onCompacting?.({ text: msg, detail: '对话较长，正在整理早期对话以便模型继续理解', done: false })
            }
            if (ev === 'sources') { try { ai.sources = JSON.parse(data) } catch { /* 忽略 */ } }
            else if (ev === 'error') { ai.content = data; ai.sources = []; setError(data) }
            else if (ev === 'message') ai.content += data
            else if (ev === 'done') {
              finished = true
              // 回答卡片时间用「回答完成」时刻，不是提问发出时刻
              ai.finishedAt = Date.now()
              if (data.startsWith('{')) {
                try {
                  const d = JSON.parse(data) as {
                    degraded?: boolean
                    error?: boolean
                    durationMs?: number
                    usage?: Record<string, unknown>
                    nodes?: { questionId: string; answerId: string }
                    suggestions?: string[]
                    /** 本轮 save_memory 工具写入成功的提示文案 */
                    memorySaved?: string
                    /** 本轮压缩的历史条数（>0 表示发生了压缩） */
                    contextCompressed?: number
                    /** true 表示只做了本地折叠、未调用大模型 */
                    contextCompressedLocal?: boolean
                    /** 引用归因结果：只含回答真正用到的片段 */
                    sources?: Array<{ fileName: string; chunkIndex: string; preview: string }>
                  }
                  // 模型异常/降级时没有真实回答，前置发出的引用片段不算数，清掉避免误导。
                  // 另加兜底：吞掉异常文案的分支可能没带 degraded 标志，按内容识别。
                  if (d?.degraded || d?.error || ai.content.includes('【模型异常】')) ai.sources = []
                  // 后端回传了归因结果就以它为准，覆盖前置 sources，只展示真正被用到的片段
                  else if (Array.isArray(d?.sources)) ai.sources = d.sources as unknown as typeof ai.sources
                  if (d?.usage) ai.usage = { durationMs: d.durationMs || 0, ...d.usage }
                  // 记忆写入成功：通知组件刷新列表并给用户一个明确反馈
                  if (d?.memorySaved) {
                    message.success(d.memorySaved)
                    onMemorySaved?.()
                  }
                  // 压缩完成：把"正在压缩"提示更新为完成文案
                  if (d?.contextCompressed && d.contextCompressed > 0) {
                    onCompacting?.({
                      text: `已压缩 ${d.contextCompressed} 条历史对话`,
                      detail: d.contextCompressedLocal ? '已整理为简要记录' : '已生成智能摘要，历史记录完整保留',
                      done: true
                    })
                  }
                  // 推荐追问：用模型专用标记块的内容，剥掉正文里的标记文字避免显示原文标记
                  if (Array.isArray(d?.suggestions) && d.suggestions.length) {
                    ai.suggestions = d.suggestions
                    ai.content = stripFollowUpBlock(ai.content)
                  }
                  if (d?.nodes && next.length >= 2) {
                    next[next.length - 2].nodeId = d.nodes.questionId
                    next[next.length - 1].nodeId = d.nodes.answerId
                    next[next.length - 1].parentId = d.nodes.questionId
                  }
                } catch { /* 兼容旧格式 */ }
              }
            }
          }, ac.signal, modelId, images, imageNames, displayQuery)
          // 流正常结束但没收到 done 事件 = 服务端提前断流（代理超时等），
          // 流被静默截断时不能当成功处理：用户会看到残缺回答却无任何提示。
          if (!streamCompleted && !finished && ai.content.length > 0) {
            setError('回答可能不完整（连接提前结束），请检查后重试')
          }
          if (useChatStore.getState().currentId === ownerId) { onUpdate(); onScroll() }
        } catch (err) {
          // 客户端错误（4xx）不重试：重试也只会重复失败
          const client = err instanceof AppError && err.status != null && err.status >= 400 && err.status < 500
          if (client) throw err
          // 关键：已收到过回答内容就不再重连——后端会从 question 重新生成，
          // 重试=重复调用大模型=重复计费，且会清空用户已看到的回答。
          if (ai.content.length > 0) {
            setError('连接中断，回答可能不完整（已停止重试以避免重复计费）')
            break
          }
          // 网络层中断进入下一次重试；用户主动停止则跳出
          if (ac.signal.aborted || attempt >= MAX_RETRY) throw err
          broken = true
        }
        if (!broken) break
      }
      if (!finished && !ai.content) setError('')
    } catch (e: unknown) {
      const aborted = ac.signal.aborted
      if (!finished && !aborted && !ai.content) {
        const client = e instanceof AppError && e.status != null && e.status >= 400 && e.status < 500
        if (client) {
          // 客户端错误：显示服务端原始提示（如"问题长度不能超过 2000 字"）
          ai.content = '（' + (e as Error).message + '）'
          setError((e as Error).message)
        } else {
          ai.content = '（回答生成失败，请稍后重试）'
          setError('连接中断，请检查网络后重试')
        }
      } else if (aborted) {
        // 用户主动停止：空回答要给出明确提示，不能留一张空白卡片
        if (!ai.content.trim()) {
          ai.content = '（已停止生成，本次没有收到回答内容）'
        } else {
          ai.content += '\n\n_（已停止生成，以上为已收到的部分）_'
        }
        message.info('已停止生成')
      }
    } finally {
      if (rafRef.current != null) { cancelAnimationFrame(rafRef.current); rafRef.current = null }
      chat.removeAborter(ownerId)
      setBusy(ownerId, false)
      ai.streaming = false
      chat.cacheMessages(ownerId, next)
      if (useChatStore.getState().currentId === ownerId) onUpdate()
      // 压缩提示延迟收起：done 里刚更新的"已压缩 N 条"文案要让用户看清，
      // 立刻清空会一闪而过。没有压缩时这句是空串，调用空操作，无副作用。
      // 记下 timer，新一轮开始时清掉，避免上一轮的延迟清空把新一轮提示误删。
      if (compactTimerRef.current != null) window.clearTimeout(compactTimerRef.current)
      compactTimerRef.current = window.setTimeout(() => {
        onCompacting?.({ text: '' })
        compactTimerRef.current = null
      }, 2500)
      // 只消费「本会话」的队首，不能取全局队首：否则会话A回答完会误发会话B排队的问题。
      // 排队问题本就记了 sid，回答结束后切回它所属的会话再发送。
      const qi = queuedRef.current.findIndex(q => q.sid === ownerId)
      if (qi >= 0) {
        const queued = queuedRef.current[qi]
        queuedRef.current = queuedRef.current.filter((_, i) => i !== qi)
        setQueuedList([...queuedRef.current])
        setTimeout(async () => {
          if (queued.sid && useChatStore.getState().currentId !== queued.sid) {
            await useChatStore.getState().switchSession(queued.sid)
          }
          await send(queued.text, queued.images, queued.imageNames)
        }, 200)
      }
    }
  }

  return { send, enqueue, dequeueAt, queuedCount, queuedList, error, setError }
}
