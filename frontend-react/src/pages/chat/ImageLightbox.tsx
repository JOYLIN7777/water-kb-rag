/** 图片灯箱：点击聊天图片放大查看，多图可左右切换。 */
export interface LightboxState { list: string[]; index: number }

export default function ImageLightbox({ state, onChange }: {
  state: LightboxState | null
  onChange: (next: LightboxState | null) => void
}) {
  if (!state) return null
  const { list, index } = state
  return (
    <div className="img-lightbox" role="dialog" aria-modal="true" aria-label="图片放大查看"
      onClick={() => onChange(null)}>
      {list.length > 1 && <button className="img-lightbox-nav prev" aria-label="上一张" onClick={e => {
        e.stopPropagation()
        onChange({ ...state, index: (index - 1 + list.length) % list.length })
      }}>‹</button>}
      <img src={list[index]} alt="放大查看" onClick={e => e.stopPropagation()} />
      {list.length > 1 && <button className="img-lightbox-nav next" aria-label="下一张" onClick={e => {
        e.stopPropagation()
        onChange({ ...state, index: (index + 1) % list.length })
      }}>›</button>}
      <span className="img-lightbox-hint">
        {list.length > 1 ? `${index + 1} / ${list.length} · ` : ''}点击空白处关闭
      </span>
    </div>
  )
}
