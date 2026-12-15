/** 知识库文档管理：上传、分片、删除、分页。 */
import { useEffect, useRef, useState } from 'react'
import UploadPicker from '@/components/UploadPicker'
import ChunkPreview from '@/components/ChunkPreview'
import { confirmDialog } from '@/lib/ui'
import { http } from '@/api/http'
import { uploadDocument } from '@/api'
import { mapWithConcurrency } from '@/lib/concurrent'
import { getUser } from '@/api/auth'
import { useAuthStore } from '@/store/auth'
import { useTaskStore } from '@/store/task'
import '@/styles/manage.css'
import TopbarNav from '@/components/TopbarNav'
import AdminEntry from '@/components/AdminEntry'
import { errMsg } from '@/lib/error'

interface DocItem {
  fileName: string
  displayName?: string
  chunks: number
  chars?: number
  tenantId?: string
  visibleSubtree?: boolean
  uploadedAt?: string
}

const FMT_GROUPS = [
  { name: '文本与网页', exts: ['.txt', '.md', '.html', '.htm'] },
  { name: 'Office 文档', exts: ['.pdf', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx'] },
  { name: '数据表格', exts: ['.csv', '.tsv', '.json'] }
]
const PAGE_SIZE = 10

function fmtTime(s?: string): string {
  if (!s) return '-'
  const d = new Date(String(s).replace(/(\.\d{3})\d+/, '$1'))
  return isNaN(d.getTime()) ? s : d.toLocaleString('zh-CN', { hour12: false })
}

export default function ManagePage() {
  const auth = useAuthStore()
  const fileInput = useRef<HTMLInputElement>(null)
  const folderInput = useRef<HTMLInputElement>(null)
  const [docs, setDocs] = useState<DocItem[]>([])
  const [orgLabels, setOrgLabels] = useState<Record<string, string>>({})
  const [formats, setFormats] = useState<string[]>([])
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(1)
  const [jump, setJump] = useState('')
  const setUpload = useTaskStore(s => s.setUpload)
  const clearUpload = useTaskStore(s => s.clearUpload)
  const [dragging, setDragging] = useState(false)
  const [chunkFile, setChunkFile] = useState<string | null>(null)
  const [scopeOpen, setScopeOpen] = useState(false)
  const [pendingFiles, setPendingFiles] = useState<File[]>([])

  /** 进度常驻右下角；单项失败不中断整批，错误也留在进度里，全部完成才关闭 */
  const msgTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  function showMsg(type: string, text: string) {
    if (msgTimer.current) clearTimeout(msgTimer.current)
    setUpload({ type: (type || 'info') as 'info' | 'ok' | 'err', text, running: type === '' })
    // 完成/失败提示 3 秒后自动收起，不遮挡页面
    if (type) msgTimer.current = setTimeout(() => clearUpload(), 3000)
  }

  async function loadDocs() {
    try {
      const j = await http.get<DocItem[]>('/api/docs/list')
      if (!Array.isArray(j)) throw new Error('登录状态已失效，请重新登录后再试')
      const sorted = j.slice().sort((a, b) => String(b.uploadedAt || '').localeCompare(String(a.uploadedAt || '')))
      setDocs(sorted)
    } catch (e: unknown) { showMsg('err', '加载失败：' + (errMsg(e) || '')) }
  }

  useEffect(() => {
    void loadDocs()
    void http.get<{ extensions: string[] }>('/api/docs/formats')
      .then(j => setFormats(j.extensions || []))
      .catch(() => showMsg('err', '格式列表加载失败'))
    // 组织 key 要显示成中文名，不能把 org-xxxx 直接给用户看
    void http.get<Array<{ key?: string; name?: string }>>('/api/orgs')
      .then(list => {
        const map: Record<string, string> = {}
        for (const o of Array.isArray(list) ? list : []) {
          if (o.key) map[o.key] = o.name || o.key
        }
        setOrgLabels(map)
      }).catch(() => { /* 组织名取不到时仍显示 key，不影响文档列表 */ })
    // 仅挂载时加载一次：loadDocs/showMsg 每次渲染都会重建，加入依赖会导致重复请求
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const filtered = docs.filter(d => !search.trim() || d.fileName.toLowerCase().includes(search.trim().toLowerCase()))
  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE))
  const cur = Math.min(page, totalPages)
  const slice = filtered.slice((cur - 1) * PAGE_SIZE, cur * PAGE_SIZE)
  const myOrg = getUser()?.tenant || ''
  // 后端 /api/docs/formats 返回的是不带点的大写扩展名（CSS/CSV/DOC…），
  // 这里统一成小写带点再与分组比较，否则所有格式都会落到「其他」。
  const normExt = (e: string) => '.' + String(e || '').trim().toLowerCase().replace(/^\./, '')
  const actualExts = formats.map(normExt)
  const usedExts = new Set<string>()
  const fmtGroups: Array<{ name: string; list: string[] }> = FMT_GROUPS.map(g => {
    const list = g.exts.filter(e => actualExts.includes(e))
    list.forEach(e => usedExts.add(e))
    return { ...g, list }
  }).filter(g => g.list.length)
  const rest = actualExts.filter(e => !usedExts.has(e))
  if (rest.length) fmtGroups.push({ name: '其他', list: rest })

  // 没有权限的功能整块不渲染，而不是显示一个空壳让人以为坏了
  const canUpload = auth.has('doc:write') || auth.has('doc:write_batch')
  const canBatch = auth.has('doc:write_batch')
  const canChunk = auth.has('doc:chunks')
  const canDelete = auth.has('doc:delete')
  const canOps = canChunk || canDelete

  const orgName = (k: string) => orgLabels[k] || k

  function scopeBadge(d: DocItem): React.ReactNode {
    const t = d.tenantId || 'default'
    if (!myOrg || t === myOrg) {
      return d.visibleSubtree
        ? <span className="scope sub" title="本部门上传，且已勾选含下级部门下发">{orgName(myOrg)} · 含下级</span>
        : <span className="scope" title="本部门上传：本部门与上级可见">本部门</span>
    }
    return <span className="scope from" title={`来自 ${orgName(t)}，上级部门下发或下级部门上传`}>来自 {orgName(t)}</span>
  }

  async function removeDoc(d: DocItem) {
    const ok = await confirmDialog({
      title: '删除文档',
      content: <p style={{ margin: 0 }}>确定删除「{d.displayName || d.fileName}」及其全部 {d.chunks} 个片段吗？删除后相关内容将无法再被问答引用，且无法恢复。</p>,
      okText: '确认删除',
      danger: true
    })
    if (!ok) return
    showMsg('', `正在删除 ${d.displayName || d.fileName} ...`)
    try {
      const q = '?fileName=' + encodeURIComponent(d.fileName) + (d.tenantId ? '&tenantId=' + encodeURIComponent(d.tenantId) : '')
      const j = await http.delete<{ deletedChunks?: number; message?: string }>('/api/docs' + q)
      if (j.deletedChunks === undefined) throw new Error(j.message || '删除失败')
      showMsg('ok', `已删除「${d.displayName || d.fileName}」（${j.deletedChunks} 个切片）`)
      await loadDocs()
    } catch (e: unknown) { showMsg('err', '✗ 删除失败：' + (errMsg(e) || '')) }
  }


  /** 选完文件弹框确认可见范围，取消则不上传 */
  function pickFiles(files: FileList | File[] | null) {
    const list = Array.from(files || [])
    if (!list.length) return
    setPendingFiles(list)
    setScopeOpen(true)
  }

  async function doUpload(list: File[], subtree: boolean) {
    setScopeOpen(false)
    setPendingFiles([])
    const startedAll = Date.now()
    let lastProgress = 0
    // 大批量时进度按时间节流：80000 次 setState 会把页面卡死，每 500ms 最多刷一次
    const progress = (i: number, total: number, text: string, type = '') => {
      const now = Date.now()
      if (total > 100 && now - lastProgress < 500 && i < total - 1) return
      lastProgress = now
      showMsg(type, `[${i + 1}/${total}] ${text}`)
    }
    // 分批喂入：80000 个文件一次性建 80000 个 Promise/结果对象会让页面假死。
    // 每批 300 个、批间让出主线程，进度与内存都可控。
    const BATCH = 300
    let ok = 0, fail = 0, totalChunks = 0
    const failures: string[] = []
    for (let base = 0; base < list.length; base += BATCH) {
      const batch = list.slice(base, base + BATCH)
      const results = await mapWithConcurrency(batch, 3, async f => uploadDocument(f, undefined, subtree),
        (i, _total, f) => progress(base + i, list.length, `开始解析 ${f.name} …`), 20)
      results.forEach((r, i) => {
        const gi = base + i
        if (r.ok && r.value) {
          ok++; totalChunks += r.value.chunks
          progress(gi, list.length, `✓ ${r.item.name}：${r.value.chunks} 片（${r.value.chars} 字）`)
        } else {
          fail++
          if (failures.length < 20) failures.push(`${r.item.name}：${errMsg(r.error) || ''}`)
        }
      })
      // 一批完成后让浏览器喘口气，避免长任务锁死主线程
      await new Promise(r => setTimeout(r, 0))
    }
    const secs = ((Date.now() - startedAll) / 1000).toFixed(1)
    // 失败明细不要逐个弹（80000 条会卡死），汇总时列出前 20 条
    const failDetail = failures.length ? `；失败示例：${failures.slice(0, 5).join('；')}${failures.length > 5 ? ' 等' : ''}` : ''
    showMsg(fail ? 'err' : 'ok', `完成：成功 ${ok} 份 / 失败 ${fail} 份，共 ${totalChunks} 个切片，耗时 ${secs} 秒，已可提问${failDetail}`)
    await loadDocs()
  }

  const pagerNums: Array<number | '…'> = []
  for (let p = 1; p <= totalPages; p++) {
    if (p === 1 || p === totalPages || Math.abs(p - cur) <= 1) pagerNums.push(p)
    else if (pagerNums[pagerNums.length - 1] !== '…') pagerNums.push('…')
  }

  return (
    <>
      <header className="topbar">
        <div className="topbar-left"><TopbarNav /><div className="topbar-title">知识库文档管理</div><span className="topbar-sub">/ 文档</span></div>
        <div className="topbar-nav"><AdminEntry /></div>
      </header>
      <div className="page">
        <div className="page-head">
          <h1 className="page-title">知识库文档管理</h1>
          <p className="page-desc">上传、查看与删除知识库文档。上传后系统会自动解析，稍等片刻即可开始提问。</p>
        </div>

        <div className="stats">
          <div className="stat-card"><div className="stat-num">{docs.length}</div><div className="stat-label">已入库文档数</div></div>
          <div className="stat-card"><div className="stat-num">{docs.reduce((a, d) => a + Number(d.chunks), 0)}</div><div className="stat-label">切片总数</div></div>
          <div className="stat-card">
            <div className="stat-num" style={{ fontSize: 15, lineHeight: 1.9 }}>{fmtTime(docs.map(d => d.uploadedAt || '').sort().pop())}</div>
            <div className="stat-label">最近更新时间</div>
          </div>
        </div>

        {canUpload && <div className="upload-card">
          <div className={`dropzone${dragging ? ' dragging' : ''}`}
            onClick={() => fileInput.current?.click()}
            onDragOver={e => { e.preventDefault(); setDragging(true) }}
            onDragLeave={e => { e.preventDefault(); setDragging(false) }}
            onDrop={e => { e.preventDefault(); setDragging(false); pickFiles(e.dataTransfer.files) }}>
            <div className="dz-icon">⇪</div>
            <div className="dz-title">点击选择，或将文件拖拽到此处</div>
            <div className="dz-sub">解析后自动切片并写入检索库，支持多格式</div>
          </div>
          <div className="upload-side">
            <h4>支持格式 <span className="fmt-total">共 {formats.length} 种</span></h4>
            <div className="fmt-groups">
              {fmtGroups.map(g => (
                <div key={g.name}>
                  <div className="fmt-group-title">{g.name}</div>
                  <div className="fmt-list">{g.list.map(e => <span className="fmt" key={e}>{e.replace(/^\./, '').toUpperCase()}</span>)}</div>
                </div>
              ))}
            </div>
            {canBatch && (
              <div className="folder-row">
                <button className="folder-btn" onClick={() => folderInput.current?.click()}
                  title="同一页面内重复点击会直接读取上次那个文件夹">📁 选择文件夹批量上传</button>
              </div>
            )}
            <div className="hint" style={{ margin: 0 }}>单个文件最大 500MB，文件夹上传会自动遍历支持的类型。</div>
          </div>
          <input ref={fileInput} type="file" multiple hidden onChange={e => { pickFiles(e.target.files); e.target.value = '' }} />
          <input ref={folderInput} type="file" multiple hidden {...{ webkitdirectory: '' }} onChange={e => { pickFiles(e.target.files); e.target.value = '' }} />
        </div>}



        <div className="toolbar">
          <input className="search" type="text" placeholder="按文件名过滤…" value={search}
            onChange={e => { setSearch(e.target.value); setPage(1) }} />
          <span className="hint" style={{ margin: 0 }}>共 {docs.length} 份文档</span>
        </div>

        <div className="table-card">
          <div className="scroll"><table>
            <thead><tr><th style={{ width: '38%' }}>文件名</th><th style={{ width: 130 }}>所属部门</th><th>切片数</th><th>最近上传时间</th>{canOps && <th style={{ width: 170 }}>操作</th>}</tr></thead>
            <tbody id="docTbody">
              {slice.length === 0
                ? <tr><td colSpan={canOps ? 5 : 4} className="empty">{search ? '无匹配文档' : (canUpload ? '知识库暂无文档，先上传一份吧' : '知识库暂无文档')}</td></tr>
                : slice.map(d => (
                  <tr key={d.fileName + (d.tenantId || '')}>
                    <td className="doc-name" title={d.displayName || d.fileName}
                      style={{ maxWidth: 420, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                      {d.displayName || d.fileName}
                    </td>
                    <td>{scopeBadge(d)}</td>
                    <td><span className="tag">{d.chunks} 片</span></td>
                    <td>{fmtTime(d.uploadedAt)}</td>
                    {canOps && <td>
                      <div className="doc-ops">
                        {canChunk && <button className="btn btn-sm btn-chunks" onClick={() => setChunkFile(d.fileName)}>查看分片</button>}
                        {canDelete && <button className="btn btn-sm btn-danger" onClick={() => void removeDoc(d)}>删除</button>}
                      </div>
                    </td>}
                  </tr>
                ))}
            </tbody>
          </table></div>
          {filtered.length > 0 && (
            <div className="pager">
              <span>共 {filtered.length} 份 · 第 {cur}/{totalPages} 页</span>
              <button aria-label="首页" onClick={() => setPage(1)} disabled={cur <= 1}>«</button>
              <button aria-label="上一页" onClick={() => setPage(cur - 1)} disabled={cur <= 1}>‹</button>
              {pagerNums.map((p, i) => p === '…'
                ? <span key={'e' + i} style={{ padding: '0 2px' }}>…</span>
                : <button key={p} aria-label={`第 ${p} 页`} className={p === cur ? 'cur' : ''} onClick={() => setPage(p)}>{p}</button>)}
              <button aria-label="下一页" onClick={() => setPage(cur + 1)} disabled={cur >= totalPages}>›</button>
              <button aria-label="末页" onClick={() => setPage(totalPages)} disabled={cur >= totalPages}>»</button>
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4, marginLeft: 8 }}>
                跳至 <input type="number" min={1} max={totalPages} value={jump} onChange={e => setJump(e.target.value)}
                  onKeyDown={e => {
                    if (e.key !== 'Enter') return
                    let p = parseInt(jump, 10)
                    if (!p || p < 1) p = 1
                    if (p > totalPages) p = totalPages
                    setPage(p)
                  }} style={{ width: 46, padding: '4px 6px', fontSize: 12, border: '1px solid var(--line)', borderRadius: 6, textAlign: 'center' }} /> 页
              </span>
            </div>
          )}
        </div>
      </div>

      {/* 批量上传清单：默认全选，可逐条核对后上传 */}
      <UploadPicker open={scopeOpen} files={pendingFiles} supportedExts={actualExts}
        maxBytes={500 * 1024 * 1024}
        onCancel={() => { setScopeOpen(false); setPendingFiles([]) }}
        onConfirm={(list, subtree) => { void doUpload(list, subtree) }} />

      <ChunkPreview fileName={chunkFile} onClose={() => setChunkFile(null)} />
    </>
  )
}
