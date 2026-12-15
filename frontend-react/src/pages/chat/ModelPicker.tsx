/** 模型选择器：上下文用量圆环 + 模型下拉 + 详情浮层（含上下文窗口档位）。 */
import { useEffect, useRef, useState } from 'react'
import { message } from 'antd'
import { safeSet } from '@/lib/storage'
import { formatWindow } from '@/lib/contextWindow'
import { errMsg } from '@/lib/error'
import ContextRing from './ContextRing'

export interface ChatModelOption {
  id: number; name: string; model?: string; active?: boolean
  contextWindow?: number; contextWindows?: string
}

interface WindowPref { contextWindow: number; contextWindows: number[] }

export default function ModelPicker({
  chatModels, modelId, onModelChange, activeModel,
  myCtx, myCtxByModel, loadWindowPref, saveModelWindow,
  ctxPct, ctxUsed, ctxWindow, ctxBreakdown, ctxSteps
}: {
  chatModels: ChatModelOption[]
  modelId: number | null
  onModelChange: (id: number | null) => void
  activeModel?: ChatModelOption
  myCtx: WindowPref | null
  myCtxByModel: Record<string, WindowPref>
  loadWindowPref: (id?: number | null) => void
  saveModelWindow: (modelId: number, target: number) => Promise<void>
  ctxPct: number
  ctxUsed: number
  ctxWindow: number
  ctxBreakdown: Record<string, number>
  ctxSteps: number[]
}) {
  const [ctxOpen, setCtxOpen] = useState(false)
  const [modelOpen, setModelOpen] = useState(false)
  const [hoverModel, setHoverModel] = useState<ChatModelOption | null>(null)
  // 三级菜单：点击模型详情里的「上下文窗口」后展开档位列表
  const [ctxLevel3, setCtxLevel3] = useState(false)
  const [detailPos, setDetailPos] = useState<{ left: number; top: number } | null>(null)
  const ctxRef = useRef<HTMLSpanElement>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)

  // 点圆环外部收起用量浮窗
  useEffect(() => {
    if (!ctxOpen) return
    const onDown = (e: MouseEvent) => {
      if (ctxRef.current && !ctxRef.current.contains(e.target as Node)) setCtxOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [ctxOpen])

  // 自绘模型浮层：点击浮层与触发器以外区域时自动收起
  useEffect(() => {
    if (!modelOpen) return
    const onDown = (e: MouseEvent) => {
      const t = e.target as HTMLElement
      if (t.closest('.model-menu, .model-detail-float, .model-pick')) return
      setModelOpen(false); setHoverModel(null); setCtxLevel3(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [modelOpen])

  // 某个对话模型允许的窗口档位（来自模型设置里勾选的档位，空数组表示未配置）
  const windowsOf = (m: { contextWindows?: string } | null | undefined): number[] => {
    try {
      const parsed: unknown = JSON.parse(m?.contextWindows || '[]')
      return Array.isArray(parsed) ? parsed.filter((n): n is number => typeof n === 'number' && n > 0) : []
    } catch {
      return []
    }
  }
  // 某个模型实际生效的窗口：该模型的用户偏好在允许档位内才采用，否则用该模型自己的默认值
  const effectiveWindowOf = (m: { id?: number; contextWindow?: number; contextWindows?: string } | null | undefined): number => {
    const allowed = windowsOf(m)
    const pref = myCtxByModel[m?.id ? String(m.id) : 'active']?.contextWindow
    if (pref && pref > 0 && (!allowed.length || allowed.includes(pref))) return pref
    const own = Number(m?.contextWindow || 0)
    return own > 0 ? own : 128000
  }

  /** 圆环滑杆提交：调用接口并提示结果 */
  async function selectCtxWindow(target: number) {
    if (!activeModel?.id) return
    try {
      await saveModelWindow(activeModel.id, target)
      message.success('已设为 ' + formatWindow(target))
    } catch (err: unknown) {
      message.error('调整失败：' + errMsg(err))
    }
  }

  return (
    <span className="model-pick-slot">
      {/* 上下文用量圆环：紧贴模型选择左侧 */}
      <ContextRing wrapRef={ctxRef} open={ctxOpen} onToggle={() => setCtxOpen(v => !v)}
        pct={ctxPct} used={ctxUsed} windowSize={ctxWindow} breakdown={ctxBreakdown}
        steps={ctxSteps} activeModelId={activeModel?.id} onSelectWindow={selectCtxWindow} />
      <button type="button" className="model-pick" title="选择本次回答使用的对话模型"
        disabled={chatModels.length === 0} ref={triggerRef}
        onClick={() => {
          const next = !modelOpen
          setModelOpen(next)
          if (!next) { setHoverModel(null); setCtxLevel3(false); return }
          requestAnimationFrame(() => {
            const el = triggerRef.current
            if (el) { const r = el.getBoundingClientRect(); setDetailPos({ left: r.left, top: r.top - 4 }) }
          })
        }}>
        {activeModel?.name || '默认模型'} <span className="model-pick-caret">⌄</span>
      </button>

      {modelOpen && <div className="model-menu" style={detailPos ? { left: detailPos.left, top: detailPos.top } : undefined}>
        <div className="model-menu-list">
          {[{ id: 0, name: '默认模型', contextWindow: activeModel?.contextWindow || 128000, contextWindows: activeModel?.contextWindows }, ...chatModels].map(m => {
            return <div key={m.id} className={'model-menu-item' + ((modelId || 0) === m.id ? ' on' : '') + (hoverModel?.id === m.id ? ' hover' : '')}
              onMouseMove={() => {
                if (hoverModel?.id !== m.id) {
                  setHoverModel(m)
                  setCtxLevel3(false)
                  // 悬停即预取该模型的偏好，卡片与档位才不会显示成别的模型的值
                  if (m.id) loadWindowPref(m.id)
                }
              }}
              onClick={() => {
                onModelChange(m.id || null)
                safeSet('wrk_chat_model', m.id ? String(m.id) : '')
                setModelOpen(false)
              }}>
              <span className="model-option-name">{m.name}</span>
              <span className="model-option-ctx">{formatWindow(effectiveWindowOf(m))}</span>
            </div>
          })}
        </div>
      </div>}

      {hoverModel && modelOpen && <div className="model-detail-float" style={detailPos ? { left: detailPos.left + 231, top: detailPos.top } : undefined}>
        <div className="model-menu-detail">
          <b>{hoverModel.name}</b>
          <div className="model-detail-row" onMouseEnter={() => { if (hoverModel.id) setCtxLevel3(true) }}>
            <span>上下文窗口</span>
            <span className="model-detail-value">
              {formatWindow(effectiveWindowOf(hoverModel))}{hoverModel.id ? ' ›' : ''}
            </span>
          </div>
          {!hoverModel.id && <div className="model-detail-hint">默认模型跟随当前激活模型，如需调整请直接修改对应模型。</div>}
          {ctxLevel3
            ? <div className="model-ctx-level3" onClick={e => e.stopPropagation()}>
              {(windowsOf(hoverModel).length ? windowsOf(hoverModel)
                : (myCtx?.contextWindows?.length ? myCtx.contextWindows : [effectiveWindowOf(hoverModel)])).map(n =>
                <div key={n} className={'model-ctx-option' + (effectiveWindowOf(hoverModel) === n ? ' on' : '')}
                  onClick={() => {
                    const mid = hoverModel.id
                    if (mid) {
                      void saveModelWindow(mid, n).then(() => {
                        setHoverModel(prev => prev ? { ...prev, contextWindow: n } : prev)
                        message.success('上下文窗口已更新')
                      }).catch((err: unknown) => message.error('更新失败：' + errMsg(err)))
                    }
                    setCtxLevel3(false)
                  }}>
                  {formatWindow(n)}
                  {effectiveWindowOf(hoverModel) === n && <span>✓</span>}
                </div>)}
            </div>
            : null}
          <div className="model-detail-hint">本轮已用 {ctxPct}%，点击上下文窗口可调整。</div>
        </div>
      </div>}
    </span>
  )
}
