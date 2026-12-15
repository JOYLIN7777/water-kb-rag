/** 我的记忆弹框：查看、新增、修改、删除用户长期记忆。 */
import { useState } from 'react'
import { message } from 'antd'
import WbModal from '@/components/WbModal'
import { memoryApi, type UserMemory } from '@/api'
import { errMsg } from '@/lib/error'

export default function MemoryModal({
  open, memories, error, onClose, onRefresh
}: {
  open: boolean
  memories: UserMemory[]
  error: string
  onClose: () => void
  onRefresh: () => void
}) {
  const [editId, setEditId] = useState<number | null>(null)
  const [editText, setEditText] = useState('')
  const [newText, setNewText] = useState('')

  const close = () => { setEditId(null); onClose() }

  function add() {
    const text = newText.trim()
    if (!text) { message.warning('请先输入内容'); return }
    void memoryApi.add(text).then(r => {
      message.success(r.message)
      setNewText('')
      onRefresh()
    }).catch(e => message.error('添加失败：' + errMsg(e)))
  }

  function save(id: number) {
    const text = editText.trim()
    if (!text) { message.warning('内容不能为空'); return }
    void memoryApi.update(id, text).then(r => {
      if (r.success) { message.success('已修改'); setEditId(null); onRefresh() }
      else message.error('修改失败')
    }).catch(e => message.error('修改失败：' + errMsg(e)))
  }

  function remove(id: number) {
    void memoryApi.remove(id).then(() => { message.success('已删除'); onRefresh() })
      .catch(e => message.error('删除失败：' + errMsg(e)))
  }

  return (
    <WbModal size="chunk" title="我的记忆 · 让助手长期记住的要求"
      open={open} okText="关闭" cancelText={null}
      onOk={close} onCancel={close}>
      <div className="memory-modal">
        <div className="memory-tip">在问答里说「记住：……」助手会自动写入；也可以在这里手动添加或修改。记忆只对你生效，跨会话保留。
          <button className="memory-refresh" title="重新加载" aria-label="重新加载记忆" onClick={onRefresh}>↻ 刷新</button>
        </div>
        {error && <div className="memory-error">{error}</div>}
        <div className="memory-add">
          <input id="memory-new" placeholder="输入要让助手记住的要求，回车添加" value={newText}
            onChange={e => setNewText(e.target.value)}
            onKeyDown={e => { if (e.key === 'Enter') add() }} />
          <button className="btn btn-sm primary-btn" onClick={add}>添加</button>
        </div>
        {memories.length === 0
          ? <div className="memory-empty">还没有记住任何要求。在问答里说「记住：以后回答都要……」试试。</div>
          : <div className="memory-list">{memories.map(m => <div className="memory-item" key={m.id}>
            {editId === m.id ? <>
              <input className="memory-edit-input" value={editText}
                aria-label="编辑记忆内容"
                onChange={e => setEditText(e.target.value)}
                onKeyDown={e => {
                  if (e.key === 'Enter') save(m.id)
                  else if (e.key === 'Escape') setEditId(null)
                }} />
              <button className="memory-edit-save" title="保存(Enter)" onClick={() => save(m.id)}>保存</button>
            </> : <>
              <span className="memory-text">{m.content}</span>
              <button className="memory-edit" title="编辑" aria-label="编辑这条记忆"
                onClick={() => { setEditId(m.id); setEditText(m.content) }}>✎</button>
              <button className="memory-del" title="删除这条记忆" aria-label="删除这条记忆"
                onClick={() => remove(m.id)}>×</button>
            </>}
          </div>)}</div>}
      </div>
    </WbModal>
  )
}
