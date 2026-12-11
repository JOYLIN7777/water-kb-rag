/**
 * TipTap 行内图片 chip 节点：让图片像文字一样嵌在输入区任意位置。
 * 用成熟编辑器内核(ProseMirror)管理文档树，光标/Ctrl+Z/删除全部原生正确，
 * 不再手写 contenteditable DOM 操作（那套方案导致 undo 失效、光标乱、删除要退两次）。
 */
import { Node, mergeAttributes } from '@tiptap/core'
import type { NodeViewRendererProps } from '@tiptap/react'
import { createRoot, type Root } from 'react-dom/client'
import ImageChipView from './ImageChipView'

/** 图片删除/预览回调：通知外层同步图片列表、悬浮预览 */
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
    return (props: NodeViewRendererProps) => {
      // 用 React 渲染 chip（带删除按钮、悬浮预览），TipTap 负责文档树里的位置/undo/删除
      const host = document.createElement('span')
      host.className = 'image-chip-node'
      host.contentEditable = 'false'
      const root: Root = createRoot(host)
      root.render(
        <ImageChipView
          name={props.node.attrs.name as string}
          onRemove={() => {
            this.options.onRemove?.(props.node.attrs.url, props.node.attrs.name)
            const pos = props.getPos()
            props.editor.commands.deleteRange({ from: pos, to: pos + props.node.nodeSize })
          }}
          onPreview={(el) => this.options.onPreview?.(el, props.node.attrs.url, props.node.attrs.name)}
          onLeave={() => this.options.hidePreview?.()}
        />
      )
      return {
        dom: host,
        destroy: () => root.unmount()
      }
    }
  }
})
