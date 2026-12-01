/** 后台-SQL工具与数据源：固定SQL工具(增删改+启停+预检) + 数据源配置(mock/jdbc/http) + 表名白名单勾选 */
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

const EMPTY_TOOL = {
  name: '', description: '', paramsJson: '[{"name":"station","desc":"站点名称","required":true}]',
  sqlTemplate: '', enabled: true
}
const EMPTY_DS: Datasource = { sourceType: 'mock', configJson: '{}', schemaText: '', allowedTables: '', maxRows: 200 }

export default function SqlToolsPanel() {
  const [tools, setTools] = useState<SqlTool[]>([])
  const [ds, setDs] = useState<Datasource>({ ...EMPTY_DS })
  const [allTables, setAllTables] = useState<string[]>([])
  const [tablesSource, setTablesSource] = useState('')
  const [loadingTables, setLoadingTables] = useState(false)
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
  useEffect(() => { void load(); void loadTables() }, [])

  async function loadTables() {
    setLoadingTables(true)
    try {
      const j = await http.get<{ source: string; tables: string[]; message?: string }>('/api/sql-tools/tables')
      setAllTables(Array.isArray(j?.tables) ? j.tables : [])
      setTablesSource(j?.source || '')
      if (j?.message) message.warning(j.message)
    } catch (e: unknown) { message.error('读取表列表失败：' + (errMsg(e) || '')) }
    finally { setLoadingTables(false) }
  }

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
      const v = await http.post<{ ok: boolean; message: string }>('/api/sql-tools/validate', body)
      if (!v.ok) { message.error('SQL 模板不合法：' + v.message); return }
      if (editing) await http.put(`/api/sql-tools/${editing.id}`, body)
      else await http.post('/api/sql-tools', body)
      message.success('已保存'); setOpen(false); await load()
    } catch (e: unknown) { message.error(errMsg(e) || '保存失败') }
  }

  async function toggle(t: SqlTool) {
    try { await http.put(`/api/sql-tools/${t.id}`, { ...t, enabled: !t.enabled }); await load() }
    catch (e: unknown) { message.error(errMsg(e) || '操作失败') }
  }

  async function remove(t: SqlTool) {
    if (!await confirmDialog({ title: `确定删除固定 SQL 工具「${t.name}」？`, danger: true })) return
    try { await http.delete(`/api/sql-tools/${t.id}`); message.success('已删除'); await load() }
    catch (e: unknown) { message.error(errMsg(e) || '删除失败') }
  }

  async function saveDs() {
    try {
      await http.put('/api/sql-tools/datasource', ds)
      message.success('数据源配置已保存（数据源类型切换需重启生效）')
      await load()
    } catch (e: unknown) { message.error(errMsg(e) || '保存失败') }
  }

  // 后端字段可能缺失/NULL：必须兜底空串，否则 .split 抛错导致整个面板白屏
  const selectedTables = String(ds.allowedTables || '').split(',').map(s => s.trim()).filter(Boolean)
  function toggleTable(name: string, on: boolean) {
    const next = on ? [...selectedTables, name] : selectedTables.filter(t => t !== name)
    setDs({ ...ds, allowedTables: next.join(',') })
  }

  return <>
    <div className="page-head"><h1 className="page-title">SQL工具与数据源</h1>
      <p className="page-desc">配置固定 SQL 查询工具与水文数据源，让问答助手能查询真实水位、流量等实测与预报数据。</p></div>
    <div className="intro">
      固定 SQL 工具在问答时<b>优先于</b>通用 Text2SQL 调用，SQL 模板用 <code>${'{param}'}</code> 占位，保存前自动做只读校验。
      所有查询均受后端安全闸门约束：仅允许 SELECT、表名白名单、强制行数上限，连库账号请使用只读账号。
    </div>
    {err && <div className="msg err show">{err}</div>}

    <div className="grid">
      <div className="card">
        <div className="card-head"><h3>固定 SQL 工具</h3>
          <button className="primary-btn" onClick={openCreate}>＋ 新增工具</button></div>
        {tools.length === 0
          ? <div className="hint">暂无固定 SQL 工具，点「新增工具」创建一个，例如按站点查询最新水位。</div>
          : <table className="data-table">
            <thead><tr><th>名称</th><th>说明</th><th>参数</th><th>SQL 模板</th><th>状态</th><th>操作</th></tr></thead>
            <tbody>{tools.map(t => <tr key={t.id}>
              <td className="name">{t.name}</td>
              <td title={t.description}>{t.description || '—'}</td>
              <td>{(() => { try { return (JSON.parse(t.paramsJson || '[]') as Param[]).map(p => p.name).join('、') || '—' } catch { return '—' } })()}</td>
              <td className="sql-preview" title={t.sqlTemplate}>{t.sqlTemplate.slice(0, 50)}{t.sqlTemplate.length > 50 ? '…' : ''}</td>
              <td><span className={'tag ' + (t.enabled ? '' : 'off')}>{t.enabled ? '启用' : '停用'}</span></td>
              <td><div className="tool-ops">
                <button className="btn btn-xs" onClick={() => openEdit(t)}>编辑</button>
                <button className="btn btn-xs" onClick={() => void toggle(t)}>{t.enabled ? '停用' : '启用'}</button>
                <button className="btn btn-xs" onClick={() => void remove(t)}>删除</button>
              </div></td>
            </tr>)}</tbody>
          </table>}
      </div>

      <div className="card">
        <div className="card-head"><h3>数据源配置</h3></div>
        <div className="row">
          <div className="field"><label>数据源类型</label>
            <select value={ds.sourceType} onChange={e => setDs({ ...ds, sourceType: e.target.value })}>
              <option value="mock">mock（占位数据）</option>
              <option value="jdbc">jdbc（直连水文库）</option>
              <option value="http">http（业务接口）</option>
            </select></div>
          <div className="field"><label>最大返回行数</label>
            <input type="number" min={1} max={2000} value={ds.maxRows}
              onChange={e => setDs({ ...ds, maxRows: Number(e.target.value) || 200 })} /></div>
        </div>
        <div className="hint">
          jdbc 直连的连接信息走服务端环境变量 WATER_DB_URL / WATER_DB_USER / WATER_DB_PASSWORD（只读账号），
          下方的连接信息 JSON 供 http 模式或演示用；密码/令牌回显为 ****** 表示保持原值。
        </div>
        <div className="field"><label>连接信息（JSON）</label>
          <textarea rows={4} value={ds.configJson} onChange={e => setDs({ ...ds, configJson: e.target.value })}
            placeholder={'http: {"url":"http://host/api/query","token":"..."}'} /></div>
        <div className="field"><label>表结构说明（供模型生成 SQL 时参考）</label>
          <textarea rows={3} value={ds.schemaText} onChange={e => setDs({ ...ds, schemaText: e.target.value })}
            placeholder="st_hdm_r(stcd VARCHAR, level NUMERIC, flow NUMERIC, ts TIMESTAMP) 站点水位流量实测" /></div>

        <div className="field">
          <label>表名白名单（勾选允许查询的表，模型只能查这些表）</label>
          <div className="table-check-toolbar">
            <span className="hint" style={{ margin: 0 }}>来源：{tablesSource || '—'} · 已选 {selectedTables.length} 张</span>
            <button className="btn btn-sm" onClick={() => void loadTables()} disabled={loadingTables}>
              {loadingTables ? '读取中…' : '刷新表列表'}</button>
          </div>
          {allTables.length === 0
            ? <div className="hint">未读取到表。切换到 jdbc/http 数据源并配置连接信息后，点「刷新表列表」从数据库读取。</div>
            : <div className="table-check-grid">
              {allTables.map(name => <label className="table-check-item" key={name}>
                <input type="checkbox" checked={selectedTables.includes(name)}
                  onChange={e => toggleTable(name, e.target.checked)} />
                <span>{name}</span>
              </label>)}
            </div>}
        </div>
        <button className="primary-btn" onClick={() => void saveDs()}>保存配置</button>
        <div className="hint">连接信息、表结构、白名单、行数保存后立即生效；数据源类型切换需重启问答服务。</div>
      </div>
    </div>

    <WbModal open={open} title={editing ? '编辑固定 SQL 工具' : '新增固定 SQL 工具'}
      okText="保存" cancelText="取消" onCancel={() => setOpen(false)} onOk={() => void save()}>
      <div className="row">
        <div className="field"><label><span className="req">*</span>工具名称</label>
          <input value={form.name} onChange={e => setForm({ ...form, name: e.target.value })} placeholder="查询水库最新水位" /></div>
        <div className="field"><label>说明</label>
          <input value={form.description} onChange={e => setForm({ ...form, description: e.target.value })} placeholder="按站点查询最新水位和流量" /></div>
      </div>
      <div className="field"><label>参数定义（JSON 数组）</label>
        <textarea rows={3} value={form.paramsJson} onChange={e => setForm({ ...form, paramsJson: e.target.value })} /></div>
      <div className="field"><label><span className="req">*</span>SQL 模板（用 ${'{param}'} 占位）</label>
        <textarea rows={5} value={form.sqlTemplate} onChange={e => setForm({ ...form, sqlTemplate: e.target.value })}
          placeholder="SELECT level, flow, ts FROM st_hdm_r WHERE stcd = ${'${station}'} ORDER BY ts DESC LIMIT 1" /></div>
      <div className="field"><label className="field-check"><input type="checkbox" checked={form.enabled !== false}
        onChange={e => setForm({ ...form, enabled: e.target.checked })} />启用</label></div>
    </WbModal>
  </>
}
