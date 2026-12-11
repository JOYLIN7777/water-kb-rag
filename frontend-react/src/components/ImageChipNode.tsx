/**
 * TipTap 行内图片 chip 节点：让图片像文字一样嵌在输入区任意位置。
 * 用 TipTap 官方 ReactNodeViewRenderer 渲染（非手写 DOM），光标边界/退格/Ctrl+Z 由 ProseMirror 内核原生管理。
 */
import { Node, mergeAttributes } from '@tiptap/core'
import { ReactNodeViewRenderer, type ReactNodeViewProps } from '@tiptap/react'
import ImageChipView from './ImageChipView'

export interface ImageChipOptions {
  onRemove?: (url: string, name: string) => void
  onPreview?: (el: HTMLElement, url: string, name: string) => void
  hidePreview?: () => void
}

export const ImageChip = Node.create<ImageChipOptions>({
  name: 'imageChip',
  group: 'inline',
  inline: true,
  atom: true,          // 整体作为不可编辑单元：光标跳过它、退格整体删除、Ctrl+Z 可撤回
  selectable: true,

  addOptions() {
    return { onRemove: undefined, onPreview: undefined, hidePreview: undefined }
  },

  addAttributes() {
    return {
      url: { default: '' },
      name: { default: '' }
    }
  },

  parseHTML() {
    return [{ tag: 'span[data-type="image-chip"]' }]
  },

  renderHTML({ HTMLAttributes }) {
    return ['span', mergeAttributes({ 'data-type': 'image-chip' }, HTMLAttributes)]
  },

  addNodeView() {
    // 官方 React NodeView：把本扩展的回调用闭包注入组件（ReactNodeViewRenderer 不自动传 extension options）
    const { onRemove, onPreview, hidePreview } = this.options
    const Wrapped = (props: ReactNodeViewProps) => (
      <ImageChipView {...props} onRemove={onRemove} onPreview={onPreview} hidePreview={hidePreview} />
    )
    return ReactNodeViewRenderer(Wrapped)
  }
})
