/** 问答页：流式输出、引用卡片、分支、草稿隔离。 */
import { safeGet } from '@/lib/storage'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useEditor, EditorContent } from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import Placeholder from '@tiptap/extension-placeholder'
import { ImageChip } from '@/components/ImageChipNode'
import { message } from 'antd'
import UploadPicker from '@/components/UploadPicker'
import { useSearchParams } from 'react-router-dom'
import { useChatStore } from '@/store/chat'
import { useAuthStore } from '@/store/auth'
import { http } from '@/api/http'
import { scope } from '@/api/auth'
import { uploadDocument, chatApi, memoryApi, type UserMemory } from '@/api'
import { useChatStream } from '@/hooks/useChatStream'
import { queuedForSession } from '@/lib/chatText'
import { mapWithConcurrency } from '@/lib/concurrent'
import AdminEntry from '@/components/AdminEntry'
import '@/styles/chat.css'
import { errMsg } from '@/lib/error'
import type { CiteSource } from '@/types'
import type { ChatMessageExt } from '@/store/chat'
import MessageList, { type CompactingState } from './chat/MessageList'
import ModelPicker from './chat/ModelPicker'
import CiteModal from './chat/CiteModal'
import ChunkDetailModal, { type ChunkDetail } from './chat/ChunkDetailModal'
import MemoryModal from './chat/MemoryModal'
import ImageLightbox from './chat/ImageLightbox'
import AskJump from './chat/AskJump'
import type { AttachImage } from './chat/types'

/** 单轮最多附带图片数：16 张。图片按 token 计费，无上限会撑爆上下文/产生高额费用 */
const MAX_IMAGES = 16

export default function IndexPage() {
  const chat = useChatStore()
  const auth = useAuthStore()
  const [params] = useSearchParams()
  const scrollRef = useRef<HTMLDivElement>(null)
  const [q, setQ] = useState('')
  const [uploadMsg, setUploadMsg] = useState<{ type: string; text: string } | null>(null)
  const [, setUploading] = useState(false)
  const [pickerOpen, setPickerOpen] = useState(false)
  const [pickerFiles, setPickerFiles] = useState<File[]>([])
  const [supportedExts, setSupportedExts] = useState<string[]>([])
  const [chunkDetail, setChunkDetail] = useState<ChunkDetail | null>(null)
  /** 点「N 文档 / M 片段」打开引用弹框，存该回答的全部引用 */
  const [citeModal, setCiteModal] = useState<CiteSource[] | null>(null)
  /** 多个可用 CHAT 模型时可按次选择（类似 WorkBuddy），选择保存在本机 */
  const [chatModels, setChatModels] = useState<Array<{ id: number; name: string; model: string; active?: boolean; contextWindow?: number; contextWindows?: string }>>([])
  const [modelId, setModelId] = useState<number | null>(() => {
    const v = Number(safeGet('wrk_chat_model'))
    return Number.isFinite(v) && v > 0 ? v : null
  })

  /** 点引用片段：按文件名+序号取该段原文，弹框展示完整内容 */
  async function showChunkDetail(fileName: string, index: number) {
    setChunkDetail({ fileName, index, content: '正在读取原文…' })
    try {
      const j = await http.get<{ chunks?: Array<{ chunkIndex: number; content: string }> }>(
        '/api/docs/chunks?fileName=' + encodeURIComponent(fileName))
      const c = (j?.chunks || []).find(x => Number(x.chunkIndex) === Number(index))
      setChunkDetail({ fileName, index, content: c?.content || '未找到该片段的原文' })
    } catch (e: unknown) {
      setChunkDetail({ fileName, index, content: '读取失败：' + (errMsg(e) || '') })
    }
  }
  const fileInput = useRef<HTMLInputElement>(null)
  // 图片列表由 TipTap 文档树管理（currentImageUrls 读取），不再用独立 state
  // 已用图片名集合（ref）：同步维护，避免连续快速选图时序号重复
  const usedImageNames = useRef<Set<string>>(new Set())
  // 我的记忆：问答中让助手记住的要求，可查看/删除
  const [memories, setMemories] = useState<UserMemory[]>([])
  const [memoryOpen, setMemoryOpen] = useState(false)
  const [memoryError, setMemoryError] = useState('')
  // 按模型缓存的窗口偏好：key 为模型 id（'active' 表示当前激活模型）
  const [myCtxByModel, setMyCtxByModel] = useState<
    Record<string, { contextWindow: number; contextWindows: number[] }>
  >({})
  /** 当前模型下该用户的窗口偏好；未拉取到则为 null，由模型默认值兜底 */
  const myCtx = myCtxByModel[modelId ? String(modelId) : 'active'] ?? null
  /** 拉取指定模型的窗口偏好并缓存；切换模型或首次悬停时调用 */
  const loadWindowPref = useCallback((id?: number | null) => {
    const key = id ? String(id) : 'active'
    void chatApi.myContextWindow(id)
      .then(v => setMyCtxByModel(prev => ({
        ...prev,
        [key]: { contextWindow: v.contextWindow, contextWindows: v.contextWindows },
      })))
      .catch(() => { /* 取不到就用模型默认值，不影响问答 */ })
  }, [])
  // 切换模型后重新拉该模型自己的偏好（不同模型互不影响）
  useEffect(() => { loadWindowPref(modelId) }, [modelId, loadWindowPref])
  const [lightbox, setLightbox] = useState<{ list: string[]; index: number } | null>(null)
  const [retriedIds, setRetriedIds] = useState<Set<string>>(new Set())
  // 侧栏当前提问下标：默认最后一条；点击某条后切到那条；hover 展开时滚到它
  const [jumpActive, setJumpActive] = useState(-1)
  // 侧栏窗口起点：只有当前项碰到窗口边缘才跳，平时固定不动（当前条在窗口内自由移动）
  const [jumpWindowStart, setJumpWindowStart] = useState(0)
  const jumpListRef = useRef<HTMLDivElement>(null)
  const jumpClickLock = useRef(false)  // 点击跳转后短暂锁定，避免滚动重算覆盖高亮
  // 代码主动滚动标记：只在 scrollBottom 等程序滚动时置位，scroll 事件消费一次即清。
  // 不能用 wheel/touch 标记「用户在滚」+160ms 超时：惯性滚动/拖拽滚动条/键盘翻页
  // 都不发 wheel 或超时后失效，导致横条不跟随——改为默认跟随、只排除代码滚动。
  const programmaticScroll = useRef(false)
  const jumpHovered = useRef(false)  // 侧栏是否展开（展开时主区滚动要同步列表scrollTop）

  const inputRef = useRef<HTMLDivElement>(null)
  // 图片悬浮预览浮层（挂 body，避免被输入框 overflow 裁剪）
  const previewPop = useRef<HTMLDivElement | null>(null)
  const previewHideTimer = useRef<number | null>(null)

  // TipTap 编辑器：行内图片 chip 由文档树管理，光标/退格/Ctrl+Z 全部原生正确
  const editorRef = useRef<ReturnType<typeof useEditor>>(null)
  const editor = useEditor({
    extensions: [
      // 聊天输入框只要纯文字：关掉所有块级与行内格式，
      // 否则从网页粘贴过来会带粗体/斜体/代码样式，界面看着有格式、发出去却是纯文本。
      StarterKit.configure({
        heading: false, bulletList: false, orderedList: false, blockquote: false,
        codeBlock: false, horizontalRule: false,
        bold: false, italic: false, strike: false, code: false
      }),
      Placeholder.configure({ placeholder: '输入你的问题，Enter 发送，Shift+Enter 换行' }),
      ImageChip.configure({
        onRemove: (url, name) => {
          usedImageNames.current.delete(name)
          syncFromEditor(editorRef.current)
        },
        onPreview: (el, url, name) => showImagePreview(el, { url, name }, currentImageUrls()),
        hidePreview: () => hideImagePreview()
      })
    ],
    content: '',
    editorProps: {
      handleKeyDown: (_view, event) => {
        // Enter(非Shift、非输入法)发送；其余交给 TipTap 原生处理（退格/Ctrl+Z 等）
        if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
          submitFromEditor()
          return true
        }
        return false
      },
      handlePaste: (_view, event) => {
        const items = Array.from(event.clipboardData?.items || [])
        const imageFiles = items.filter(it => it.kind === 'file' && it.type.startsWith('image/'))
          .map(it => it.getAsFile()).filter((f): f is File => !!f)
        if (!imageFiles.length) return false   // 文字粘贴走 TipTap 默认
        pickImages(imageFiles)
        return true
      },
      // 拖图片文件进输入框：和选图/粘贴一样处理，避免浏览器默认行为把图片当 URL 插进正文
      handleDrop: (_view, event) => {
        const files = Array.from((event as DragEvent).dataTransfer?.files || [])
          .filter(f => f.type.startsWith('image/'))
        if (!files.length) return false
        event.preventDefault()
        pickImages(files)
        return true
      }
    },
    onUpdate: ({ editor: e }) => syncFromEditor(e)
  })
  editorRef.current = editor
  const [force, setForce] = useState(0)   // 触发重渲染（流式增量）
  const [initializing, setInitializing] = useState(true)  // 刷新时先不渲染欢迎页，避免闪一下

  /** 只有用户本来就贴着底部时才自动跟随；手动上滚看历史时绝不拉回来 */
  function scrollBottom(forceScroll = false) {
    if (safeGet('wrk_pref_autoscroll') === '0') return
    // 用户手动上滚过就锁定，直到自己滚回底部（由 scroll-area 的 onScroll 解锁）
    if (userScrolledUp.current && !forceScroll) return
    requestAnimationFrame(() => {
      const el = scrollRef.current
      if (!el) return
      if (!forceScroll) {
        const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120
        if (!nearBottom) return
      }
      programmaticScroll.current = true
      el.scrollTop = el.scrollHeight
    })
  }
  const userScrolledUp = useRef(false)
  /** 按视口顶部算当前提问（只在用户主动滚动时调用，代码触发的平滑滚动不算） */
  function recomputeJumpByViewport() {
    const el = scrollRef.current
    if (!el || jumpClickLock.current) return
    const bubbles = el.querySelectorAll('.msg-group.user')
    if (!bubbles.length) return
    let idx: number
    // 贴底时（看到最新一条问答）直接锁定最后一条：
    // 最后一个用户气泡下方还有它的回答，用「视口顶部+120」会算成倒数第二条。
    if (el.scrollHeight - el.scrollTop - el.clientHeight < 120) {
      idx = bubbles.length - 1
    } else {
      const top = el.getBoundingClientRect().top + 120   // 顶部留 120px 容差
      idx = 0
      bubbles.forEach((b, i) => { if ((b as HTMLElement).getBoundingClientRect().top <= top) idx = i })
    }
    setJumpActive(prev => prev === idx ? prev : idx)
    // 窗口滞回：当前项在窗口内自由移动；只有碰到上/下边缘才把窗口跳一下，
    // 让当前项回到第 JUMP_CENTER 位，然后继续滚。
    setJumpWindowStart(prev => {
      // 必须用「clamp 后的实际窗口起点」判断，不能用原始 prev：
      // prev 可能远超末尾（如 79），而渲染时被 clamp 成 62，
      // 用 prev 判断 idx>=prev+18 永远 false → 窗口卡死在最后18条不跟随。
      // 注意这里不能把 clamped 压到 idx-JUMP_WINDOW+1，
      // 否则 current 永远落在窗口最后一条，加粗横线钉死不动。
      const clamped = Math.max(0, Math.min(prev, Math.max(0, bubbles.length - JUMP_WINDOW)))
      if (idx < clamped || idx >= clamped + JUMP_WINDOW) {
        return Math.max(0, Math.min(idx - JUMP_CENTER, Math.max(0, bubbles.length - JUMP_WINDOW)))
      }
      return prev
    })
    // 侧栏展开时，主区滚动导致当前项变化，同步把列表滚到该项，避免加粗项滚出可视区
    if (jumpHovered.current) {
      const list = jumpListRef.current
      const el = list?.children[idx] as HTMLElement | undefined
      if (list && el) {
        const itemH = el.offsetHeight || 28
        list.scrollTop = Math.max(0, el.offsetTop - JUMP_CENTER * itemH)
      }
    }
  }

  function onScrollArea() {
    const el = scrollRef.current
    if (!el) return
    userScrolledUp.current = el.scrollHeight - el.scrollTop - el.clientHeight > 120
    // 默认所有滚动都重算横条（滚轮/拖拽/键盘/触屏/惯性全覆盖）。
    // 只排除代码主动滚动：scrollBottom 的标记消费一次即清；jumpClick 有独立锁。
    if (programmaticScroll.current) {
      programmaticScroll.current = false
      return
    }
    recomputeJumpByViewport()
  }

  useEffect(() => {
    // 兜底：任何网络异常/挂起都不能让主区永久空白
    const guard = setTimeout(() => setInitializing(false), 2000)
    void (async () => {
      // 关键路径：只等会话清单 + 当前会话历史（实测 <100ms）。
      // 推荐词/模型列表/格式列表都是非关键数据，并行拉取不阻塞首屏渲染。
      await chat.bootstrap()
      void chat.loadSuggestions()
      // 窗口偏好由下面的 modelId 变化 effect 统一加载
      // 所有角色都能拿可选模型列表；可选哪些由管理员在模型设置里配置
      void http.get<Array<{ id: number; name: string; model: string; active?: boolean; isDefault?: boolean; contextWindow?: number; contextWindows?: string }>>('/api/chat/models')
        .then(list => setChatModels((Array.isArray(list) ? list : [])
          .map(m => ({ id: m.id, name: m.name, model: m.model, active: m.active, contextWindow: m.contextWindow, contextWindows: m.contextWindows }))))
        .catch(() => setChatModels([]))
      void http.get<{ extensions: string[] }>('/api/docs/formats')
        .then(d => setSupportedExts(Array.isArray(d?.extensions) ? d.extensions : []))
        .catch(() => setSupportedExts([]))
      // 读最新 store：挂载到 syncSessions 返回期间用户可能已经提问，
      // 这时候再用旧闭包里的 currentId/会话列表去 switchSession 会把新消息冲掉。
      const state = useChatStore.getState()
      const sid = params.get('sid')
      if (sid && state.sessions.some(s => s.id === sid)) await chat.switchSession(sid)
      else if (params.get('new') === '1') await chat.switchSession(chat.newSession())
      else if (state.currentId) {
        const cached = state.bySession[state.currentId]
        // 已经写入本地消息说明用户正在这个会话提问，不能被历史覆盖
        if (!cached || cached.length === 0) await chat.switchSession(state.currentId)
      }
      else if (state.sessions.length) await chat.switchSession(state.sessions[0].id)
      else await chat.switchSession(chat.newSession())
      // 从用量明细跳转过来：定位到那条提问并高亮，否则停在最新消息
      const targetQ = params.get('q')
      if (targetQ) {
        setTimeout(() => {
          const bubbles = Array.from(document.querySelectorAll('.user-bubble'))
          const hit = bubbles.find(function (el) { return (el.textContent || '').trim().indexOf(targetQ.slice(0, 18)) >= 0 })
          if (hit) {
            hit.closest('.msg-group')?.classList.add('msg-located')
            hit.scrollIntoView({ block: 'center' })
          } else scrollBottom(true)
        }, 220)
      } else setTimeout(() => scrollBottom(true), 150)
      clearTimeout(guard)
      setInitializing(false)
    })()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // 从侧栏点击历史会话：默认定位到最新一条消息的结尾
  useEffect(() => {
    if (initializing || !chat.currentId) return
    const t = setTimeout(() => scrollBottom(true), 180)
    return () => clearTimeout(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [chat.currentId])

  // 草稿按会话隔离：切会话时存旧草稿、载新草稿
  const prevSid = useRef('')
  useEffect(() => {
    const old = prevSid.current
    if (old && old !== chat.currentId) {
      try { localStorage.setItem(`draft:${scope()}:${old}`, q) } catch { /* 隐私模式 */ }
    }
    if (chat.currentId !== old) {
      let next = ''
      try { next = localStorage.getItem(`draft:${scope()}:${chat.currentId}`) || '' } catch { /* 同上 */ }
      usedImageNames.current.clear()   // 图片不进草稿：setEditorText 会覆盖内容，chip 一并清掉
      setEditorText(next)
      prevSid.current = chat.currentId
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [chat.currentId])

  /** 拉取我的记忆列表；打开弹窗或写入成功时刷新 */
  const loadMemories = useCallback(() => {
    void memoryApi.list().then(list => { setMemories(list || []); setMemoryError('') })
      .catch(e => { setMemoryError('读取失败：' + (e instanceof Error ? e.message : String(e))) })
  }, [])
  useEffect(() => { loadMemories() }, [loadMemories])
  // 卸载时清理可能残留的图片悬浮预览浮层
  useEffect(() => () => {
    if (previewHideTimer.current != null) clearTimeout(previewHideTimer.current)
    previewPop.current?.remove()
    previewPop.current = null
  }, [])

  // 流式发送全流程交给 hook：发送/重试/排队/错误。UI 副作用用回调交还组件。
  // 上下文压缩提示：服务端压缩历史时先发事件，这里显示"正在压缩…"，完成后换成"已压缩 N 条"
  const [compacting, setCompacting] = useState<CompactingState>({ text: '' })
  const { send, enqueue, dequeueAt, queuedList, error } = useChatStream({
    modelId,
    onBeforeSend: () => {
      clearEditor()
      setCompacting({ text: '' })   // 新一轮开始，清掉上一轮残留的压缩提示
    },
    onUpdate: () => setForce(x => x + 1),
    onScroll: scrollBottom,
    onResetScrollLock: () => { userScrolledUp.current = false },
    onMemorySaved: loadMemories,
    onCompacting: setCompacting
  })

  function uploadFiles(files: FileList | File[] | null) {
    const list = Array.from(files || [])
    if (!list.length) return
    setPickerFiles(list)
    setPickerOpen(true)
  }

  /** 清单确认后真正上传（可见范围由清单里的勾选决定） */
  async function doUploadPicked(list: File[], subtree: boolean) {
    setPickerOpen(false)
    setPickerFiles([])
    setUploading(true)
    const startedAll = Date.now()
    let lastProgress = 0
    // 大批量进度节流：80000 次 setState / message 弹窗会卡死页面
    const progress = (i: number, total: number, text: string) => {
      const now = Date.now()
      if (total > 100 && now - lastProgress < 500 && i < total - 1) return
      lastProgress = now
      setUploadMsg({ type: '', text: `[${i + 1}/${total}] ${text}` })
    }
    // 分批喂入 + 限流并发（3 个），与文档管理页一致；80000 文件不会一次性建几万个 Promise
    const BATCH = 300
    let success = 0
    const failedNames: string[] = []
    for (let base = 0; base < list.length; base += BATCH) {
      const batch = list.slice(base, base + BATCH)
      const results = await mapWithConcurrency(batch, 3, async f => uploadDocument(f, undefined, subtree),
        (i, _total, f) => progress(base + i, list.length, `开始解析 ${f.name} …`), 20)
      results.forEach(r => {
        if (r.ok) success++
        else if (failedNames.length < 20) failedNames.push(r.item.name)
      })
      await new Promise(r => setTimeout(r, 0))
    }
    const failCount = list.length - success
    setUploadMsg(null)
    setUploading(false)
    const secs = ((Date.now() - startedAll) / 1000).toFixed(1)
    // 失败不逐条弹窗：汇总时给前几条示例
    const failTip = failCount
      ? `，失败 ${failCount} 份（如 ${failedNames.slice(0, 3).join('、')}）`
      : ''
    if (success || failCount) message.success(`完成：成功 ${success} 份${failTip}，耗时 ${secs} 秒，已可提问`)
  }

  const msgs = chat.messages
  // 上下文窗口优先当前用户自己的偏好；未设置才用模型配置默认值（128K）
  const activeModel = chatModels.find(m => m.id === modelId) || chatModels.find(m => m.active)
  const ctxWindow = (() => {
    if (myCtx?.contextWindow && myCtx.contextWindow > 0) return myCtx.contextWindow
    const fromModel = Number(activeModel?.contextWindow || 0)
    return Number.isFinite(fromModel) && fromModel > 0 ? fromModel : 128000
  })()
  // 上下文占用 = 本轮实际送进模型的 promptTokens（不是累计消耗！），取最后一条有 usage 的回答
  const lastUsage = [...msgs].reverse().find(m => m.role === 'assistant' && m.usage)?.usage
  const ctxUsed = Number(lastUsage?.promptTokens || 0)
  const ctxPct = Math.min(100, Math.round(ctxUsed / ctxWindow * 100))
  const ctxBreakdown = (lastUsage?.contextBreakdown || {}) as Record<string, number>
  const hasMessages = msgs.length > 0
  // 档位以后端下发的用户偏好为准，前端不写死（避免前后端双份真相源）
  const ctxSteps: number[] = myCtx?.contextWindows?.length
    ? myCtx.contextWindows
    : myCtx?.contextWindow ? [myCtx.contextWindow] : []

  /** 保存指定模型的上下文窗口偏好：调用接口并更新缓存 */
  async function saveModelWindow(mid: number, target: number) {
    const v = await chatApi.updateMyContextWindow(target, mid)
    setMyCtxByModel(prev => ({
      ...prev,
      [String(mid)]: { contextWindow: v.contextWindow, contextWindows: v.contextWindows },
    }))
  }

  // 会话/消息切换后主动按视口计算一次当前提问，避免初始停留在「最后一条」兜底
  useEffect(() => {
    // 用 msgs.length 判断而非 hasMessages：后者是该值的派生，直接写让依赖自解释
    if (msgs.length === 0) return
    // 初始按视口算一次
    const t = setTimeout(() => recomputeJumpByViewport(), 260)  // 晚于 scrollBottom(180ms)，贴底时锁定最新一条
    return () => clearTimeout(t)
  }, [chat.currentId, msgs.length])

  const userMsgs = msgs.filter(m => m.role === 'user')
  // 侧栏固定 18 条窗口：最小化和展开是同一批，当前项固定落在第 13 条，
  // 这样两边视角一一对应，不会「最小化看前18条、展开却滚到第60条」
  const JUMP_WINDOW = 18
  const JUMP_CENTER = 7   // 当前项碰边缘时跳回窗口第8位
  // 防御性 clamp：会话切换/消息数减少时，旧的 jumpWindowStart/jumpActive 可能超出范围，
  // 导致加粗项掉出窗口。注意「只在 current 真跑出窗口时才纠正窗口」——
  // 不能把 jumpStart 恒压到 effectiveJump-JUMP_WINDOW+1，
  // 否则 current 永远钉在窗口最后一条，滚动时加粗横线根本不移动。
  const effectiveJump = jumpActive >= 0 && jumpActive < userMsgs.length ? jumpActive : userMsgs.length - 1
  let jumpStart = Math.max(0, Math.min(jumpWindowStart, Math.max(0, userMsgs.length - JUMP_WINDOW)))
  if (effectiveJump < jumpStart) jumpStart = effectiveJump
  if (effectiveJump >= jumpStart + JUMP_WINDOW) jumpStart = effectiveJump - JUMP_WINDOW + 1
  // busy 必须按「当前会话」实时派生：新建会话后 currentId 变了，
  // 旧会话仍在回答不该让新会话也显示排队/停止（sending 是全局标志会串台）
  const busy = chat.busyIds.has(chat.currentId)
  // 排队只针对当前会话：过滤出本会话的条目，带上全局下标供删除
  const myQueued = queuedForSession(queuedList, chat.currentId)
  // ===== 输入框（contenteditable）辅助：文字与图片 chip 混排，图片可插在文字任意位置 =====
  /** 从 TipTap 文档树提取当前所有图片 url（供悬浮预览点击放大） */
  function currentImageUrls(): string[] {
    const e = editorRef.current
    if (!e) return []
    const urls: string[] = []
    e.state.doc.descendants(node => {
      if (node.type.name === 'imageChip') urls.push(node.attrs.url as string)
    })
    return urls
  }
  /** 图片文件名：按文档顺序，与 currentImageUrls 一一对应 */
  function currentImageNames(): string[] {
    const e = editorRef.current
    if (!e) return []
    const names: string[] = []
    e.state.doc.descendants(node => {
      if (node.type.name === 'imageChip') names.push(node.attrs.name as string || '')
    })
    return names
  }

  /** 从 TipTap 文档树提取文本：文本节点取内容，图片节点记 \uE000 占位符 */
  function editorTextWithSlots(e: NonNullable<typeof editor>): string {
    let full = ''
    e.state.doc.descendants(node => {
      if (node.type.name === 'imageChip') full += '\uE000'
      else if (node.type.name === 'hardBreak') full += '\n'   // Shift+Enter 的软换行
      else if (node.isText) full += node.text || ''
      else if (node.type.name === 'paragraph' && node.childCount === 0) full += '\n'
    })
    return full
  }
  function syncFromEditor(e: typeof editor) {
    if (!e) return
    // 文档树是图片的唯一数据源：每次同步都按它重建"已用文件名"集合，
    // 这样 Ctrl+Z 撤销掉删除/插入后，名字占用状态跟着文档走，不会与画面脱节。
    usedImageNames.current = new Set(currentImageNames())
    setQ(editorTextWithSlots(e).slice(0, 2000))
  }

  /** 清空编辑器（文字 + 图片 chip） */
  function clearEditor() {
    editorRef.current?.commands.clearContent(true)
    setQ('')
    usedImageNames.current.clear()
  }

  /**
   * 设置文字（推荐问题、草稿恢复）。
   * setContent 会整篇替换文档，之前注释写"不动图片"其实是错的——已插入的图片会被连带清掉。
   * 这里先把文档里的图片 chip 摘出来，写完文字再按原顺序插回末尾，保证图片不丢。
   */
  function setEditorText(text: string) {
    const e = editorRef.current
    if (!e) return
    const clean = text.replace(/\uE000/g, '')
    const chips: Array<{ url: string; name: string }> = []
    e.state.doc.descendants(node => {
      if (node.type.name === 'imageChip') {
        chips.push({ url: node.attrs.url as string, name: node.attrs.name as string })
      }
    })
    e.commands.setContent(clean)
    if (chips.length) {
      const chain = e.chain()
      chips.forEach(c => chain.insertContent({ type: 'imageChip', attrs: c }))
      chain.run()
    }
    usedImageNames.current = new Set(chips.map(c => c.name))
    setQ(e ? editorTextWithSlots(e) : clean)
  }

  /**
   * 把「文字 + 图片」按原位置还原到输入框（撤回排队项、恢复草稿用）。
   * 逐字符走一遍：遇占位符插图片 chip、遇换行插 hardBreak、其余累积成文本，
   * 保证撤回后图片还在原来那句话的位置，不会全堆到末尾。
   */
  function restoreEditor(text: string, images?: string[], imageNames?: string[]) {
    const e = editorRef.current
    if (!e) return
    e.commands.clearContent(true)
    const names = imageNames || []
    let k = 0
    const buf: string[] = []
    const chain = e.chain()
    const flush = () => {
      if (!buf.length) return
      chain.insertContent({ type: 'text', text: buf.join('') })
      buf.length = 0
    }
    const insertChip = () => {
      if (!images || k >= images.length) return
      chain.insertContent({
        type: 'imageChip',
        attrs: { url: images[k], name: names[k] || `图片${k + 1}` }
      })
      k++
    }
    for (const ch of text) {
      if (ch === '\uE000') { flush(); insertChip() }
      else if (ch === '\n') { flush(); chain.setHardBreak() }
      else buf.push(ch)
    }
    flush()
    while (images && k < images.length) insertChip()   // 占位符比图片少的兜底
    chain.run()
    usedImageNames.current = new Set(names)
    syncFromEditor(e)
  }

  /** 从编辑器取当前文字与图片并发送（Enter 与发送按钮共用） */
  function submitFromEditor() {
    const e = editorRef.current
    const hasText = !!(e?.getText().trim())
    const hasImg = !!e && currentImageUrls().length > 0
    if (!hasText && !hasImg) { hideImagePreview(); return }
    // 超长必须在这里拦：syncFromEditor 只截了界面上的计数用副本，
    // 编辑器里可能还有更多字，直接发出去会被后端 400 拒掉，用户白等一次请求。
    const full = editorTextWithSlots(e!)
    const visible = full.replace(/\uE000/g, '')
    if (visible.length > 2000) {
      message.warning(`问题长度 ${visible.length} 字，超过 2000 字上限，请精简后再发送`)
      return
    }
    // 传带 \uE000 占位符的文本：聊天框据此把图片 chip 放回文字原位置；
    // send 内部会把占位符去掉再发给模型/检索，纯图时自动补引导语。
    if (busy) {
      // busy 时只要有内容就排队（含纯图片）。排队项记录图片，回答结束后原样发送。
      const queueText = hasText ? full : ''
      enqueue(queueText, hasImg ? currentImageUrls() : undefined, hasImg ? currentImageNames() : undefined)
      clearEditor()
      message.info(`已排队（第 ${myQueued.length + 1} 条），本会话回答结束后依次发送`)
      return
    }
    void send(full, hasImg ? currentImageUrls() : undefined, hasImg ? currentImageNames() : undefined)
    clearEditor()
  }

  /** 选图：压缩到最长边 1280px、JPEG 0.8，插入 TipTap 文档光标处，最多 16 张 */
  function pickImages(files: FileList | File[] | null) {
    if (!files?.length) return
    const list = Array.from(files).filter(f => f.type.startsWith('image/'))
    if (!list.length) { message.warning('请选择图片文件'); return }
    const e = editorRef.current
    if (!e) return
    const room = MAX_IMAGES - currentImageUrls().length
    if (room <= 0) { message.warning(`最多附带 ${MAX_IMAGES} 张图片`); return }
    // 超出部分以前是静默丢弃，用户以为都加上了，实际少了几张——这里明确告知
    if (list.length > room) {
      message.warning(`最多附带 ${MAX_IMAGES} 张图片，本次只添加前 ${room} 张`)
    }
    Promise.all(list.slice(0, room).map(f => new Promise<AttachImage>((resolve, reject) => {
      const reader = new FileReader()
      reader.onerror = () => reject(new Error('读取图片失败'))
      reader.onload = () => {
        const img = new Image()
        img.onerror = () => reject(new Error('图片格式不支持'))
        img.onload = () => {
          const scale = Math.min(1, 1280 / Math.max(img.width, img.height))
          const canvas = document.createElement('canvas')
          canvas.width = Math.round(img.width * scale)
          canvas.height = Math.round(img.height * scale)
          canvas.getContext('2d')?.drawImage(img, 0, 0, canvas.width, canvas.height)
          const name = f.name || '截图.png'
          resolve({ url: canvas.toDataURL('image/jpeg', 0.8), name })
        }
        img.src = String(reader.result || '')
      }
      reader.readAsDataURL(f)
    }))).then(rawEncoded => {
      const used = usedImageNames.current
      const chain = e.chain().focus()
      rawEncoded.forEach(att => {
        let name = att.name || '截图.png'
        if (used.has(name)) {
          const dot = name.lastIndexOf('.')
          const base = dot > 0 ? name.slice(0, dot) : name
          const ext = dot > 0 ? name.slice(dot) : ''
          let n = 2
          while (used.has(`${base}(${n})${ext}`)) n++
          name = `${base}(${n})${ext}`
        }
        used.add(name)
        // TipTap 原生插入 inline atom node：光标、退格、Ctrl+Z 全由文档树管理
        chain.insertContent({ type: 'imageChip', attrs: { url: att.url, name } })
      })
      chain.run()
      syncFromEditor(e)
    }).catch(err => message.error('图片处理失败：' + (err instanceof Error ? err.message : '')))
  }

  /** 显示图片预览浮层：fixed 定位到 chip 正上方 */
  function showImagePreview(chip: HTMLElement, att: AttachImage, previewList?: string[]) {
    if (previewHideTimer.current != null) { clearTimeout(previewHideTimer.current); previewHideTimer.current = null }
    if (previewPop.current) previewPop.current.remove()
    const rect = chip.getBoundingClientRect()
    const pop = document.createElement('div')
    pop.className = 'img-hover-preview'
    const img = document.createElement('img')
    img.src = att.url
    img.alt = att.name
    img.onclick = (e) => {
      e.stopPropagation()
      // 聊天框图片传 previewList；输入框图片从 TipTap 文档树读
      const urls = previewList || currentImageUrls()
      setLightbox({ list: urls, index: Math.max(0, urls.indexOf(att.url)) })
    }
    pop.appendChild(img)
    // 浮层允许鼠标移入（移过去点放大），移入取消隐藏、移出再隐藏
    pop.onmouseenter = () => { if (previewHideTimer.current != null) { clearTimeout(previewHideTimer.current); previewHideTimer.current = null } }
    pop.onmouseleave = hideImagePreview
    // 先隐藏挂载：首次图片未加载时高度为 0，量出来会把浮层错误翻到下方
    pop.style.visibility = 'hidden'
    document.body.appendChild(pop)
    previewPop.current = pop
    const place = () => {
      if (previewPop.current !== pop) return   // 已被隐藏/替换，别再定位
      const h = pop.offsetHeight
      const w = pop.offsetWidth
      // 优先放上方；上方空间不足才翻下方，避免挡住输入框
      const top = rect.top - h - 8 >= 8 ? rect.top - h - 8 : rect.bottom + 8
      pop.style.left = Math.max(8, Math.min(rect.left, window.innerWidth - w - 8)) + 'px'
      pop.style.top = top + 'px'
      pop.style.visibility = 'visible'
    }
    // 图片加载完成后再定位（首次冷加载）；已缓存时 complete 为 true，直接定位
    if (img.complete) place()
    else img.onload = place
  }

  /** 隐藏预览浮层（延迟，允许鼠标从 chip 移到浮层） */
  function hideImagePreview() {
    if (previewHideTimer.current != null) clearTimeout(previewHideTimer.current)
    previewHideTimer.current = window.setTimeout(() => {
      previewPop.current?.remove()
      previewPop.current = null
      previewHideTimer.current = null
    }, 120)
  }

  function fillQuestion(q: string) {
    if (!q) return
    setEditorText(q)   // 只替换文字；用户已插入的图片 chip 保留
    editorRef.current?.commands.focus()
    message.info('已填入输入框，确认后即可发送')
  }
  void force  // 流式重渲染触发器
  // 字数按"用户看得见的字符"算：图片占位符不算字数，否则带图时会出现
  // 明明只写了几个字、计数却跳一大截，且上限判定（>2000）也会提前标红。
  const visibleLen = q.replace(/\uE000/g, '').length

  const retryKey = (m: ChatMessageExt) => m.id || m.nodeId || String(m.ts) + m.content

  /** 侧栏点击某条提问：跳转到对应气泡并短暂高亮 */
  function jumpTo(gi: number) {
    setJumpActive(gi)
    // 同步窗口：点击的项可能不在当前18条窗口内，不同步的话渲染 clamp 会
    // 把窗口拉回旧位置，加粗项瞬间跳到别的问题上。
    setJumpWindowStart(Math.max(0, Math.min(gi - JUMP_CENTER,
      Math.max(0, userMsgs.length - JUMP_WINDOW))))
    jumpClickLock.current = true
    const el = document.querySelectorAll('.msg-group.user')[gi] as HTMLElement | undefined
    if (el) {
      // block:'start' 而非 'center'：recompute 按「视口顶部+120px」判定当前项，
      // center 会把目标项放到视口中间(~285px)，超阈值→算成上一条→加粗跳走。
      el.scrollIntoView({ behavior: 'smooth', block: 'start' })
      el.classList.add('msg-located')
      setTimeout(() => el.classList.remove('msg-located'), 1800)
    }
    // 滚动真正结束才解锁（scrollend 现代浏览器支持），兜底 1.2s；
    // 固定短超时会在平滑滚动未结束时释放锁，recompute 抢先把加粗项改掉。
    const sc = scrollRef.current
    const unlock = () => { jumpClickLock.current = false }
    if (sc) {
      sc.addEventListener('scrollend', unlock, { once: true })
      setTimeout(() => { sc.removeEventListener('scrollend', unlock); unlock() }, 1200)
    } else setTimeout(unlock, 800)
  }

  return (
    <>
      <header className="topbar">
        <div className="topbar-left"><div className="topbar-title">知识库问答</div></div>
        <div className="topbar-nav"><AdminEntry /></div>
      </header>
      <div className="scroll-area" id="scrollArea" ref={scrollRef} onScroll={onScrollArea}>
        {!hasMessages && !initializing && !chat.switching ? (
          <div className="welcome" id="welcome">
            <div className="welcome-mark has-logo"><img className="brand-logo" src="/assets/logo.svg" alt="" /></div>
            <h1>水利知识库智能问答</h1>
            <p>上传文档后即可基于知识库内容提问，回答会标注引用的原文片段，支持多轮追问。</p>
            {chat.suggestions.length > 0 && <>
              <div className="quick-list" id="quickList">
                {chat.suggestions.map((s, i) => <button className="quick-item" key={i} onClick={() => fillQuestion(s)}>{s}</button>)}
              </div>
              <div className="quick-tip" id="quickTip">
                点击问题直接提问 ·
                <button className="quick-refresh" onClick={() => void chat.loadSuggestions(true)}>换一批</button>
              </div>
            </>}
          </div>
        ) : (
          <MessageList msgs={msgs} compacting={compacting}
            isRetried={m => retriedIds.has(retryKey(m))}
            onRetry={(m, prevContent) => {
              setRetriedIds(prev => new Set(prev).add(retryKey(m)))
              void send(prevContent)
            }}
            onShowPreview={showImagePreview} onHidePreview={hideImagePreview}
            onOpenCites={setCiteModal} onFill={fillQuestion} />
        )}
      </div>
      {/* 右侧提问快捷跳转：默认最小化为竖条，hover展开历史提问列表 */}
      {hasMessages && <AskJump userMsgs={userMsgs} effectiveJump={effectiveJump} jumpStart={jumpStart}
        windowSize={JUMP_WINDOW} center={JUMP_CENTER} listRef={jumpListRef}
        onHoverChange={open => { jumpHovered.current = open }} onSelect={jumpTo} />}
      <div className="composer-wrap">
        <div className={`error-bar${error ? ' show' : ''}`}>{error}</div>
        <div className="composer">
          {myQueued.length > 0 && <div className="queue-bar">
            <span className="queue-label">待发送</span>
            {myQueued.map(({ item, i }, idx) => <span className="queue-chip" key={i}>
              <span className="queue-main" title="点击撤回这条问题到输入框重新编辑"
                onClick={() => {
                  // 按原位置还原文字与图片（含中文/换行），不再先清空再往末尾塞图片
                  restoreEditor(item.text || '', item.images, item.imageNames)
                  dequeueAt(i)
                  setTimeout(() => editorRef.current?.commands.focus(), 50)
                }}>
                <span className="queue-no">{idx + 1}</span>
                <span className="queue-text">{(item.text || '').replace(/\uE000/g, '') || (item.images?.length ? `图片提问（${item.images.length}张）` : '')}</span>
                <span className="queue-undo">↩</span>
              </span>
              <button className="queue-del" title="直接删除这条排队" aria-label="删除这条排队" onClick={() => dequeueAt(i)}>×</button>
            </span>)}
          </div>}
          <div className="input-box">
          {/* onMouseDown：点输入框空白/内边距区也能把光标放进编辑器；onScroll：输入区滚动时收起悬浮预览 */}
          <div className="editor-input" ref={inputRef}
            onMouseDown={e => {
              if (e.target !== e.currentTarget) return
              e.preventDefault()
              editorRef.current?.commands.focus()
            }}
            onScroll={hideImagePreview}>
            <EditorContent editor={editor} />
          </div>
          {/* 接近上限才出现的字数计数：灰色→橙色→红色，不打扰短文本（占位符不计入） */}
          {visibleLen > 1600 && <span className={'char-count' + (visibleLen > 2000 ? ' over' : visibleLen > 1900 ? ' warn' : '')}>
            {visibleLen}/2000
          </span>}
          </div>{/* /input-box */}
          <div className="composer-bar">
            <span className="composer-tool" title="基于知识库检索作答"><span style={{ color: 'var(--primary)' }}>◈</span> 知识库问答</span>
            <button className="composer-tool" onClick={() => { setMemoryOpen(true); loadMemories() }}
              title="查看我让助手记住的要求">◈ 我的记忆{memories.length ? ` · ${memories.length}` : ''}</button>
            {auth.has('doc:write_chat') && <>
              <button className="composer-tool" onClick={() => fileInput.current?.click()} title="上传文档到知识库">⇪ 上传文档</button>
              <input ref={fileInput} type="file" multiple hidden onChange={e => { void uploadFiles(e.target.files); e.target.value = '' }} />
            </>}
            <ModelPicker chatModels={chatModels} modelId={modelId} onModelChange={setModelId}
              activeModel={activeModel} myCtx={myCtx} myCtxByModel={myCtxByModel}
              loadWindowPref={loadWindowPref} saveModelWindow={saveModelWindow}
              ctxPct={ctxPct} ctxUsed={ctxUsed} ctxWindow={ctxWindow}
              ctxBreakdown={ctxBreakdown} ctxSteps={ctxSteps} />
            {busy && <button className="stop-btn" onClick={() => chat.aborters[chat.currentId]?.abort()}
              title="停止当前回答">■ 停止</button>}
            <button className="send-btn" onClick={submitFromEditor}>{busy ? '排队' : <>发送 <span style={{ opacity: .75 }}>↵</span></>}</button>
          </div>
        </div>
        <div className="composer-tip">回答基于知识库生成，关键数据请以正式规程为准</div>
        {uploadMsg && <div className={`upload-msg ${uploadMsg.type}`}>{uploadMsg.text}</div>}
      </div>

      <UploadPicker open={pickerOpen} files={pickerFiles} supportedExts={supportedExts}
        maxBytes={500 * 1024 * 1024}
        onCancel={() => { setPickerOpen(false); setPickerFiles([]) }}
        onConfirm={(list, subtree) => { void doUploadPicked(list, subtree) }} />

      {/* 引用片段弹框：点回答顶部「N 文档 / M 片段」打开 */}
      <CiteModal sources={citeModal} onClose={() => setCiteModal(null)} onShowChunk={showChunkDetail} />

      <ChunkDetailModal detail={chunkDetail} onClose={() => setChunkDetail(null)} />

      <MemoryModal open={memoryOpen} memories={memories} error={memoryError}
        onClose={() => setMemoryOpen(false)} onRefresh={loadMemories} />

      <ImageLightbox state={lightbox} onChange={setLightbox} />
    </>
  )
}
