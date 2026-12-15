/** 后台-角色定义：含权限勾选树。 */
import { useEffect, useMemo, useState } from 'react'
import { message } from 'antd'
import WbModal from '@/components/WbModal'
import DataTable, { type DataColumn } from '@/components/admin/DataTable'
import { ErrorNotice, PageHeader } from '@/components/admin/PageHeader'
import PermTreeEditor, { type PermNode } from '@/components/PermTreeEditor'
import { confirmDialog } from '@/lib/ui'
import { http } from '@/api/http'
import { useAuthStore } from '@/store/auth'
import '@/styles/admin.css'
import { errMsg } from '@/lib/error'

interface Role { role: string; name: string; permissions: string[]; builtin?: boolean; description?: string }
interface RoleUser { username: string; displayName?: string; groups?: string[] }

export default function RolesPanel() {
  const auth = useAuthStore()
  const canWrite = auth.has('role:write')
  const [roles, setRoles] = useState<Role[]>([])
  const [perms, setPerms] = useState<PermNode[]>([])
  const [users, setUsers] = useState<RoleUser[]>([])
  const [kw, setKw] = useState('')
  const [err, setErr] = useState('')

  // 新增角色
  const [creating, setCreating] = useState(false)
  const [roleName, setRoleName] = useState('')
  const [roleCode, setRoleCode] = useState('')
  const [picked, setPicked] = useState<string[]>([])
  // 编辑权限
  const [editing, setEditing] = useState<Role | null>(null)
  const [editPicked, setEditPicked] = useState<string[]>([])
  // 查看权限明细
  const [viewing, setViewing] = useState<Role | null>(null)
  const [formErr, setFormErr] = useState('')

  async function load() {
    try {
      const [r, p, u] = await Promise.all([
        http.get<Role[]>('/api/admin/roles'),
        http.get<PermNode[]>('/api/admin/perms'),
        http.get<RoleUser[]>('/api/admin/users').catch(() => [] as RoleUser[])
      ])
      setRoles(Array.isArray(r) ? r : [])
      setPerms(Array.isArray(p) ? p : [])
      setUsers(Array.isArray(u) ? u : [])
      setErr('')
    } catch (e: unknown) { setErr(errMsg(e) || '加载失败') }
  }
  useEffect(() => { void load() }, [])

  const list = useMemo(() => {
    const k = kw.trim().toLowerCase()
    return roles.filter(r => !k || (r.role + ' ' + auth.groupLabel(r.role)).toLowerCase().includes(k))
      // 接口顺序做兜底：按角色码稳定排序，admin 固定放最后
      .sort((a, b) => a.role === 'admin' ? 1 : b.role === 'admin' ? -1 : a.role.localeCompare(b.role))
  }, [roles, kw, auth])

  const permDesc = (code: string) => perms.find(p => p.code === code)?.description || '系统内置权限'

  function openCreate() {
    setCreating(true); setRoleName(''); setRoleCode(''); setPicked([]); setFormErr('')
  }

  async function saveCreate() {
    const label = roleName.trim()
    if (!label) { setFormErr('请填写角色名称（中文显示名）'); return }
    const code = roleCode.trim().toLowerCase()
    if (!code) { setFormErr('请填写角色标识（英文，例如 operator）'); return }
    if (!/^[a-z][a-z0-9_-]{1,31}$/.test(code)) {
      setFormErr(`角色标识「${code}」不符合要求：需以英文小写字母开头，2-32 位，只能含小写字母、数字、下划线、短横线。`)
      return
    }
    if (!picked.length) { setFormErr('请至少勾选一项权限，否则该角色登录后什么都做不了'); return }
    try {
      await http.put('/api/admin/roles/' + encodeURIComponent(code) + '/permissions', { permissions: picked, roleName: label })
      setCreating(false)
      message.success('角色已创建，可在用户管理中分配')
      await load()
      void auth.loadPermissions()
    } catch (e: unknown) { setFormErr(errMsg(e) || '创建失败') }
  }

  function openEdit(r: Role) {
    if (r.role === 'admin') { message.error('管理员拥有全部权限，不可修改'); return }
    setEditing(r); setEditPicked(r.permissions || []); setFormErr('')
  }

  async function saveEdit() {
    if (!editing) return
    if (!editPicked.length) { setFormErr('请至少勾选一项权限，否则该角色将无法使用任何功能'); return }
    try {
      await http.put('/api/admin/roles/' + encodeURIComponent(editing.role) + '/permissions', { permissions: editPicked })
      setEditing(null)
      message.success('角色权限已保存并实时生效')
      await load()
      void auth.loadPermissions()
    } catch (e: unknown) { setFormErr(errMsg(e) || '保存失败') }
  }

  async function remove(r: Role) {
    if (r.role === 'admin') return
    const ok = await confirmDialog({
      title: '删除角色定义',
      danger: true,
      okText: '确认删除',
      content: <p style={{ margin: 0 }}>删除「{auth.groupLabel(r.role)}」的角色定义与全部权限配置吗？删除后该角色立即失去所有权限（不会回落默认），关联用户将无法使用对应功能。</p>
    })
    if (!ok) return
    try {
      const j = await http.delete<{ message?: string }>('/api/admin/roles/' + encodeURIComponent(r.role))
      message.success(j?.message || '已删除')
      await load()
      void auth.loadPermissions()
    } catch (e: unknown) { message.error(errMsg(e) || '删除失败') }
  }

  const columns: Array<DataColumn<Role>> = [
    { title: '序号', className: 'row-idx', render: (_r, i) => i + 1 },
    { title: '角色名称', className: 'name', render: r => auth.groupLabel(r.role) },
    { title: '角色标识', render: r => <span className="mono" style={{ fontSize: 11 }}>{r.role}</span> },
    { title: '数据范围', render: r => r.role === 'admin' ? '全部组织（超级管理员）' : '本组织' },
    { title: '权限数', render: r => (r.permissions || []).length },
    {
      title: '关联用户',
      render: r => {
        const members = users.filter(u => (u.groups || []).includes(r.role))
        return members.length === 0 ? <span className="dim">—</span> : <>
          {members.slice(0, 2).map(u => <span className="tag-role" key={u.username}
            title={u.username}>{u.displayName || u.username}</span>)}
          {members.length > 2 && <button className="op-btn" title="查看全部关联用户"
            onClick={() => setViewing(r)}>+{members.length - 2} 查看全部</button>}
        </>
      }
    },
    {
      title: '角色权限明细',
      render: r => {
        const ps = r.permissions || []
        return <>
          {ps.slice(0, 3).map(p => <span className="tag" key={p} style={{ marginRight: 4 }}>{p}</span>)}
          {ps.length > 3 && <span className="tag off">+{ps.length - 3}</span>}
        </>
      }
    },
    {
      title: '操作',
      render: r => <>
        <button className="op-btn" onClick={() => setViewing(r)}>查看</button>
        {canWrite && r.role !== 'admin' && <>
          <button className="op-btn" onClick={() => openEdit(r)}>编辑权限</button>
          <button className="op-btn danger" onClick={() => void remove(r)}>删除</button>
        </>}
      </>
    }
  ]

  return (
    <>
      <PageHeader title="角色定义" desc="为不同岗位分配角色，角色决定可以使用哪些功能。" />
      <ErrorNotice msg={err} />
      <div className="card" style={{ padding: 0, border: 0, boxShadow: 'none' }}>
        <div className="toolbar" style={{ background: '#fff', border: '1px solid var(--line)', borderBottom: 0, borderRadius: 'var(--radius) var(--radius) 0 0' }}>
          <input className="kw" value={kw} onChange={e => setKw(e.target.value)} placeholder="搜索角色名称 / 标识…" />
          <span className="grow" />
          <button className="btn btn-sm" onClick={() => void load()}>刷新</button>
          {canWrite && <button className="btn btn-sm btn-primary" onClick={openCreate}>＋ 新增角色</button>}
        </div>
        <DataTable<Role> columns={columns} rows={list} rowKey={r => r.role}
          empty={roles.length ? '没有匹配的角色' : '暂无角色定义'}
          wrapStyle={{ border: '1px solid var(--line)', borderRadius: '0 0 var(--radius) var(--radius)', background: '#fff' }} />
      </div>

      {/* 新增角色：宽弹框 + 权限树 */}
      <WbModal size="wide" title="新增角色" open={creating} okText="创建" cancelText="取消"
        onOk={() => void saveCreate()} onCancel={() => setCreating(false)}>
        <ErrorNotice msg={formErr} />
        <div className="form-note">角色标识是权限系统的内部键，只能用<b>英文小写字母</b>开头，可含数字、下划线、短横线（例：<code>operator</code>、<code>flood_viewer</code>）。新建后在用户管理的「角色 / 用户组」里分配。</div>
        <div className="field"><label><span className="req">*</span>角色名称（中文，显示在角色列表与用户管理）</label>
          <input value={roleName} maxLength={32} autoComplete="off" placeholder="例如：防汛值班员"
            onChange={e => setRoleName(e.target.value)} /></div>
        <div className="field"><label><span className="req">*</span>角色标识（英文，赋给用户后生效）</label>
          <input value={roleCode} maxLength={32} autoComplete="off" placeholder="例如：operator"
            onChange={e => setRoleCode(e.target.value)} /></div>
        <div className="field"><label>默认权限</label>
          <div style={{ paddingTop: 4 }}>
            <PermTreeEditor perms={perms} value={picked} onChange={setPicked} />
          </div></div>
      </WbModal>

      {/* 编辑角色权限 */}
      <WbModal size="wide" title={'编辑角色权限 · ' + (editing ? auth.groupLabel(editing.role) : '')} open={!!editing}
        okText="保存并生效" cancelText="取消" onOk={() => void saveEdit()} onCancel={() => setEditing(null)}>
        <ErrorNotice msg={formErr} />
        <p style={{ margin: '0 0 4px', color: 'var(--muted)', fontSize: 12.5 }}>保存后立即对新请求生效，无需重启。未勾选的权限一律拒绝。</p>
        <div style={{ paddingTop: 4 }}>
          <PermTreeEditor perms={perms} value={editPicked} onChange={setEditPicked} />
        </div>
      </WbModal>

      {/* 角色详情：基本信息 / 关联用户 / 权限明细分区，避免两堆卡片糊在一起 */}
      <WbModal size="wide" title={(viewing ? auth.groupLabel(viewing.role) : '') + ' · 角色详情'} open={!!viewing}
        okText="关闭" cancelText={null} onOk={() => setViewing(null)} onCancel={() => setViewing(null)}>
        {viewing && (() => {
          const members = users.filter(u => (u.groups || []).includes(viewing.role))
          const ps = viewing.permissions || []
          return <div className="role-detail">
            <div className="role-detail-summary">
              <div><span className="k">角色标识</span><code>{viewing.role}</code></div>
              <div><span className="k">数据范围</span><span>{viewing.role === 'admin' ? '全部组织（超级管理员）' : '本组织'}</span></div>
              <div><span className="k">权限数</span><b>{ps.length}</b></div>
            </div>
            <div className="role-detail-section">
              <h4>关联用户 <span className="tag">{members.length} 人</span></h4>
              {members.length
                ? <div className="role-member-grid">
                  {members.map(u => <div className="role-member" key={u.username} title={u.username}>
                    <span className="role-member-name">{u.displayName || u.username}</span>
                    <code>{u.username}</code>
                  </div>)}
                </div>
                : <div className="dim role-detail-empty">暂无用户分配该角色</div>}
            </div>
            <div className="role-detail-section">
              <h4>权限明细 <span className="tag">{ps.length} 项</span></h4>
              <div className="perm-grid2">
                {ps.map(p => <div className="perm-pill" key={p}><b>{p}</b>{permDesc(p)}</div>)}
              </div>
            </div>
          </div>
        })()}
      </WbModal>
    </>
  )
}
