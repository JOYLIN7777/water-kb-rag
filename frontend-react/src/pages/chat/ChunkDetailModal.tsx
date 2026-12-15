/** 引用原文详情弹框：展示指定片段的完整内容。 */
import WbModal from '@/components/WbModal'

export interface ChunkDetail { fileName: string; index: number; content: string }

export default function ChunkDetailModal({ detail, onClose }: {
  detail: ChunkDetail | null
  onClose: () => void
}) {
  return (
    <WbModal size="chunk"
      title={detail ? `原文详情 · ${detail.fileName} · 第${detail.index + 1}段` : '原文详情'}
      open={!!detail} okText="关闭" cancelText={null}
      onOk={onClose} onCancel={onClose}>
      <div className="chunk-detail-text">{detail?.content || '正在读取原文…'}</div>
    </WbModal>
  )
}
