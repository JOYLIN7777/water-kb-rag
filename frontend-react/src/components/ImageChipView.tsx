/** TipTap 行内图片 chip 的 React 视图：▧ 文件名 ×，悬浮弹出预览 */
interface Props {
  name: string
  onRemove: () => void
  onPreview: (el: HTMLElement) => void
  onLeave: () => void
}

export default function ImageChipView({ name, onRemove, onPreview, onLeave }: Props) {
  return (
    <span className="inline-img-chip"
      onMouseEnter={e => onPreview(e.currentTarget)}
      onMouseLeave={onLeave}>
      <span className="attach-chip-label">
        <span className="attach-chip-icon">▧</span>
        <span className="attach-chip-name">{name}</span>
        <button type="button" className="attach-chip-remove" title="移除" onClick={e => {
          e.stopPropagation()
          onRemove()
        }}>×</button>
      </span>
    </span>
  )
}
