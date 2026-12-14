/** 问答页：流式输出、引用卡片、分支、草稿隔离。 */
import { safeGet, safeSet } from '@/lib/storage'
import { Fragment, useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { useEditor, EditorContent } from '@tiptap/react'
import StarterKit from '@tiptap/starter-kit'
import Placeholder from '@tiptap/extension-placeholder'
import { ImageChip } from '@/components/ImageChipNode'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import { message } from 'antd'
import UploadPicker from '@/components/UploadPicker'
import { useSearchParams } from 'react-router-dom'
import { useChatStore } from '@/store/chat'
import { useAuthStore } from '@/store/auth'
import { tsLocal } from '@/lib/ui'
import { http } from '@/api/http'
import { scope } from '@/api/auth'
import WbModal from '@/components/WbModal'
import { uploadDocument, chatApi, memoryApi, type UserMemory } from '@/api'
import { useChatStream } from '@/hooks/useChatStream'
import { normalizeMarkdown, normalizeTables, markSuggestions, queuedForSession, stripFollowUpBlock, parseFollowUps, escapeBareUrls } from '@/lib/chatText'
import { mapWithConcurrency } from '@/lib/concurrent'
import AdminEntry from '@/components/AdminEntry'
import '@/styles/chat.css'
import { errMsg } from '@/lib/error'
import { formatWindow } from '@/lib/contextWindow'
import type { UsageInfo, CiteSource } from '@/types'
import { logger } from '../lib/logger'

interface CiteGroup { name: string; segs: Array<{ fileName?: string; chunkIndex?: number; preview?: string }> }

/** 待发送附图：url 为压缩后的 data URL，name 为文件名（输入框里显示成标签） */
interface AttachImage { url: string; name: string }

/** 单轮最多附带图片数：16 张。图片按 token 计费，无上限会撑爆上下文/产生高额费用 */
const MAX_IMAGES = 16

function renderMarkdown(text: string, sources?: CiteSource[]): string {
  // 剥掉推荐追问标记块：它单独渲染成可点击卡片，不作为正文显示
  let clean = stripFollowUpBlock(text)
  // 围栏代码块先摘出来，直接生成最终 HTML 存起来，正文只留纯字母占位符。
  // 三个原因：① 避免 URL/表格/角标正则误伤代码内容；
  //          ② 占位符必须纯字母——带 @ % _ 的写法会被 markdown/净化器改写；
  //          ③ 代码块 HTML 在净化之后插入，不经过 marked 与 DOMPurify 的二次加工。
  // 结尾允许是 ``` 或文本末尾：流式输出时围栏还没闭合，也要先把代码块框架渲染出来，
  // 让内容逐字填进编辑器，而不是等整段结束才突然变成一个块。
  const blocks: string[] = []
  clean = clean.replace(/```([\w+-]*)[ \t]*\r?\n?([\s\S]*?)(?:```|$)/g, (_m, lang: string, code: string) => {
    blocks.push(renderCodeBlock(lang.trim(), code))
    return 'CODEBLOCKPLACEHOLDER' + (blocks.length - 1) + 'END'
  })
  // 模型偶尔输出空的引用括号（【】【】），没有任何指向，直接清掉；
  // 半角 [] 保留——正文里的数组字面量与任务列表都可能合法使用。
  // 括号里可能夹全角空格/零宽字符，\\s 覆盖不到零宽，单独列出来。
  clean = clean.replace(/【[\s\u3000\u2000-\u200F\uFEFF]*】/g, '')
  // 模型偶尔在正文裸写「片段1」当主语（如"片段1指出…"），这类内部编号不展示给用户。
  // 用负向后顾/前瞻排除「（片段N）」这种括号形式，留给下面的角标转换处理。
  clean = clean.replace(/片段\d+(?:[、,，]\s*片段\d+)*/g, (m, offset: number, full: string) => {
    const before = full[offset - 1]
    const after = full[offset + m.length]
    if (before === '（' || before === '(') return m   // 括号内留给角标转换
    if (after === '）' || after === ')') return m
    return ''
  })
  if (sources?.length) {
    // 把模型写的「（片段2）」「（来源：片段5）」转成可点击角标
    clean = clean.replace(/[（(](?:来源[:：]\s*)?片段([\d、,，\s]+)[）)]/g, (_m, ids: string) => {
      const nums = ids.split(/[、,，\s]+/).map(x => Number(x.trim())).filter(n => n >= 1 && n <= sources.length)
      if (!nums.length) return ''
      const label = nums.map(n => '片段' + n).join('、')
      const tip = nums.map(n => sources[n - 1]?.fileName || '未知').join(' / ')
      return `<span class="cite-tag" data-cite="${nums.join(',')}" title="${tip.replace(/"/g, '&quot;')}">${label}</span>`
    })
    // 新格式 [1]、[2]、[1][2] → 可点击角标；超出引用列表的序号直接丢弃
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, m => {
      const nums = Array.from(new Set((m.match(/\d+/g) || []).map(Number)))
        .filter(n => n >= 1 && n <= sources.length)
      if (!nums.length) return ''
      const tip = nums.map(n => sources[n - 1]?.fileName || '未知').join(' / ')
      return `<span class="cite-tag" data-cite="${nums.join(',')}" title="${tip.replace(/"/g, '&quot;')}">${nums.join(',')}</span>`
    })
  } else {
    // 没有可对应的引用来源时，裸编号没有意义，直接去掉
    clean = clean.replace(/(?:\[\d{1,2}\])+/g, '')
  }
  const html = marked.parse(normalizeTables(normalizeMarkdown(escapeBareUrls(clean))), { breaks: true }) as string
  const safe = DOMPurify.sanitize(markSuggestions(html))
    // 净化后把代码块 HTML 插回来：内容已自行转义，不会引入外部脚本
    .replace(/(?:<p[^>]*>)?CODEBLOCKPLACEHOLDER(\d+)END(?:<\/p>)?/g,
      (_m, i: string) => blocks[Number(i)] || '')
  // 所有链接新标签页打开；rel 防止 opener 被滥用
  return safe.replace(/<a\s([^>]*)>/g, (_m, attrs: string) =>
    /target=/i.test(attrs) ? `<a ${attrs}>` : `<a ${attrs} target="_blank" rel="noopener noreferrer">`)
    // 最终输出再兜底清一次空括号：模型可能把括号写在标点或加粗边界上，前面那轮未必覆盖
    .replace(/【[\s\u3000\u2000-\u200F\uFEFF]*】/g, '')
}

/**
 * 把 JSON 文本重新序列化成 2 空格缩进。
 * 模型输出的 JSON 常常是压成一行或缩进混乱，解析成功就统一格式化；
 * 尾逗号是最常见的语法错误，去掉后重试一次；仍失败则原样返回，不丢模型输出。
 */
function formatJson(code: string): string {
  const text = code.trim()
  const pretty = (s: string): string | null => {
    try {
      return JSON.stringify(JSON.parse(s), null, 2)
    } catch {
      return null
    }
  }
  const direct = pretty(text)
  if (direct !== null) {
    return direct
  }
  const withoutTrailingComma = text.replace(/,(\s*[}\]])/g, '$1')
  return pretty(withoutTrailingComma) ?? code
}

/**
 * 所有非空行都没有前导空白 → 这段代码被压平了，需要重排缩进。
 * 只要有一行带缩进就不动，避免把原本正常的代码改坏。
 */
function isFlat(code: string): boolean {
  const lines = code.split('\n').filter(line => line.trim())
  return lines.length > 1 && lines.every(line => !/^[ \t]/.test(line))
}

/**
 * 按花括号层级重排缩进。
 * 只处理压平场景，字符串里的括号可能误判，但对「模型把代码挤成一行行」足够可用；
 * 不做完整词法分析，避免引入几百 KB 的格式化库。
 */
function reindent(code: string): string {
  const out: string[] = []
  let depth = 0
  for (const raw of code.split('\n')) {
    const line = raw.trim()
    if (!line) {
      out.push('')
      continue
    }
    // 以右括号开头的行先退一级，再按本级缩进
    const startsWithClose = line.startsWith('}') || line.startsWith(')') || line.startsWith(']')
    if (startsWithClose) {
      depth = Math.max(0, depth - 1)
    }
    out.push('  '.repeat(depth) + line)
    const opens = (line.match(/[{([]/g) || []).length
    const closes = (line.match(/[})\]]/g) || []).length
    // 行首的右括号上面已经抵扣过，这里只算剩余净增量
    const net = opens - closes + (startsWithClose ? 1 : 0)
    depth = Math.max(0, depth + net)
  }
  return out.join('\n')
}

/**
 * 代码块渲染：HTML 转义 + 行号 + JSON 四类 token 着色。
 * 自行接管而不是依赖 marked 的 code renderer，保证模型写法不规范时也能正确显示。
 */
function renderCodeBlock(lang: string, code: string): string {
  // renderer 拿到的 text 是未转义的原始代码，这里统一转义一次再着色
  const esc = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  const language = (lang || 'text').toLowerCase()
  // 模型常把 JSON 压成一行、或缩进不统一，这里主动格式化，不能只做展示
  let source = language === 'json' ? formatJson(code) : code
  // 代码类语言：整段没有任何前导缩进说明被压平了，按括号层级重排一次
  if (language !== 'json' && isFlat(source)) {
    source = reindent(source)
  }
  const lines = source.replace(/\n$/, '').split('\n')
  const body = lines
    .map((line, i) => {
      const safeLine = esc(line)
      // 行号用内联样式固定宽度，避免依赖 counter 与外部 CSS
      return `<span style="display:block;white-space:pre;padding-left:2.6em;position:relative">`
        + `<span style="position:absolute;left:0;width:1.8em;text-align:right;color:#42536f;user-select:none">${i + 1}</span>`
        + safeLine + `</span>`
    })
    .join('')
  return `<div style="border:1px solid #1f2a44;border-radius:9px;overflow:hidden;margin:11px 0;background:#111c33">`
    + `<div style="padding:6px 12px;background:#16233d;border-bottom:1px solid #1f2a44;`
    + `font-size:11px;color:#8fa3c8;letter-spacing:.4px">${esc(language)}</div>`
    + `<pre style="margin:0;padding:11px 14px 13px;color:#dbe4f5;overflow-x:auto;`
    + `font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:12.5px;line-height:1.65">`
    + body + `</pre></div>`
}

/** 问答时间统一显示完整年月日时分秒：提问在气泡上方、回答在卡片头部，层级分明 */
function fullTime(ts?: number): string {
  if (!ts) return '—'
  const d = new Date(ts)
  if (isNaN(d.getTime())) return tsLocal(ts)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

/** 千分位格式化。 */
function fmtInt(n?: number): string {
  return Number(n || 0).toLocaleString('en-US')
}

/** 本次调用的消耗：主显示"合计 token + 耗时"，明细放 title 悬浮提示。 */
function usageInner(u: UsageInfo) {
  const sec = (u.durationMs || 0) / 1000
  const d = sec >= 10 ? Math.round(sec) + 's' : sec.toFixed(1) + 's'
  const total = u.totalTokens ?? (Number(u.promptTokens || 0) + Number(u.completionTokens || 0))
  return <>本次消耗<b>{fmtInt(total)}</b> tokens，耗时{d}</>
}

function usageTip(u: UsageInfo): string {
  const sec = (u.durationMs || 0) / 1000
  return '本次调用消耗：输入 ' + fmtInt(u.promptTokens) + ' tokens / 输出 ' + fmtInt(u.completionTokens)
    + ' tokens，合计 ' + fmtInt(u.totalTokens ?? (Number(u.promptTokens || 0) + Number(u.completionTokens || 0)))
    + ' tokens · 模型 ' + (u.model || '-') + ' · 耗时 ' + sec.toFixed(2) + ' 秒'
}

function groupCites(src: CiteSource[]): CiteGroup[] {
  const map = new Map<string, CiteGroup['segs']>()
  for (const s of src || []) {
    const name = s.fileName || '(未知文档)'
    if (!map.has(name)) map.set(name, [])
    map.get(name)!.push(s)
  }
  return Array.from(map, ([name, segs]) => ({ name, segs }))
}

/**
 * data URL → Blob（atob 直接解码，避免 fetch 的跨域/MIME 丢失问题）
 */
function dataUrlToBlob(dataUrl: string): Blob {
  const [head, b64] = dataUrl.split(',')
  const mime = head.match(/data:([^;]+)/)?.[1] || 'image/png'
  const bin = atob(b64 || '')
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
  return new Blob([bytes], { type: mime })
}

/**
 * data URL 转 PNG blob：Chrome 的 clipboard.write 只稳定接受 image/png，
 * 附图压缩后是 image/jpeg，直接写会报 "Type image/jpeg no"，必须先转 PNG。
 */
async function dataUrlToPngBlob(dataUrl: string): Promise<Blob> {
  const img = await new Promise<HTMLImageElement>((resolve, reject) => {
    const im = new Image()
    im.onload = () => resolve(im)
    im.onerror = () => reject(new Error('图片解码失败'))
    im.src = dataUrl
  })
  const c = document.createElement('canvas')
  c.width = img.naturalWidth; c.height = img.naturalHeight
  c.getContext('2d')!.drawImage(img, 0, 0)
  return await new Promise<Blob>((resolve, reject) =>
    c.toBlob(b => b ? resolve(b) : reject(new Error('PNG 转换失败')), 'image/png'))
}

/**
 * 多张图拼成一张：Chrome 的 clipboard.write 一次只接受一个 ClipboardItem，
 * 且同一 MIME 只能放一个值；把多张图横向拼接才能全部带走。
 */
async function mergeImagesToBlob(dataUrls: string[]): Promise<{ blob: Blob; type: string }> {
  const blobs: Blob[] = []
  for (const u of dataUrls) {
    // 等图片 decode 完再画，否则 canvas 画出来是空的
    await new Promise<void>((resolve, reject) => {
      const probe = new Image()
      probe.onload = () => resolve()
      probe.onerror = () => reject(new Error('图片解码失败'))
      probe.src = u
    })
    blobs.push(dataUrlToBlob(u))
  }
  const canvases = await Promise.all(blobs.map(b => new Promise<HTMLCanvasElement>((resolve, reject) => {
    const img = new Image()
    img.onload = () => {
      const c = document.createElement('canvas')
      c.width = img.naturalWidth; c.height = img.naturalHeight
      c.getContext('2d')!.drawImage(img, 0, 0)
      resolve(c)
    }
    img.onerror = () => reject(new Error('图片加载失败'))
    img.src = URL.createObjectURL(b)
  })))
  const totalW = canvases.reduce((s, c) => s + c.width, 0)
  const maxH = Math.max(...canvases.map(c => c.height))
  const merged = document.createElement('canvas')
  merged.width = totalW; merged.height = maxH
  const ctx = merged.getContext('2d')!
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, totalW, maxH)
  let x = 0
  for (const c of canvases) { ctx.drawImage(c, x, 0); x += c.width }
  const blob = await new Promise<Blob>((resolve, reject) =>
    merged.toBlob(b => b ? resolve(b) : reject(new Error('图片合成失败')), 'image/png'))
  return { blob, type: 'image/png' }
}

/**
 * 复制提问：文字 + 图片一起写入剪贴板。
 * Chrome 实测：clipboard.write 只接受单个 ClipboardItem（多个会报
 * "Support for multiple ClipboardItems is not implemented"），
 * 所以必须把 text/plain 和一张图片放进同一个 Item；多图先拼成一张。
 */
async function copyWithImages(text: string, images?: string[]) {
  text = text.replace(/\uE000/g, '')   // 去掉图片位置占位符，不复制到剪贴板
  const hasImages = !!images?.length
  try {
    if (hasImages && typeof ClipboardItem !== 'undefined' && navigator.clipboard?.write) {
      let imgBlob: Blob
      if (images!.length === 1) {
        // 单图也必须转 PNG：附图压缩后是 JPEG，Chrome clipboard 不接受 image/jpeg
        imgBlob = await dataUrlToPngBlob(images![0])
      } else {
        const merged = await mergeImagesToBlob(images!)
        imgBlob = merged.blob
      }
      const imgType = 'image/png'   // Chrome clipboard.write 只稳定支持 PNG
      // 单个 ClipboardItem，同时放文字和图片（实测可行）
      const item = new ClipboardItem({
        'text/plain': new Blob([text], { type: 'text/plain' }),
        [imgType]: imgBlob
      })
      await navigator.clipboard.write([item])
      message.success(`提问和 ${images!.length} 张图片已复制`)
      return
    }
    await navigator.clipboard.writeText(text)
    message.success(hasImages ? '提问已复制（当前浏览器不支持复制图片）' : '提问已复制')
  } catch (e) {
    const detail = e instanceof Error ? e.message : String(e)
    logger.warn('复制图片失败：', detail)
    try {
      await navigator.clipboard.writeText(text)
      message.warning('图片复制失败（' + detail.slice(0, 60) + '），已复制文字')
    } catch {
      message.error('复制失败，请检查浏览器剪贴板权限')
    }
  }
}

/** 复制回答文本（回答本身一般无图片，保留简单实现） */
async function copyAnswer(text: string) {
  try { await navigator.clipboard.writeText(text); message.success('回答已复制') }
  catch { message.error('复制失败') }
}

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
  const [chunkDetail, setChunkDetail] = useState<{ fileName: string; index: number; content: string } | null>(null)
  /** 点「N 文档 / M 片段」打开引用弹框，存该回答的全部引用 */
  const [citeModal, setCiteModal] = useState<CiteSource[] | null>(null)
  /** 上下文用量浮窗 */
  const [ctxOpen, setCtxOpen] = useState(false)
  const [modelOpen, setModelOpen] = useState(false)
  const [hoverModel, setHoverModel] = useState<{ id: number; name: string; contextWindow?: number; contextWindows?: string } | null>(null)
  // 三级菜单：点击模型详情里的「上下文窗口」后展开档位列表
  const [ctxLevel3, setCtxLevel3] = useState(false)
  const [detailPos, setDetailPos] = useState<{ left: number; top: number } | null>(null)
  const ctxRef = useRef<HTMLSpanElement>(null)
  // 点弹框外部收起
  useEffect(() => {
    if (!ctxOpen) return
    const onDown = (e: MouseEvent) => {
      if (ctxRef.current && !ctxRef.current.contains(e.target as Node)) setCtxOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [ctxOpen])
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
  const triggerRef = useRef<HTMLButtonElement>(null)
  // 图片列表由 TipTap 文档树管理（currentImageUrls 读取），不再用独立 state
  // 已用图片名集合（ref）：同步维护，避免连续快速选图时序号重复
  const usedImageNames = useRef<Set<string>>(new Set())
  // 我的记忆：问答中让助手记住的要求，可查看/删除
  const [memories, setMemories] = useState<UserMemory[]>([])
  const [memoryOpen, setMemoryOpen] = useState(false)
  const [memoryEditId, setMemoryEditId] = useState<number | null>(null)
  const [memoryEditText, setMemoryEditText] = useState('')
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
  const [sliderDraft, setSliderDraft] = useState<number | null>(null)
  const sliderCommittingRef = useRef(false)  // 同步防重：三重事件提交只发一次请求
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

  // 自绘模型浮层：点击浮层与触发器以外区域时自动收起
  useEffect(() => {
    if (!modelOpen) return
    const onDown = (e: MouseEvent) => {
      const t = e.target as HTMLElement
      if (t.closest('.model-menu, .model-detail-float, .model-pick')) return
      setModelOpen(false); setHoverModel(null); setCtxLevel3(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [modelOpen])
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
  const [compacting, setCompacting] = useState<{ text: string; detail?: string; done?: boolean }>({ text: '' })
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
  // 某个对话模型允许的窗口档位（来自模型设置里勾选的档位，空数组表示未配置）
  const windowsOf = (m: { contextWindows?: string } | null | undefined): number[] => {
    try {
      const parsed: unknown = JSON.parse(m?.contextWindows || '[]')
      return Array.isArray(parsed) ? parsed.filter((n): n is number => typeof n === 'number' && n > 0) : []
    } catch {
      return []
    }
  }
  // 某个模型实际生效的窗口：该模型的用户偏好在允许档位内才采用，否则用该模型自己的默认值
  const effectiveWindowOf = (m: { id?: number; contextWindow?: number; contextWindows?: string } | null | undefined): number => {
    const allowed = windowsOf(m)
    const pref = myCtxByModel[m?.id ? String(m.id) : 'active']?.contextWindow
    if (pref && pref > 0 && (!allowed.length || allowed.includes(pref))) return pref
    const own = Number(m?.contextWindow || 0)
    return own > 0 ? own : 128000
  }
  const ctxPct = Math.min(100, Math.round(ctxUsed / ctxWindow * 100))
  const ctxBreakdown = (lastUsage?.contextBreakdown || {}) as Record<string, number>
  const hasMessages = msgs.length > 0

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
  // 下拉宽度按最长模型名动态计算：中文按双宽估算，避免写死px导致截断或留白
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

  /**
   * 从 TipTap 文档树同步文字与图片到 state。
   * 图片位置用 \uE000 占位符标记，聊天框据此把图片 chip 放回文字原位置。
   */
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
  /**
   * 聊天框用户气泡内容：按图片位置占位符 \uE000 把图片 chip 插回文字原位置，
   * 与输入框显示保持一致。老消息没有占位符时，图片仍堆在文字末尾（向后兼容）。
   */
  function renderUserContent(content: string, images?: string[], imageNames?: string[]) {
    const chips = (url: string, idx: number, name?: string) => {
      // 优先用发送时存入的真实文件名，与输入框一致；历史消息无文件名则显示"图片N"
      const imgName = name || imageNames?.[idx] || '图片' + (idx + 1)
      return <span className="inline-img-chip" key={'chip-' + idx}
        onMouseEnter={e => showImagePreview(e.currentTarget, { url, name: imgName }, images)}
        onMouseLeave={hideImagePreview}>
        <span className="attach-chip-label">
          <span className="attach-chip-icon">▧</span>
          <span className="attach-chip-name">{imgName}</span>
        </span>
      </span>
    }
    const parts = content.split('\uE000')
    if (parts.length === 1) {
      // 无占位符：文字原样 + 图片堆末尾（历史消息兼容）
      return <>{content}{!!images?.length && images.map((src, i) => chips(src, i))}</>
    }
    // 有占位符：文字段与图片 chip 交替渲染
    const out: ReactNode[] = []
    let imgIdx = 0
    parts.forEach((part, i) => {
      if (part) out.push(<Fragment key={'t-' + i}>{part}</Fragment>)
      if (i < parts.length - 1 && images && imgIdx < images.length) {
        out.push(chips(images[imgIdx], imgIdx))
        imgIdx++
      }
    })
    // 占位符比图片多的异常情况：剩下的图片补到末尾
    while (imgIdx < (images?.length || 0)) {
      out.push(chips(images![imgIdx], imgIdx))
      imgIdx++
    }
    return <>{out}</>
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
          <div className="messages" id="messages">
            {msgs.map((m, i) => m.role === 'user' ? (
              <div className="msg-group user" key={i}>
                {m.branchSeal && <div className="branch-seal"><span>↳ 接着这一轮换了个问法 · 以下为新分支（上面的原对话保留）</span></div>}
                <div className="user-ask">
                  <div className="user-bubble">{renderUserContent(m.content, m.images, m.imageNames)}
                </div>
                  <div className="ask-meta">
                    <span className="ask-time">{fullTime(m.ts)}</span>
                    <button className="ask-copy" type="button" title="复制这条提问（含图片）"
                      onClick={() => { void copyWithImages(m.content, m.images); }}>⧉ 复制</button>
                  </div>
                </div>
              </div>
            ) : (
              <div className="msg-group ai" key={i}>
                <div className={'ai-card' + (m.streaming ? ' streaming' : '')}>
                  {/* 头部从提问发出起就显示： badge/助手名/时间/运行中状态；
                      token 消耗要等 done 事件才有值，所以它自然在回答结束后出现。 */}
                  <div className="ai-card-head">
                    <span className="ai-badge">水</span><span className="ai-card-name">水利知识库助手</span>
                    {m.branch && <span className="branch-chip">分支</span>}
                    {m.streaming && <span className="ai-state" style={{ color: 'var(--primary)' }}>生成中…</span>}
                    {m.finishedAt && <span className="ai-time">{fullTime(m.finishedAt)}</span>}
                    <span className="ai-card-actions">
                      {m.usage && safeGet('wrk_pref_usage') !== '0' &&
                        <span className="ai-usage" title={usageTip(m.usage)}>{usageInner(m.usage)}</span>}
                      {!m.streaming && !!m.sources?.length && !m.usage?.usedTool && <button className="icon-btn ai-cite-count" title="点击查看全部引用片段"
                        onClick={() => setCiteModal(m.sources || [])}>▤ {groupCites(m.sources).length} 文档 / {m.sources.length} 片段</button>}
                      <button className="icon-btn" title="复制回答到剪贴板"
                        onClick={() => { void copyAnswer(m.content); }}>复制</button>
                    </span>
                  </div>
                  {/* 压缩状态内联在回答卡片里：压缩时先于回答文本出现，压缩完即消失、回答接着输出。
                      行业做法（Claude Code/Cursor）就是把它当作回答前的准备步骤，不另起一条消息。 */}
                  {m.streaming && i === msgs.length - 1 && compacting.text &&
                    <div className={'compacting-inline' + (compacting.done ? ' is-done' : '')}>
                      <span className="compacting-icon">
                        {compacting.done ? '✓' : <span className="compacting-spinner" />}
                      </span>
                      <span className="compacting-title">{compacting.text}</span>
                      {compacting.detail && <span className="compacting-detail">{compacting.detail}</span>}
                    </div>}
                  <div className="ai-card-body"
                    onClick={e => {
                      const cite = (e.target as HTMLElement).closest('.cite-tag') as HTMLElement | null
                      if (cite) {
                        const nums = (cite.getAttribute('data-cite') || '').split(',').map(Number)
                        setCiteModal((m.sources || []).filter((_s, i) => nums.includes(i + 1)))
                        return
                      }
                      const el = (e.target as HTMLElement).closest('.ask-suggest') as HTMLElement | null
                      if (!el) return
                      fillQuestion(el.getAttribute('data-q') || String(el.textContent || '').trim())
                    }}
                    dangerouslySetInnerHTML={{ __html: renderMarkdown(m.content, m.sources) + (m.streaming ? '<span class="cursor"></span>' : '') }} />
                  {/* 引用片段已改为点顶部「N 文档 / M 片段」按钮打开弹框查看，不再占用回答框尾部 */}
                  {/* 推荐追问放最下面：追问是下一步引导，作收尾 */}
                  {!m.streaming && i === msgs.length - 1 &&
                    (m.suggestions?.length ? m.suggestions : parseFollowUps(m.content)).length > 0 &&
                    <div className="followup-zone">
                      <span className="followup-label">你可以继续问</span>
                      {(m.suggestions?.length ? m.suggestions : parseFollowUps(m.content)).map((q, qi) =>
                        <button className="followup-chip" key={qi} onClick={() => fillQuestion(q)}>{q}</button>)}
                    </div>}
                </div>
                {!m.streaming && (m.content || '').includes('回答生成失败') && i > 0 && !retriedIds.has(m.id || m.nodeId || String(m.ts) + m.content) &&
                  <button type="button" className="retry-inline" title="重新生成本轮回答"
                    onClick={() => { setRetriedIds(prev => new Set(prev).add(m.id || m.nodeId || String(m.ts) + m.content)); void send(String(msgs[i - 1]?.content || '')) }}>↻ 重试</button>}
              </div>
            ))}
          </div>
        )}
      </div>
      {/* 右侧提问快捷跳转：默认最小化为竖条，hover展开历史提问列表 */}
      {hasMessages && <div className="ask-jump" id="askJump"
        onMouseLeave={() => { jumpHovered.current = false }}
        onMouseEnter={() => {
          jumpHovered.current = true
          // 展开后把当前项滚到和最小化窗口内相同的位置（第 JUMP_CENTER+1 条），
          // 这样最小化的第N条横线 ↔ 展开的第N条文字，视角对应
          if (jumpActive < 0) return
          const list = jumpListRef.current
          if (!list) return
          const el = list.children[jumpActive] as HTMLElement | undefined
          if (!el) return
          requestAnimationFrame(() => {
            const itemH = (el as HTMLElement).offsetHeight || 28
            list.scrollTop = Math.max(0, el.offsetTop - JUMP_CENTER * itemH)
          })
        }}>
        <div className="ask-jump-hint">提问 {userMsgs.length}</div>
        <div className="ask-jump-list" ref={jumpListRef}>
          {userMsgs.map((m, gi) => {
            const isCurrent = effectiveJump >= 0 && gi === effectiveJump
            const outside = gi < jumpStart || gi >= jumpStart + JUMP_WINDOW
            return <button key={gi}
              className={'ask-jump-item' + (isCurrent ? ' ask-jump-current' : '') + (outside ? ' jump-outside' : '')}
              title={m.content}
              onClick={() => {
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
              }}><span className="ask-jump-text">{m.content.length > 18 ? m.content.slice(0, 18) + '…' : m.content}</span><span className="ask-jump-dash" /></button>
          })}
        </div>
      </div>}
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
              <button className="queue-del" title="直接删除这条排队" onClick={() => dequeueAt(i)}>×</button>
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
            <span className="model-pick-slot">
              {/* 上下文用量圆环：紧贴模型选择左侧 */}
              <span ref={ctxRef} className="ctx-ring-wrap" onClick={() => setCtxOpen(v => !v)}
                title={`本轮上下文已用 ${ctxPct}%`}>
                <svg viewBox="0 0 36 36" className="ctx-ring">
                  <circle className="ctx-ring-bg" cx="18" cy="18" r="15" />
                  <circle className="ctx-ring-fg" cx="18" cy="18" r="15"
                    strokeDasharray={`${ctxPct} ${100 - ctxPct}`} />
                </svg>
                {ctxOpen && <div className="ctx-ring-tip" onClick={e => e.stopPropagation()}>
                  <b>本轮上下文用量 {ctxPct}%</b>
                  <span className="ctx-used-line">本轮已用 {(ctxUsed / 1000).toFixed(1)}K / {(ctxWindow / 1000).toFixed(1)}K</span>
                  <div className="ctx-bar" title="彩色为已占用，灰白为窗口剩余空间">
                    {([
                      ['system', '回答规则', '#6366f1'],
                      ['tools', '工具及子智能体', '#10b981'],
                      ['history', '对话消息', '#f59e0b'],
                      ['retrieval', '检索片段', '#a855f7'],
                      ['question', '当前问题', '#ec4899']
                    ] as const).map(([key, label, color]) => {
                      // 段宽 = 该项占本轮用量的比例 × 整体占用率。
                      // 以前直接用构成占比当宽度，5 项加起来 100%，进度条永远铺满，
                      // 与标题「上下文用量 28%」自相矛盾。现在彩色总宽正好 = ctxPct%，
                      // 剩余部分露出 .ctx-bar 的底色（灰白），即窗口未占用空间。
                      const share = ctxUsed > 0 ? Number(ctxBreakdown[key] || 0) / ctxUsed : 0
                      const width = share * ctxPct
                      return width > 0 ? <i key={key} style={{ width: width + '%', background: color }}
                        title={`${label}：本轮 ${(share * 100).toFixed(1)}%`} /> : null
                    })}
                  </div>
                  <div className="ctx-legend">
                    {([
                      ['system', '回答规则', '#6366f1'],
                      ['tools', '工具及子智能体', '#10b981'],
                      ['history', '对话消息', '#f59e0b'],
                      ['retrieval', '检索片段', '#a855f7'],
                      ['question', '当前问题', '#ec4899']
                    ] as const).map(([key, label, color]) => {
                      const pct = ctxUsed > 0 ? Math.round((Number(ctxBreakdown[key] || 0) / ctxUsed) * 1000) / 10 : 0
                      return <div key={key}><i style={{ background: color }} /><span>{label}</span><b>{pct}%</b></div>
                    })}
                  </div>
                  <div className="ctx-foot">{(ctxWindow / 1000).toFixed(0)}K 上下文 · {ctxWindow >= 200000 ? '超长' : '标准'}</div>
                  {(() => {
                    const m = chatModels.find(x => x.id === modelId) || chatModels.find(x => x.active)
                    // 档位以后端下发的用户偏好为准，前端不写死（避免前后端双份真相源）
                    const steps: number[] = myCtx?.contextWindows?.length
                      ? myCtx.contextWindows
                      : myCtx?.contextWindow ? [myCtx.contextWindow] : []
                    if (!steps.length) return null
                    const idx = Math.max(0, steps.indexOf(ctxWindow))
                    const commit = () => {
                      if (sliderCommittingRef.current) return
                      if (sliderDraft == null || !m?.id) return
                      // 同步锁：onPointerUp/onKeyUp/onBlur 可能同一交互里连续触发，
                      // setState 是异步的，必须靠 ref 立即置位才能防重复请求
                      sliderCommittingRef.current = true
                      const target = steps[sliderDraft]
                      setSliderDraft(null)
                      if (target === ctxWindow) { sliderCommittingRef.current = false; return }
                      void chatApi.updateMyContextWindow(target, m.id).then(v => {
                        setMyCtxByModel(prev => ({
                          ...prev,
                          [String(m.id)]: { contextWindow: v.contextWindow, contextWindows: v.contextWindows },
                        }))
                        message.success('已设为 ' + formatWindow(target))
                      }).catch((err: unknown) => message.error('调整失败：' + errMsg(err)))
                        .finally(() => { sliderCommittingRef.current = false })
                    }
                    return <div className="ctx-slider-wrap">
                      <input type="range" min={0} max={steps.length - 1} step={1}
                        value={sliderDraft ?? idx} disabled={!m?.id}
                        onChange={e => setSliderDraft(Number(e.target.value))}
                        onPointerUp={commit} onKeyUp={commit} onBlur={commit} />
                      <div className="ctx-slider-labels">{steps.map((n, i) =>
                        <span key={n} className={i === (sliderDraft ?? idx) ? 'on' : ''}>{formatWindow(n)}</span>)}</div>
                    </div>
                  })()}

                </div>}
              </span>
              <button type="button" className="model-pick" title="选择本次回答使用的对话模型"
                disabled={chatModels.length === 0} ref={triggerRef}
                onClick={() => {
                  const next = !modelOpen
                  setModelOpen(next)
                  if (!next) { setHoverModel(null); setCtxLevel3(false); return }
                  requestAnimationFrame(() => {
                    const el = triggerRef.current
                    if (el) { const r = el.getBoundingClientRect(); setDetailPos({ left: r.left, top: r.top - 4 }) }
                  })
                }}>
                {activeModel?.name || '默认模型'} <span className="model-pick-caret">⌄</span>
              </button>

              {modelOpen && <div className="model-menu" style={detailPos ? { left: detailPos.left, top: detailPos.top } : undefined}>
                <div className="model-menu-list">
                  {[{ id: 0, name: '默认模型', contextWindow: activeModel?.contextWindow || 128000, contextWindows: activeModel?.contextWindows }, ...chatModels].map(m => {
                    return <div key={m.id} className={'model-menu-item' + ((modelId || 0) === m.id ? ' on' : '') + (hoverModel?.id === m.id ? ' hover' : '')}
                      onMouseMove={() => {
                        if (hoverModel?.id !== m.id) {
                          setHoverModel(m)
                          setCtxLevel3(false)
                          // 悬停即预取该模型的偏好，卡片与档位才不会显示成别的模型的值
                          if (m.id) loadWindowPref(m.id)
                        }
                      }}
                      onClick={() => {
                        setModelId(m.id || null)
                        safeSet('wrk_chat_model', m.id ? String(m.id) : '')
                        setModelOpen(false)
                      }}>
                      <span className="model-option-name">{m.name}</span>
                      <span className="model-option-ctx">{formatWindow(effectiveWindowOf(m))}</span>
                    </div>
                  })}
                </div>
              </div>}

              {hoverModel && modelOpen && <div className="model-detail-float" style={detailPos ? { left: detailPos.left + 231, top: detailPos.top } : undefined}>
                  <div className="model-menu-detail">
                    <b>{hoverModel.name}</b>
                    <div className="model-detail-row" onMouseEnter={() => { if (hoverModel.id) setCtxLevel3(true) }}>
                      <span>上下文窗口</span>
                      <span className="model-detail-value">
                        {formatWindow(effectiveWindowOf(hoverModel))}{hoverModel.id ? ' ›' : ''}
                      </span>
                    </div>
                    {!hoverModel.id && <div className="model-detail-hint">默认模型跟随当前激活模型，如需调整请直接修改对应模型。</div>}
                    {ctxLevel3
                      ? <div className="model-ctx-level3" onClick={e => e.stopPropagation()}>
                        {(windowsOf(hoverModel).length ? windowsOf(hoverModel)
                          : (myCtx?.contextWindows?.length ? myCtx.contextWindows : [effectiveWindowOf(hoverModel)])).map(n =>
                          <div key={n} className={'model-ctx-option' + (effectiveWindowOf(hoverModel) === n ? ' on' : '')}
                            onClick={() => {
                              const mid = hoverModel.id
                              if (mid) {
                                void chatApi.updateMyContextWindow(n, mid).then(v => {
                                  setMyCtxByModel(prev => ({
                                    ...prev,
                                    [String(mid)]: { contextWindow: v.contextWindow, contextWindows: v.contextWindows },
                                  }))
                                  setHoverModel(prev => prev ? { ...prev, contextWindow: n } : prev)
                                  message.success('上下文窗口已更新')
                                }).catch((err: unknown) => message.error('更新失败：' + errMsg(err)))
                              }
                              setCtxLevel3(false)
                            }}>
                            {formatWindow(n)}
                            {effectiveWindowOf(hoverModel) === n && <span>✓</span>}
                          </div>)}
                      </div>
                      : null}
                    <div className="model-detail-hint">本轮已用 {ctxPct}%，点击上下文窗口可调整。</div>
                  </div>
                  </div>}
            </span>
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
      <WbModal size="chunk" title={`引用来源 · ${groupCites(citeModal || []).length} 文档 / ${(citeModal || []).length} 片段`}
        open={!!citeModal} okText="关闭" cancelText={null}
        onOk={() => setCiteModal(null)} onCancel={() => setCiteModal(null)}>
        <div className="cite-modal">
          {groupCites(citeModal || []).map((g, k) => <div className="cite-modal-group" key={k}>
            <div className="cite-modal-doc"><span className="cite-num">{k + 1}</span>{g.name}
              <span className="cite-modal-count">{g.segs.length} 段</span></div>
            {g.segs.map((s, j) => <div className="cite-modal-seg" key={j}
              role="button" title="点击查看该段原文全文"
              onClick={() => void showChunkDetail(String(s.fileName || g.name), Number(s.chunkIndex || 0))}>
              <span className="cite-seg-no">第{Number(s.chunkIndex || 0) + 1}段</span>
              <span className="cite-modal-preview">{s.preview || ''}</span>
            </div>)}
          </div>)}
        </div>
      </WbModal>

      <WbModal size="chunk"
        title={chunkDetail ? `原文详情 · ${chunkDetail.fileName} · 第${chunkDetail.index + 1}段` : '原文详情'}
        open={!!chunkDetail} okText="关闭" cancelText={null}
        onOk={() => setChunkDetail(null)} onCancel={() => setChunkDetail(null)}>
        <div className="chunk-detail-text">{chunkDetail?.content || '正在读取原文…'}</div>
      </WbModal>
      <WbModal size="chunk" title="我的记忆 · 让助手长期记住的要求"
        open={memoryOpen} okText="关闭" cancelText={null}
        onOk={() => { setMemoryOpen(false); setMemoryEditId(null) }}
        onCancel={() => { setMemoryOpen(false); setMemoryEditId(null) }}>
        <div className="memory-modal">
          <div className="memory-tip">在问答里说「记住：……」助手会自动写入；也可以在这里手动添加或修改。记忆只对你生效，跨会话保留。
            <button className="memory-refresh" title="重新加载" onClick={loadMemories}>↻ 刷新</button>
          </div>
          {memoryError && <div className="memory-error">{memoryError}</div>}
          <div className="memory-add">
            <input id="memory-new" placeholder="输入要让助手记住的要求，回车添加" />
            <button className="btn btn-sm primary-btn" onClick={() => {
              const el = document.getElementById('memory-new') as HTMLInputElement | null
              const text = el?.value.trim() || ''
              if (!text) { message.warning('请先输入内容'); return }
              void memoryApi.add(text).then(r => {
                message.success(r.message)
                if (el) el.value = ''
                loadMemories()
              }).catch(e => message.error('添加失败：' + errMsg(e)))
            }}>添加</button>
          </div>
          {memories.length === 0
            ? <div className="memory-empty">还没有记住任何要求。在问答里说「记住：以后回答都要……」试试。</div>
            : <div className="memory-list">{memories.map(m => <div className="memory-item" key={m.id}>
              {memoryEditId === m.id ? <>
                <input className="memory-edit-input" value={memoryEditText}
                  onChange={e => setMemoryEditText(e.target.value)}
                  onKeyDown={e => {
                    if (e.key === 'Enter') {
                      const text = memoryEditText.trim()
                      if (!text) { message.warning('内容不能为空'); return }
                      void memoryApi.update(m.id, text).then(r => {
                        if (r.success) { message.success('已修改'); setMemoryEditId(null); loadMemories() }
                        else message.error('修改失败')
                      }).catch(e => message.error('修改失败：' + errMsg(e)))
                    } else if (e.key === 'Escape') setMemoryEditId(null)
                  }} />
                <button className="memory-edit-save" title="保存(Enter)" onClick={() => {
                  const text = memoryEditText.trim()
                  if (!text) { message.warning('内容不能为空'); return }
                  void memoryApi.update(m.id, text).then(r => {
                    if (r.success) { message.success('已修改'); setMemoryEditId(null); loadMemories() }
                    else message.error('修改失败')
                  }).catch(e => message.error('修改失败：' + errMsg(e)))
                }}>保存</button>
              </> : <>
                <span className="memory-text">{m.content}</span>
                <button className="memory-edit" title="编辑" onClick={() => { setMemoryEditId(m.id); setMemoryEditText(m.content) }}>✎</button>
                <button className="memory-del" title="删除这条记忆" onClick={() => {
                  void memoryApi.remove(m.id).then(() => { message.success('已删除'); loadMemories() })
                    .catch(e => message.error('删除失败：' + errMsg(e)))
                }}>×</button>
              </>}
            </div>)}</div>}
        </div>
      </WbModal>
      {lightbox && <div className="img-lightbox" onClick={() => setLightbox(null)}>
        {lightbox.list.length > 1 && <button className="img-lightbox-nav prev" onClick={e => {
          e.stopPropagation()
          setLightbox({ ...lightbox, index: (lightbox.index - 1 + lightbox.list.length) % lightbox.list.length })
        }}>‹</button>}
        <img src={lightbox.list[lightbox.index]} alt="放大查看" onClick={e => e.stopPropagation()} />
        {lightbox.list.length > 1 && <button className="img-lightbox-nav next" onClick={e => {
          e.stopPropagation()
          setLightbox({ ...lightbox, index: (lightbox.index + 1) % lightbox.list.length })
        }}>›</button>}
        <span className="img-lightbox-hint">
          {lightbox.list.length > 1 ? `${lightbox.index + 1} / ${lightbox.list.length} · ` : ''}点击空白处关闭
        </span>
      </div>}
    </>
  )
}
