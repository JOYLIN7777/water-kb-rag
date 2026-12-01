/** 分片预览弹框：知识库文档页与后台文档管理页共用（旧版 Shell.showChunks） */
import { useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import WbModal from '@/components/WbModal'
import { http } from '@/api/http'
import { errMsg } from '@/lib/error'
import '@/styles/manage.css'

interface Chunk { chunkIndex: number; content: string }

export default function ChunkPreview({ fileName, onClose }: { fileName: string | null; onClose: () => void }) {
  const [list, setList] = useState<Chunk[]>([])
  const [error, setError] = useState('')
  const [open, setOpen] = useState<Set<number>>(new Set())
  const [full, setFull] = useState<Set<number>>(new Set())
  const [keyword, setKeyword] = useState('')

  useEffect(() => {
    if (!fileName) return
    // 默认展开的第一段也要直接显示全文，避免「已展开还得再点展开全文」
    setList([]); setError(''); setOpen(new Set([0])); setFull(new Set([0])); setKeyword('')
    let alive = true
    http.get<{ chunks?: Chunk[]; message?: string }>('/api/docs/chunks?fileName=' + encodeURIComponent(fileName))
      .then(j => {
        if (!alive) return
        if (!j.chunks) throw new Error(j.message || '读取失败')
        setList(j.chunks)
      })
      .catch((e: unknown) => { if (alive) setError(errMsg(e, '读取失败')) })
    return () => { alive = false }
  }, [fileName])

  /** 展开一段就直接显示该段全文，不再让用户点第二下「展开全文」 */
  const toggle = (i: number) => {
    const opening = !open.has(i)
    setOpen(prev => { const s = new Set(prev); if (opening) s.add(i); else s.delete(i); return s })
    setFull(prev => { const s = new Set(prev); if (opening) s.add(i); else s.delete(i); return s })
  }
  const allOpen = list.length > 0 && open.size === list.length
  const expandAll = () => {
    if (allOpen) { setOpen(new Set()); setFull(new Set()); return }
    setOpen(new Set(list.map((_, i) => i)))
    setFull(new Set(list.map((_, i) => i)))
  }

  // 显示只取文件名本身，目录路径不展示；接口查询仍用完整 fileName
  const displayName = fileName ? fileName.substring(fileName.lastIndexOf('/') + 1) : ''

  // 搜索：按分片内容过滤（大小写不敏感），命中片段自动视为展开
  const q = keyword.trim().toLowerCase()
  const shown = useMemo(() => {
    if (!q) return list.map((c, i) => ({ c, i }))
    return list.map((c, i) => ({ c, i })).filter(({ c }) => String(c.content || '').toLowerCase().includes(q))
  }, [list, q])

  /** 把命中的关键词包成 <mark>，其余按原文输出（React 节点，非 innerHTML） */
  function highlight(txt: string): ReactNode {
    if (!q) return txt
    const lower = txt.toLowerCase()
    const parts: ReactNode[] = []
    let from = 0
    while (true) {
      const at = lower.indexOf(q, from)
      if (at < 0) break
      if (at > from) parts.push(txt.slice(from, at))
      parts.push(<mark key={at}>{txt.slice(at, at + q.length)}</mark>)
      from = at + q.length
    }
    if (from < txt.length) parts.push(txt.slice(from))
    return parts
  }

  return (
    <WbModal size="chunk" title={'分片预览 · ' + displayName} open={!!fileName} okText="关闭" cancelText={null}
      onOk={onClose} onCancel={onClose}>
      {error
        ? <div className="chunk-empty">加载失败：{error}</div>
        : !list.length
          ? <div className="chunk-empty">正在读取分片…</div>
          : <div className="chunk-tree">
            <div className="chunk-root">
              <span className="cf-name" title={displayName}>{displayName}</span>
              <span className="tag">共 {list.length} 片</span>
              <button className="btn btn-sm chunk-all" style={{ marginLeft: 'auto' }} onClick={expandAll}>{allOpen ? '全部收起' : '全部展开'}</button>
            </div>
            <div className="chunk-search">
              <input value={keyword} onChange={e => setKeyword(e.target.value)}
                placeholder="搜索分片内容，如：地名 / 水位 / 条款…" />
              {q && <span className="chunk-search-count">命中 {shown.length} / {list.length} 片</span>}
              {q && <button className="btn btn-xs" onClick={() => setKeyword('')}>清除</button>}
            </div>
            {shown.length === 0
              ? <div className="chunk-empty">没有匹配「{keyword}」的分片</div>
              : shown.map(({ c, i }) => {
                const txt = String(c.content || '')
                // 搜索时命中片段默认展开，方便直接看到高亮位置
                const isOpen = q ? true : open.has(i)
                const isFull = q ? true : full.has(i)
                return <div className={`chunk-item${isOpen ? ' open' : ''}${isFull ? ' full' : ''}`} key={i}>
                  <div className="chunk-head" onClick={() => toggle(i)}>
                    <span className="chunk-caret">{isOpen ? '▾' : '▸'}</span>
                    <span className="chunk-no">第 {Number(c.chunkIndex || 0) + 1} 片</span>
                    <span className="chunk-preview">{highlight(txt.slice(0, 90).replace(/\s+/g, ' '))}</span>
                    <span className="chunk-len">{txt.length} 字</span>
                  </div>
                  <div className="chunk-body">{highlight(txt)}</div>
                </div>
              })}
          </div>}
    </WbModal>
  )
}
