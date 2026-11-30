/** 后台-SQL工具与数据源：固定SQL工具(增删改+启停+预检) + 数据源配置(mock/jdbc/http) */
import { useEffect, useState } from 'react'
import { message } from 'antd'
import WbModal from '@/components/WbModal'
import { confirmDialog } from '@/lib/ui'
import { http } from '@/api/http'
import { errMsg } from '@/lib/error'
import '@/styles/admin.css'

interface SqlTool {
  id: number; name: string; description: string; paramsJson: string; sqlTemplate: string; enabled: boolean
}
interface Datasource {
  sourceType: string; configJson: string; schemaText: string; allowedTables: string; maxRows: number
}
interface Param { name: string; desc: string; required: boolean }

const EMPTY_TOOL = { name: '', description: '', paramsJson: '[{"name":"station","desc":"站点名称","required":true}]', sqlTemplate: '', enabled: true }
const EMPTY_DS: Datasource = { sourceType: 'mock', configJson: '{}', schemaText: '', allowedTables: '', maxRows: 200 }

export default function SqlToolsPanel() {
  const [tools, setTools] = useState<SqlTool[]>([])
  const [ds, setDs] = useState<Datasource>({ ...EMPTY_DS })
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<SqlTool | null>(null)
  const [form, setForm] = useState({ ...EMPTY_TOOL })
  const [err, setErr] = useState('')

  async function load() {
    try {
      const [t, d] = await Promise.all([
        http.get<SqlTool[]>('/api/sql-tools'),
        http.get<Datasource>('/api/sql-tools/datasource')
      ])
      setTools(Array.isArray(t) ? t : [])
      setDs(d || { ...EMPTY_DS })
      setErr('')
    } catch (e: unknown) { setErr(errMsg(e) || '加载失败') }
  }
  useEffect(() => { void load() }, [])

  function openCreate() { setEditing(null); setForm({ ...EMPTY_TOOL }); setOpen(true) }
  function openEdit(t: SqlTool) {
    setEditing(t)
    setForm({ name: t.name, description: t.description, paramsJson: t.paramsJson,
      sqlTemplate: t.sqlTemplate, enabled: t.enabled })
    setOpen(true)
  }

  async function save() {
    if (!form.name.trim() || !form.sqlTemplate.trim()) { message.error('工具名称和 SQL 模板都要填写'); return }
    let params: Param[] = []
    try { params = JSON.parse(form.paramsJson || '[]') }
    catch { message.error('参数定义不是合法 JSON'); return }
    const body = { ...form, paramsJson: JSON.stringify(params), enabled: form.enabled !== false }
    try {
      // 先预检 SQL 模板合法性
      const v = await http.post<{ ok: boolean; message: string }>('/api/sql-tools/validate', body)
      if (!v.ok) { message.error('SQL 模板不合法：' + v.message); return }
      if (editing) await http.put(`/api/sql-tools/${editing.id}`, body)
      else await http.post('/api/sql-tools', body)
      message.success('已保存'); setOpen(false); await load()
    } catch (e: unknown) { message.error(errMsg(e) || '保存失败') }
  }

  async function toggle(t: SqlTool) {
    try {
      await http.put(`/api/sql-tools/${t.id}`, { ...t, enabled: !t.enabled })
      await load()
    } catch (e: unknown) { message.error(errMsg(e) || '操作失败') }
  }

  async function remove(t: SqlTool) {
    if (!await confirmDialog({ title: `确定删除固定 SQL 工具「${t.name}」？`, danger: true })) return
    try { await http.delete(`/api/sql-tools/${t.id}`); message.success('已删除'); await load() }
    catch (e: unknown) { message.error(errMsg(e) || '删除失败') }
  }

  async function saveDs() {
    try {
      await http.put('/api/sql-tools/datasource', ds)
      message.success('数据源配置已保存（重启问答服务后生效）')
      await load()
    } catch (e: unknown) { message.error(errMsg(e) || '保存失败') }
  }

  return <div className="sqltools-panel">
    {err && <div className="alert err">{err}</div>}

    <section className="admin-card">
      <div className="card-head"><h3>固定 SQL 工具</h3>
        <button className="btn btn-sm primary" onClick={openCreate}>+ 新增工具</button></div>
      <p className="hint">后台配置的固定查询工具，问答时<b>优先于</b>通用 Text2SQL 调用。SQL 模板用 <code>${'{param}'}</code> 占位，保存前自动做只读校验。</p>
      {tools.length === 0 ? <div className="empty">暂无固定 SQL 工具，点右上角新增</div> :
        <table className="data-table">
          <thead><tr><th>名称</th><th>说明</th><th>参数</th><th>SQL 模板</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>{tools.map(t => <tr key={t.id}>
            <td>{t.name}</td><td title={t.description}>{t.description || '—'}</td>
            <td>{(() => { try { return (JSON.parse(t.paramsJson || '[]') as Param[]).map(p => p.name).join('、') || '—' } catch { return '—' } })()}</td>
            <td className="sql-preview" title={t.sqlTemplate}>{t.sqlTemplate.slice(0, 60)}{t.sqlTemplate.length > 60 ? '…' : ''}</td>
            <td><span className={'tag ' + (t.enabled ? 'ok' : 'muted')}>{t.enabled ? '启用' : '停用'}</span></td>
            <td><button className="btn btn-xs" onClick={() => openEdit(t)}>编辑</button>
              <button className="btn btn-xs" onClick={() => void toggle(t)}>{t.enabled ? '停用' : '启用'}</button>
              <button className="btn btn-xs danger" onClick={() => void remove(t)}>删除</button></td>
          </tr>)}</tbody>
        </table>}
    </section>

    <section className="admin-card">
      <div className="card-head"><h3>数据源配置</h3></div>
      <p className="hint">选择水文数据来源。<b>jdbc</b> 直连水文库（连接信息走服务端环境变量 WATER_DB_*，只读账号）；<b>http</b> 调业务查询接口；<b>mock</b> 为占位数据。</p>
      <div className="form-grid">
        <label>数据源类型
          <select value={ds.sourceType} onChange={e => setDs({ ...ds, sourceType: e.target.value })}>
            <option value="mock">mock（占位）</option>
            <option value="jdbc">jdbc（直连水文库）</option>
            <option value="http">http（业务接口）</option>
          </select>
        </label>
        <label>最大返回行数
          <input type="number" min={1} max={2000} value={ds.maxRows}
            onChange={e => setDs({ ...ds, maxRows: Number(e.target.value) || 200 })} />
        </label>
      </div>
      <label className="full-label">连接信息 JSON（密码/令牌留空表示保持原值，回显为 ****** 时不改）
        <textarea rows={4} value={ds.configJson}
          onChange={e => setDs({ ...ds, configJson: e.target.value })}
          placeholder={'jdbc: {"url":"jdbc:postgresql://host:5432/db","user":"ro_user","password":"..."}\nhttp: {"url":"http://host/api/query","token":"..."}'} />
      </label>
      <label className="full-label">表结构说明（供模型生成 SQL 时参考）
        <textarea rows={3} value={ds.schemaText} onChange={e => setDs({ ...ds, schemaText: e.target.value })}
          placeholder="st_hdm_r(stcd VARCHAR, level NUMERIC, flow NUMERIC, ts TIMESTAMP) 站点水位流量实测" />
      </label>
      <label className="full-label">表名白名单（逗号分隔，模型只能查这些表）
        <input value={ds.allowedTables} onChange={e => setDs({ ...ds, allowedTables: e.target.value })}
          placeholder="st_hdm_r,st_station_r" />
      </label>
      <div className="form-actions"><button className="btn primary" onClick={() => void saveDs()}>保存配置</button></div>
    </section>

    <WbModal open={open} title={editing ? '编辑固定 SQL 工具' : '新增固定 SQL 工具'}
      okText="保存" cancelText="取消" onCancel={() => setOpen(false)} onOk={() => void save()}>
      <div className="form-grid">
        <label>工具名称<input value={form.name} onChange={e => setForm({ ...form, name: e.target.value })} placeholder="查询水库最新水位" /></label>
        <label>说明<input value={form.description} onChange={e => setForm({ ...form, description: e.target.value })} placeholder="按站点查询最新水位和流量" /></label>
      </div>
      <label className="full-label">参数定义 JSON
        <textarea rows={3} value={form.paramsJson} onChange={e => setForm({ ...form, paramsJson: e.target.value })} />
      </label>
      <label className="full-label">SQL 模板（用 ${'{param}'} 占位）
        <textarea rows={5} value={form.sqlTemplate} onChange={e => setForm({ ...form, sqlTemplate: e.target.value })}
          placeholder="SELECT level, flow, ts FROM st_hdm_r WHERE stcd = ${'${station}'} ORDER BY ts DESC LIMIT 1" />
      </label>
      <label className="check-line"><input type="checkbox" checked={form.enabled !== false}
        onChange={e => setForm({ ...form, enabled: e.target.checked })} />启用</label>
    </WbModal>
  </div>
}
