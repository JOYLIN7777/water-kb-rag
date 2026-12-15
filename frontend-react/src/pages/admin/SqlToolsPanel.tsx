/** 后台-SQL工具与数据源：SQL查询模板(增删改+启停+预检) + 数据源配置(mock/jdbc/http) + 表名白名单勾选 */
import { useEffect, useState } from 'react'
import { message } from 'antd'
import WbModal from '@/components/WbModal'
import DataTable, { type DataColumn } from '@/components/admin/DataTable'
import { ErrorNotice, PageHeader } from '@/components/admin/PageHeader'
import { confirmDialog } from '@/lib/ui'
import { http } from '@/api/http'
import { useAuthStore } from '@/store/auth'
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
const EMPTY_DS: Datasource = { sourceType: 'jdbc', configJson: '{}', schemaText: '', allowedTables: '', maxRows: 200 }

export default function SqlToolsPanel() {
  const auth = useAuthStore()
  const canWrite = auth.has('sqltool:write')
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
    if (!await confirmDialog({ title: `确定删除 SQL 查询模板「${t.name}」？`, danger: true })) return
    try { await http.delete(`/api/sql-tools/${t.id}`); message.success('已删除'); await load() }
    catch (e: unknown) { message.error(errMsg(e) || '删除失败') }
  }

  async function saveDs() {
    try {
      await http.put('/api/sql-tools/datasource', ds)
      message.success('数据源配置已保存，正在读取表列表…')
      await load()
      // 保存后自动读取该数据源的表，无需再点「刷新表列表」
      await loadTables()
      setEditDs(false)
    } catch (e: unknown) { message.error(errMsg(e) || '保存失败') }
  }

  // 后端字段可能缺失/NULL：必须兜底空串，否则 .split 抛错导致整个面板白屏
  const selectedTables = String(ds.allowedTables || '').split(',').map(s => s.trim()).filter(Boolean)

  /** 连接配置：类型化字段（保存时序列化成 configJson） */
  const [cfg, setCfg] = useState<Record<string, string>>({})
  const [editDs, setEditDs] = useState(false)
  useEffect(() => {
    try { setCfg(JSON.parse(ds.configJson || '{}')) } catch { setCfg({}) }
  }, [ds.configJson])
  function setCfgField(k: string, v: string) {
    const next = { ...cfg, [k]: v }
    setCfg(next)
    setDs({ ...ds, configJson: JSON.stringify(next) })
  }

  /** 双栏穿梭 */
  const [leftSearch, setLeftSearch] = useState('')
  const [leftChecked, setLeftChecked] = useState<string[]>([])
  const [rightChecked, setRightChecked] = useState<string[]>([])
  const available = allTables.filter(t => !selectedTables.includes(t) && t.toLowerCase().includes(leftSearch.toLowerCase()))
  function moveChecked(toRight: boolean) {
    const names = toRight ? leftChecked : rightChecked
    if (!names.length) return
    const next = toRight
      ? [...selectedTables, ...names.filter(n => !selectedTables.includes(n))]
      : selectedTables.filter(t => !names.includes(t))
    setDs({ ...ds, allowedTables: next.join(',') })
    setLeftChecked([]); setRightChecked([])
  }

  const toolColumns: Array<DataColumn<SqlTool>> = [
    { title: '名称', className: 'name', render: t => t.name },
    { title: '说明', cellTitle: t => t.description, render: t => t.description || '—' },
    {
      title: '参数',
      render: t => {
        try { return (JSON.parse(t.paramsJson || '[]') as Param[]).map(p => p.name).join('、') || '—' }
        catch { return '—' }
      }
    },
    {
      title: 'SQL 模板', className: 'sql-preview', cellTitle: t => String(t.sqlTemplate || ''),
      render: t => <>{String(t.sqlTemplate || '').slice(0, 50)}{String(t.sqlTemplate || '').length > 50 ? '…' : ''}</>
    },
    { title: '状态', render: t => <span className={'tag ' + (t.enabled ? '' : 'off')}>{t.enabled ? '启用' : '停用'}</span> },
    {
      title: '操作',
      render: t => canWrite ? <div className="tool-ops">
        <button className="btn btn-xs" onClick={() => openEdit(t)}>编辑</button>
        <button className="btn btn-xs" onClick={() => void toggle(t)}>{t.enabled ? '停用' : '启用'}</button>
        <button className="btn btn-xs" onClick={() => void remove(t)}>删除</button>
      </div> : <span style={{ color: 'var(--muted)', fontSize: 11.5 }}>只读</span>
    }
  ]

  return <>
    <PageHeader title="SQL工具与数据源" desc="配置固定 SQL 查询工具与水文数据源，让问答助手能查询真实水位、流量等实测与预报数据。" />
    <div className="intro">
      SQL 查询模板在问答时<b>优先于</b>通用 Text2SQL 调用，SQL 模板用 <code>${'{param}'}</code> 占位，保存前自动做只读校验。
      所有查询均受后端安全闸门约束：仅允许 SELECT、表名白名单、强制行数上限，连库账号请使用只读账号。
    </div>
    <ErrorNotice msg={err} />

    <div className="grid sqltools-grid">
      <div className="card">
        <div className="card-head"><h3>SQL 查询模板</h3>
          {canWrite && <button className="primary-btn" onClick={openCreate}>＋ 新增模板</button>}</div>
        {tools.length === 0
          ? <div className="hint">暂无 SQL 查询模板，点「新增模板」创建一个，例如按站点查询最新水位。</div>
          : <DataTable<SqlTool> columns={toolColumns} rows={tools} rowKey={t => t.id} empty="暂无 SQL 查询模板" />}
      </div>

      <div className="card">
        <div className="card-head"><h3>数据源配置</h3>
          {!editDs
            ? (canWrite && <button className="btn btn-sm" onClick={() => setEditDs(true)}>编辑配置</button>)
            : <span className="ds-actions">
              <button className="btn btn-sm" onClick={() => { setEditDs(false); void load() }}>取消</button>
              <button className="btn btn-sm primary-btn" onClick={() => void saveDs()}>保存配置</button>
            </span>}
        </div>
        <div className="row">
          <div className="field"><label>数据源类型</label>
            <select disabled={!editDs} value={ds.sourceType} onChange={e => setDs({ ...ds, sourceType: e.target.value })}>
              <option value="jdbc">jdbc</option>
              <option value="http">http</option>
            </select></div>
          <div className="field"><label>最大返回行数</label>
            <input disabled={!editDs} type="number" min={1} max={2000} value={ds.maxRows}
              onChange={e => setDs({ ...ds, maxRows: Number(e.target.value) || 200 })} /></div>
        </div>

        {/* 按数据源类型显示不同配置 */}
        {ds.sourceType === 'jdbc' && <div className="ds-config">
          <div className="field"><label>JDBC URL</label>
            <input disabled={!editDs} value={cfg.url || ''} placeholder="jdbc:postgresql://localhost:5432/water_object"
              onChange={e => setCfgField('url', e.target.value)} /></div>
          <div className="row">
            <div className="field"><label>用户名</label>
              <input disabled={!editDs} value={cfg.user || ''} placeholder="postgres"
                onChange={e => setCfgField('user', e.target.value)} /></div>
            <div className="field"><label>密码</label>
              <input disabled={!editDs} type="password" value={cfg.password || ''} placeholder="输入新密码将覆盖原值"
                onChange={e => setCfgField('password', e.target.value)} /></div>
          </div>
          <div className="field"><label>数据库类型</label>
            <select disabled={!editDs} value={cfg.driver || 'org.postgresql.Driver'}
              onChange={e => setCfgField('driver', e.target.value)}>
              <option value="org.postgresql.Driver">PostgreSQL</option>
              <option value="dm.jdbc.driver.DmDriver">达梦 DM</option>
              <option value="com.mysql.cj.jdbc.Driver">MySQL</option>
              <option value="oracle.jdbc.OracleDriver">Oracle</option>
            </select></div>
        </div>}

        {ds.sourceType === 'http' && <div className="ds-config">
          <div className="field"><label>查询接口地址</label>
            <input disabled={!editDs} value={cfg.url || ''} placeholder="http://host/api/query"
              onChange={e => setCfgField('url', e.target.value)} /></div>
          <div className="field"><label>访问令牌（可选）</label>
            <input disabled={!editDs} type="password" value={cfg.token || ''} placeholder="留空表示保持原值"
              onChange={e => setCfgField('token', e.target.value)} /></div>
          <div className="hint">接口约定：POST 查询（body 含 sql），GET /tables 返回表名数组；鉴权头 Authorization: Bearer &lt;token&gt;。</div>
        </div>}

        <div className="field"><label>表结构说明（可选，供模型生成 SQL 时参考）</label>
          <textarea disabled={!editDs} rows={3} value={ds.schemaText} onChange={e => setDs({ ...ds, schemaText: e.target.value })}
            placeholder="st_hdm_r(stcd VARCHAR, level NUMERIC, flow NUMERIC, ts TIMESTAMP) 站点水位流量实测" /></div>

        <div className="field">
          <label>表名白名单（左侧全部表 → 右侧允许查询的表）</label>
          <div className="table-check-toolbar">
            <span className="hint" style={{ margin: 0 }}>来源：{tablesSource || '—'} · 已选 {selectedTables.length} / {allTables.length} 张</span>
            <button className="btn btn-sm" onClick={() => void loadTables()} disabled={loadingTables || !editDs}>
              {loadingTables ? '读取中…' : '刷新表列表'}</button>
          </div>
          <div className="table-transfer">
            <div className="tt-col"><div className="tt-head">全部表 <input disabled={!editDs} value={leftSearch}
              onChange={e => setLeftSearch(e.target.value)} placeholder="搜索表名" /></div>
              <div className="tt-body">
                {available.length === 0
                  ? <div className="hint">无可添加的表</div>
                  : available.map(name => <label className="tt-item" key={name}>
                    <input disabled={!editDs} type="checkbox" checked={leftChecked.includes(name)} onChange={e =>
                      setLeftChecked(e.target.checked ? [...leftChecked, name] : leftChecked.filter(x => x !== name))
                    } /><span>{name}</span></label>)}
              </div>
            </div>
            <div className="tt-actions">
              <button className="btn btn-sm" disabled={!editDs} onClick={() => moveChecked(true)}>→</button>
              <button className="btn btn-sm" disabled={!editDs} onClick={() => moveChecked(false)}>←</button>
            </div>
            <div className="tt-col"><div className="tt-head">已选表（{selectedTables.length}）</div>
              <div className="tt-body">
                {selectedTables.length === 0
                  ? <div className="hint">尚未选择</div>
                  : selectedTables.map(name => <label className="tt-item" key={name}>
                    <input disabled={!editDs} type="checkbox" checked={rightChecked.includes(name)} onChange={e =>
                      setRightChecked(e.target.checked ? [...rightChecked, name] : rightChecked.filter(x => x !== name))
                    } /><span>{name}</span></label>)}
              </div>
            </div>
          </div>
        </div>
        {editDs && <button className="primary-btn" onClick={() => void saveDs()}>保存配置</button>}
      </div>
    </div>

    <WbModal open={open} title={editing ? '编辑 SQL 查询模板' : '新增 SQL 查询模板'}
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
