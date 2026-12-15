/** TipTap 行内图片 chip 的 React NodeView：▧ 文件名 ×，悬浮弹出预览 */
import { NodeViewWrapper, type NodeViewProps } from '@tiptap/react'

interface ChipOptions {
  onRemove?: (url: string, name: string) => void
  onPreview?: (el: HTMLElement, url: string, name: string) => void
  hidePreview?: () => void
}

export default function ImageChipView(props: NodeViewProps & ChipOptions) {
  const { node, getPos, editor, onRemove, onPreview, hidePreview } = props
  const url = node.attrs.url as string
  const name = node.attrs.name as string
  return (
    // as="span"：inline atom node 必须是行内元素，光标才会落在 chip 外部而非内部
    <NodeViewWrapper className="image-chip-node" as="span" contentEditable={false}>
      {/* 内部每个元素都显式 contentEditable=false：否则光标会跳进 chip 里的文字节点（TipTap 文档明确说明） */}
      <span className="inline-img-chip" contentEditable={false}
        onMouseEnter={e => onPreview?.(e.currentTarget, url, name)}
        onMouseLeave={() => hidePreview?.()}>
        <span className="attach-chip-label" contentEditable={false}>
          <span className="attach-chip-icon" contentEditable={false}>▧</span>
          <span className="attach-chip-name" contentEditable={false}>{name}</span>
          <button type="button" className="attach-chip-remove" contentEditable={false} title="移除" aria-label={`移除图片 ${name}`} onClick={e => {
            e.stopPropagation()
            // 顺序很重要：先删文档节点（文档树是唯一数据源，onUpdate 会把文字/图片同步给界面），
            // 再通知外层清理名字占用。反过来先改 state 会让同步读到"还没删"的旧文档。
            const pos = getPos()
            editor.commands.deleteRange({ from: pos, to: pos + node.nodeSize })
            onRemove?.(url, name)
          }}>×</button>
        </span>
      </span>
    </NodeViewWrapper>
  )
}
