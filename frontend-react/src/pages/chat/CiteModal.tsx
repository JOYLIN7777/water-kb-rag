/** 引用片段弹框：按文档分组展示回答引用的全部片段。 */
import WbModal from '@/components/WbModal'
import { groupCites } from '@/lib/chatFormat'
import type { CiteSource } from '@/types'

export default function CiteModal({ sources, onClose, onShowChunk }: {
  sources: CiteSource[] | null
  onClose: () => void
  onShowChunk: (fileName: string, index: number) => void
}) {
  const list = sources || []
  const groups = groupCites(list)
  return (
    <WbModal size="chunk" title={`引用来源 · ${groups.length} 文档 / ${list.length} 片段`}
      open={!!sources} okText="关闭" cancelText={null}
      onOk={onClose} onCancel={onClose}>
      <div className="cite-modal">
        {groups.map((g, k) => <div className="cite-modal-group" key={k}>
          <div className="cite-modal-doc"><span className="cite-num">{k + 1}</span>{g.name}
            <span className="cite-modal-count">{g.segs.length} 段</span></div>
          {g.segs.map((s, j) => <div className="cite-modal-seg" key={j}
            role="button" tabIndex={0} title="点击查看该段原文全文"
            onClick={() => onShowChunk(String(s.fileName || g.name), Number(s.chunkIndex || 0))}
            onKeyDown={e => {
              if (e.key === 'Enter' || e.key === ' ') {
                e.preventDefault()
                onShowChunk(String(s.fileName || g.name), Number(s.chunkIndex || 0))
              }
            }}>
            <span className="cite-seg-no">第{Number(s.chunkIndex || 0) + 1}段</span>
            <span className="cite-modal-preview">{s.preview || ''}</span>
          </div>)}
        </div>)}
      </div>
    </WbModal>
  )
}
