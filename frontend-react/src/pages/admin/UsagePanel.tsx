/** 后台-用量统计：DOM/class 与旧版 admin.html usage 面板 1:1（4 张卡片 + 按模型表 + 钻取明细） */
import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import WbModal from '@/components/WbModal'
import { num, tsLocal } from '@/lib/ui'
import { http } from '@/api/http'
import { useAuthStore } from '@/store/auth'
import { getUser } from '@/api/auth'
import '@/styles/admin.css'
import { errMsg } from '@/lib/error'

interface Summary {
  totals?: { todayRequests?: number; todayTokens?: number; monthRequests?: number; monthTokens?: number }
  models?: Array<{ model: string; requests: number; inputTokens: number; outputTokens: number }>
  hint?: string
  scopeLabel?: string
  localDrill?: boolean
}
interface Record0 {
  ts: string; user?: string; model?: string; promptTokens?: number
  completionTokens?: number; totalTokens?: number; durationMs?: number; question?: string; sessionId?: string
}

export default function UsagePanel() {
  const navigate = useNavigate()
  // 从服务端权限视图取当前账号（sessionStorage 可能残留旧账号，导致跳转判定全错）
  const authUser = useAuthStore(state => state.user)
  const [sum, setSum] = useState<Summary | null>(null)
  const [scopeLabel, setScopeLabel] = useState('')
  const [, setHint] = useState('')
  const [err, setErr] = useState('')
  const [drill, setDrill] = useState<'today' | 'month' | null>(null)
  const [records, setRecords] = useState<Record0[]>([])
  const [recent, setRecent] = useState<Record0[]>([])
  const [allRecent, setAllRecent] = useState<Record0[]>([])
  const [loading, setLoading] = useState(false)
  // 明细筛选：月份(YYYY-MM) + 具体日期(YYYY-MM-DD)，date 优先
  const [filterMonth, setFilterMonth] = useState(() => new Date().toISOString().slice(0, 7))
  const [filterDate, setFilterDate] = useState('')
  const [filterUser, setFilterUser] = useState('')
  const [filterModel, setFilterModel] = useState('')
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [total, setTotal] = useState(0)
  const [showDetail, setShowDetail] = useState(false)
  const [liveSessions, setLiveSessions] = useState<Set<string>>(new Set())

  const statsParams = () => {
    const params = new URLSearchParams({ scope: 'month', limit: '500' })
    if (filterDate) params.set('date', filterDate)
    else if (filterMonth) params.set('month', filterMonth)
    return '/api/usage/records?' + params.toString()
  }

  const recentParams = () => {
    const params = new URLSearchParams({ scope: 'month', limit: '500', pageNum: String(pageNum), pageSize: String(pageSize) })
    if (filterDate) params.set('date', filterDate)
    else if (filterMonth) params.set('month', filterMonth)
    if (filterUser) params.set('filterUser', filterUser)
    if (filterModel) params.set('filterModel', filterModel)
    return '/api/usage/records?' + params.toString()
  }

  async function load() {
    try {
      // 汇总 + 本月明细一起取：趋势/模型分布/效率都从真实调用记录算，不造数据
      const [j, s2, r, sessions] = await Promise.all([
        http.get<Summary>('/api/usage/summary'),
        http.get<{ records?: Record0[] }>(statsParams()).catch(() => ({ records: [] })),
        http.get<{ records?: Record0[]; total?: number }>(recentParams()).catch(() => ({ records: [], total: 0 })),
        http.get<Array<{ id: string }>>('/api/chat/sessions').catch(() => [])
      ])
      setSum(j)
      setAllRecent(Array.isArray(s2?.records) ? s2.records : [])
      setScopeLabel(j?.scopeLabel || '')
      setRecent(Array.isArray(r?.records) ? r.records : [])
      setTotal(Number(r?.total || 0))
      setLiveSessions(new Set((Array.isArray(sessions) ? sessions : []).map(x => x.id)))
      setHint(j?.hint || '')
      setErr('')
    } catch (e: unknown) {
      setErr('暂未获取到用量数据：' + (errMsg(e) || ''))
      setRecent([])
    }
  }
  // 单一 effect：原三个 effect 挂载时各跑一次 load()，首屏发 12 个请求且响应互相覆盖。
  // 筛选变化回第一页的语义合并进来：用 ref 跳过首次渲染，避免 setPageNum(1) 多发一轮。
  const firstRender = useRef(true)
  useEffect(() => {
    if (firstRender.current) { firstRender.current = false; void load(); return }
    if (filterMonth || filterDate || filterUser || filterModel) setPageNum(1)
    void load()
  }, [pageNum, pageSize, filterMonth, filterDate, filterUser, filterModel])  // eslint-disable-line react-hooks/exhaustive-deps

  async function openDrill(scope: 'today' | 'month') {
    if (!sum?.localDrill) return
    setDrill(scope); setRecords([]); setLoading(true)
    try {
      const j = await http.get<{ records?: Record0[] }>(`/api/usage/records?scope=${encodeURIComponent(scope)}&limit=500`)
      setRecords(Array.isArray(j?.records) ? j.records : [])
    } catch (e: unknown) {
      setHint('明细读取失败：' + (errMsg(e) || ''))
    } finally { setLoading(false) }
  }

  const t = sum?.totals || {}
  const drillable = !!sum?.localDrill
  const label = drill === 'month' ? '本月' : '今日'
  const sumTokens = records.reduce((s, r) => s + Number(r.totalTokens || 0), 0)
  const noQ = records.filter(r => !String(r.question || '').trim()).length

  // 由本月真实调用记录派生：近 7 日趋势 / 平均效率 / 最近提问
  const recentTokens = allRecent.reduce((s, r) => s + Number(r.totalTokens || 0), 0)
  const avgMs = allRecent.length ? Math.round(allRecent.reduce((s, r) => s + Number(r.durationMs || 0), 0) / allRecent.length) : 0
  const avgTokens = recent.length ? Math.round(recentTokens / allRecent.length) : 0
  const trend = (() => {
    const days: Array<{ label: string; n: number }> = []
    const now = new Date()
    for (let i = 6; i >= 0; i--) {
      const d = new Date(now); d.setDate(d.getDate() - i)
      const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
      days.push({ label: key.slice(5), n: allRecent.filter(r => String(r.ts || '').startsWith(key)).length })
    }
    return days
  })()
  const maxTrend = Math.max(1, ...trend.map(x => x.n))
  const modelRows = sum?.models || []
  const maxModel = Math.max(1, ...modelRows.map(m => Number(m.requests || 0)))

  function card(kind: 'todayReq' | 'todayTok' | 'monthReq' | 'monthTok') {
    if (kind === 'todayReq') return <div className="stat-card" key={kind}>
      <div className="stat-num">{sum ? num(t.todayRequests) : '—'}</div>
      <div className="stat-label">今日请求次数</div></div>
    if (kind === 'monthReq') return <div className="stat-card" key={kind}>
      <div className="stat-num">{sum ? num(t.monthRequests) : '—'}</div>
      <div className="stat-label">本月请求次数</div></div>
    const isToday = kind === 'todayTok'
    const scope = isToday ? 'today' : 'month'
    return <div key={kind}
      className={'stat-card drillable' + (drillable ? '' : ' disabled')}
      role="button" tabIndex={0}
      title={drillable ? `点击查看${isToday ? '今日' : '本月'}每一次消耗` : '官方用量接口只提供汇总，没有单次明细'}
      onClick={() => void openDrill(scope as 'today' | 'month')}
      onKeyDown={e => { if (e.key === 'Enter' || e.key === ' ') void openDrill(scope as 'today' | 'month') }}>
      <div className="stat-num">{sum ? num(isToday ? t.todayTokens : t.monthTokens) : '—'}</div>
      <div className="stat-label">{isToday ? '今日消耗 Token' : '本月消耗 Token'}<span className="drill-tip">查看明细 ›</span></div>
    </div>
  }

  return (
    <>
      <div className="page-head"><h1 className="page-title">{showDetail ? '调用明细' : '用量统计'}</h1>
        <p className="page-desc">{showDetail
          ? '查看每次模型调用的提问、消耗与耗时，支持按月份或日期筛选与分页。'
          : '查看模型调用次数与用量；点消耗数字可查看每次调用对应的提问。'}
          {scopeLabel && <b style={{ color: 'var(--primary)', marginLeft: 8 }}>当前统计范围：{scopeLabel}</b>}</p>
        {showDetail
          ? <button className="btn btn-sm" onClick={() => setShowDetail(false)}>‹ 返回用量统计</button>
          : <button className="btn btn-sm primary-btn" onClick={() => setShowDetail(true)}>查看调用明细 ›</button>}</div>
      {err && <div className="msg err show">{err}</div>}
      {!showDetail && <>
        <div className="stats" id="uStats">
          {card('todayReq')}{card('todayTok')}{card('monthReq')}{card('monthTok')}
        </div>

        <div className="usage-grid">
          <div className="card">
            <div className="card-head"><h3>近 7 日调用趋势</h3><span className="hint">按真实调用时间统计</span></div>
            <div className="trend-chart">
              {trend.map(d => <div className="trend-col" key={d.label}>
                <div className="trend-n">{d.n || ''}</div>
                <div className="trend-bar" style={{ height: Math.max(4, Math.round(d.n / maxTrend * 96)) }} />
                <div className="trend-label">{d.label.slice(5)}</div>
              </div>)}
            </div>
            <div className="usage-kpis inline">
              <div><b>{num(allRecent.length || Number(t.monthRequests || 0))}</b><span>本月调用</span></div>
              <div><b>{avgMs ? (avgMs / 1000).toFixed(1) + 's' : '—'}</b><span>平均耗时</span></div>
              <div><b>{avgTokens ? num(avgTokens) : (t.monthTokens ? num(Number(t.monthTokens) / Math.max(1, Number(t.monthRequests || 1))) : '—')}</b><span>平均 Token</span></div>
            </div>
          </div>

          <div className="card">
            <div className="card-head"><h3>模型用量分布</h3>
              <button className="btn btn-sm" onClick={() => void load()}>刷新</button></div>
            <div className="model-dist">
              {(sum?.models || []).length === 0
                ? <div className="empty">所选时间范围暂无调用记录</div>
                : (sum?.models || []).map(m => <div className="model-dist-row" key={m.model}>
                  <div className="model-dist-head">
                    <span className="name" title={m.model}>{m.model}</span>
                    <span className="cnt">{num(m.requests)} 次</span>
                  </div>
                  <div className="dist-bar"><i style={{ width: Math.max(2, Math.round(Number(m.requests || 0) / maxModel * 100)) + '%' }} /></div>
                  <div className="model-dist-tokens">输入 {num(m.inputTokens)} · 输出 {num(m.outputTokens)}</div>
                </div>)}
            </div>
          </div>
        </div>
        <div className="hint usage-note">统计自最近 {allRecent.length} 条真实调用记录，不含模型官方汇总。点顶部消耗数字可查看每次调用的提问。</div>
      </>}

      {showDetail && <div className="card">
        <div className="card-head"><h3>调用明细</h3>
          <span className="usage-filter">
            <label>月份 <input type="month" value={filterMonth} onChange={e => { setFilterMonth(e.target.value); setFilterDate('') }} /></label>
            <label>日期 <input type="date" value={filterDate} onChange={e => setFilterDate(e.target.value)} /></label>
            <label>账号 <input value={filterUser} placeholder="全部账号" style={{ width: 100 }}
              onChange={e => setFilterUser(e.target.value)} /></label>
            <label>模型 <select value={filterModel} onChange={e => setFilterModel(e.target.value)}>
              <option value="">全部模型</option>
              {Array.from(new Set(
                (sum?.models ? Object.keys(sum.models) : [])
                  .concat((Array.isArray(recent) ? recent : []).map((r: { model?: string }) => r.model || '').filter(Boolean))
              )).map(name => <option key={name} value={name}>{name}</option>)}
            </select></label>
            <button className="btn btn-sm primary-btn" onClick={() => { setPageNum(1); void load() }}>查询</button>
            <span className="hint">日期优先于月份 · 共 {num(total)} 条</span>
          </span>
        </div>
        <table className="data-table usage-list-table">
          <thead><tr><th>时间</th><th>账号</th><th>问题</th><th>模型</th><th>Token</th><th>耗时</th></tr></thead>
          <tbody>
            {recent.length === 0
              ? <tr><td colSpan={6} className="empty-inline">所选条件下没有调用记录</td></tr>
              : recent.map((r, i) => <tr key={i}>
                <td className="cell-time">{tsLocal(r.ts)}</td>
                <td>{String(r.user || '-')}</td>
                <td className="cell-q" title={String(r.question)}>{String(r.question || '-')}</td>
                <td>{String(r.model || '-')}</td>
                <td>{num(r.totalTokens)}</td>
                <td>{Number(r.durationMs || 0) / 1000}s</td>
              </tr>)}
          </tbody>
        </table>
        <div className="usage-pager">
          <span>第 {pageNum} / {Math.max(1, Math.ceil(total / pageSize))} 页</span>
          <button className="btn btn-sm" disabled={pageNum <= 1} onClick={() => setPageNum(p => p - 1)}>上一页</button>
          <button className="btn btn-sm" disabled={pageNum >= Math.ceil(total / pageSize)} onClick={() => setPageNum(p => p + 1)}>下一页</button>
          <label>每页 <select value={pageSize} onChange={e => { setPageSize(Number(e.target.value)); setPageNum(1) }}>
            <option value={10}>10</option><option value={20}>20</option><option value={50}>50</option>
          </select></label>
        </div>
      </div>}

      <WbModal size="chunk" title={`${label}每一次消耗`} open={!!drill} okText="关闭" cancelText={null}
        onOk={() => setDrill(null)} onCancel={() => setDrill(null)}>
        {loading
          ? <div className="empty-inline">正在读取明细…</div>
          : <>
            <div className="usage-sum">
              <span>共 <b>{records.length} 次调用</b></span>
              <span>合计 <b>{num(sumTokens)} tokens</b></span>
              {records.length >= 500 && <span className="hint">仅显示最近 500 条</span>}
              {noQ > 0 && <span className="hint">{noQ} 条为升级前的历史调用，当时未保存提问</span>}
            </div>
            {records.length === 0
              ? <div className="empty-inline">{label}还没有调用记录</div>
              : <div className="table-wrap" style={{ maxHeight: '60vh' }}>
                <table className="data-table usage-detail">
                  <thead><tr><th>时间</th><th>提问</th><th>模型</th><th>Token</th><th>耗时</th><th>账号</th></tr></thead>
                  <tbody>
                    {records.map((r, i) => {
                      const q = String(r.question || '').trim()
                      // 会话属于别的账号就不能跳：前端拦一道，后端也会按用户隔离会话
                      // 两个来源任一匹配即可：权限视图异步加载时先用 sessionStorage 兜底
                      const me = authUser?.user || getUser()?.user || ''
                      const mine = !!me && String(r.user || '').toLowerCase() === String(me).toLowerCase()
                      const canJump = !!r.sessionId && mine && liveSessions.has(String(r.sessionId))
                      return <tr key={i} className={canJump ? 'usage-row-link' : ''}
                        title={canJump ? '点击跳转到该会话' : !liveSessions.has(String(r.sessionId || '')) ? '会话已删除，不能跳转' : mine ? '历史记录未保存会话ID' : '该提问属于其它账号，不能跳转'}
                        onClick={() => {
                          if (!canJump) return
                          setDrill(null)
                          navigate('/index.html?sid=' + encodeURIComponent(r.sessionId!) + '&q=' + encodeURIComponent(q))
                        }}>
                        <td><span className="mono">{tsLocal(r.ts)}</span></td>
                        <td className={`q${canJump ? ' q-link' : q ? '' : ' dim'}`} title={canJump ? q + '（点击跳转会话）' : q}>
                          {q ? (q.length > 46 ? q.slice(0, 46) + '…' : q) : '—'}{canJump && <span className="q-jump">↗</span>}
                        </td>
                        <td><span className="mono" style={{ fontSize: 11 }}>{r.model || '—'}</span></td>
                        <td title={`输入 ${num(r.promptTokens)} / 输出 ${num(r.completionTokens)}`}>{num(r.totalTokens)}</td>
                        <td>{((r.durationMs || 0) / 1000).toFixed(1)}s</td>
                        <td>{r.user || '—'}</td>
                      </tr>
                    })}
                  </tbody>
                </table>
              </div>}
          </>}
      </WbModal>
    </>
  )
}