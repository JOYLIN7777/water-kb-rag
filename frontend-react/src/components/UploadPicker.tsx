/**
 * 批量上传清单：对齐旧版 static 页 openUploadPicker 的交互。
 * 选完文件先列清单让人逐个核对，默认全选，格式不支持/超限的自动排除并标注原因。
 */
import { useEffect, useMemo, useState } from 'react'
import WbModal from '@/components/WbModal'
import '@/styles/admin.css'

interface Props {
  open: boolean
  files: File[]
  /** 后端支持的不带点的扩展名（大写） */
  supportedExts: string[]
  maxBytes?: number
  onCancel: () => void
  /** 只回传用户勾选中的文件与可见范围选择 */
  onConfirm: (files: File[], includeSubtree: boolean) => void
}

function extOf(name: string): string {
  const i = String(name || '').lastIndexOf('.')
  return i < 0 ? '' : String(name).slice(i + 1).toUpperCase()
}

function fmtSize(n: number): string {
  if (!n) return '0B'
  if (n < 1024) return n + 'B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + 'KB'
  return (n / 1024 / 1024).toFixed(1) + 'MB'
}

/** 超过这个数量不逐行渲染清单（80000 行 DOM 会把浏览器卡死），改用汇总视图 */
const LIST_LIMIT = 500
/** 大批量时最多预览几行 */
const PREVIEW_LIMIT = 50

export default function UploadPicker({ open, files, supportedExts, maxBytes, onCancel, onConfirm }: Props) {
  const items = useMemo(() => files.map(f => {
    const ext = extOf(f.name)
    // 调用方传来的扩展名可能是 .txt / TXT / txt 三种写法，统一成大写不带点比较
    const norm = (e: string) => String(e || '').toUpperCase().replace(/^\./, '')
    const supported = !supportedExts.length || supportedExts.some(e => norm(e) === ext)
    const oversize = !!(maxBytes && f.size > maxBytes)
    return { file: f, name: f.name, size: f.size, ext, supported, oversize, bad: !supported || oversize }
  }), [files, supportedExts, maxBytes])

  const large = files.length > LIST_LIMIT
  const usable = useMemo(() => items.filter(x => !x.bad), [items])
  const usableIdx = useMemo(() => items.map((x, i) => x.bad ? -1 : i).filter(i => i >= 0), [items])
  const [checked, setChecked] = useState<Set<number>>(() => new Set(usableIdx))
  const [excluded, setExcluded] = useState<Set<number>>(() => new Set())
  const [subtree, setSubtree] = useState(false)

  // 弹框重新打开（新一批文件）时重置为全选。
  // 不用 files.map(...).join('|')：80000 个文件会拼出超大字符串，每次渲染都算一遍，直接卡死。
  const key = `${files.length}:${files[0]?.name || ''}:${files[files.length - 1]?.name || ''}`
  useEffect(() => {
    setChecked(new Set(usableIdx))
    setExcluded(new Set())
  }, [key]) // eslint-disable-line react-hooks/exhaustive-deps

  // 大批量用「全选 + 排除集」，避免维护 80000 个索引的 Set
  const chosenCount = large ? Math.max(0, usableIdx.length - excluded.size) : usableIdx.filter(i => checked.has(i)).length
  const chosenBytes = large
    ? usable.reduce((s, x, i) => s + (excluded.has(i) ? 0 : x.size), 0)
    : usableIdx.reduce((s, i) => s + (checked.has(i) ? items[i].size : 0), 0)
  const allChecked = usableIdx.length > 0 && chosenCount === usableIdx.length

  function toggleAll(on: boolean) {
    if (large) { setExcluded(on ? new Set() : new Set(usableIdx)); return }
    const next = new Set(checked)
    usableIdx.forEach(i => on ? next.add(i) : next.delete(i))
    setChecked(next)
  }

  function toggleOne(i: number, on: boolean) {
    if (large) {
      const next = new Set(excluded)
      if (on) next.delete(i); else next.add(i)
      setExcluded(next)
      return
    }
    const next = new Set(checked)
    if (on) next.add(i); else next.delete(i)
    setChecked(next)
  }

  function chosenFiles(): File[] {
    if (large) return usable.filter((_, i) => !excluded.has(i)).map(x => x.file)
    return usableIdx.filter(i => checked.has(i)).map(i => items[i].file)
  }

  return <WbModal size="md" title="选择要上传的文件" open={open}
    okText={`上传所选（${chosenCount}）`} cancelText="取消"
    onCancel={onCancel}
    onOk={() => { const picked = chosenFiles(); if (picked.length) onConfirm(picked, subtree) }}>
    <div className="pick-summary">
      <label className="pick-all">
        <input type="checkbox" checked={allChecked} onChange={e => toggleAll(e.target.checked)} />全选
      </label>
      <span className="pick-count">已选 {chosenCount} / {usable.length} 个 · 合计 {fmtSize(chosenBytes)}</span>
      {items.length > usable.length &&
        <span className="pick-tip">{items.length - usable.length} 个已自动排除</span>}
    </div>
    {large && <div className="pick-large-tip">
      文件较多（{items.length.toLocaleString()} 个），为保持流畅仅预览前 {PREVIEW_LIMIT} 个；
      默认全部上传，可取消勾选排除个别文件。
    </div>}
    <div className="pick-list">
      {(large
        ? items.slice(0, PREVIEW_LIMIT).map((it, i) => ({ it, i, ui: usable.indexOf(it) }))
        : items.map((it, i) => ({ it, i, ui: usable.indexOf(it) }))
      ).map(({ it, i, ui }) => {
        // 大批量时预览行传 usable 内下标给排除集；小批量用 items 原始下标给 checked 集
        const chosen = large ? (ui >= 0 && !excluded.has(ui)) : (!it.bad && checked.has(i))
        return <label className={'pick-row' + (it.bad ? ' skip' : '')} key={i}>
          <input type="checkbox" className="pick-cb" disabled={it.bad}
            checked={chosen}
            onChange={e => {
              if (large) toggleOne(ui, e.target.checked)
              else {
                const next = new Set(checked)
                if (e.target.checked) next.add(i); else next.delete(i)
                setChecked(next)
              }
            }} />
          <span className="pick-name" title={it.name}>{it.name}</span>
          <span className="pick-size">{fmtSize(it.size)}</span>
          <span className={'pick-tag' + (it.bad ? ' err' : ' ok')}>
            {!it.supported ? '格式不支持' : it.oversize ? '超过单文件上限' : '就绪'}
          </span>
        </label>
      })}
      {large && items.length > PREVIEW_LIMIT &&
        <div className="pick-more">… 其余 {(items.length - PREVIEW_LIMIT).toLocaleString()} 个不再逐条显示</div>}
    </div>
    <label className="pick-scope" title="勾选后，本部门及其下级组织都能检索到这些文档">
      <input type="checkbox" checked={subtree} onChange={e => setSubtree(e.target.checked)} />
      含下级部门可见（默认仅本部门 + 上级）
    </label>
  </WbModal>
}
