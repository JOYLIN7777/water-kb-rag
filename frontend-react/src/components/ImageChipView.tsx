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
      <span className="inline-img-chip"
        onMouseEnter={e => onPreview?.(e.currentTarget, url, name)}
        onMouseLeave={() => hidePreview?.()}>
        <span className="attach-chip-label">
          <span className="attach-chip-icon">▧</span>
          <span className="attach-chip-name">{name}</span>
          <button type="button" className="attach-chip-remove" title="移除" onClick={e => {
            e.stopPropagation()
            onRemove?.(url, name)
            // 用 ProseMirror 官方 deleteNode（NodeViewProps 提供），保证文档树与 undo 正确
            const pos = getPos()
            editor.commands.deleteRange({ from: pos, to: pos + node.nodeSize })
          }}>×</button>
        </span>
      </span>
    </NodeViewWrapper>
  )
}
