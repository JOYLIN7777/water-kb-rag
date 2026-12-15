/** 路由：路径与页面一一对应。 */
import { useEffect } from 'react'
import { Routes, Route, Navigate, useNavigate, useLocation } from 'react-router-dom'
import LoginPage from './pages/LoginPage'
import SettingsPage from './pages/SettingsPage'
import ProfilePage from './pages/ProfilePage'
import SearchPage from './pages/SearchPage'
import ManagePage from './pages/ManagePage'
import IndexPage from './pages/IndexPage'
import AdminLayout from './layouts/AdminLayout'
import ForgotPage from './pages/ForgotPage'
import Shell from './layouts/Shell'
import { useAuthStore } from './store/auth'
import { isLoggedIn } from './api/auth'
import { adminHome, adminLanding, canEnterAdmin, findMenu } from './lib/perm'
import type { MenuItem } from './types'

/** 权限接口失败时的兜底页：给出重试入口，不自动无限重试 */
function BootError({ onRetry }: { onRetry: () => void }) {
  return (
    <div className="app-boot" role="alert">
      <div className="boot-error-card">
        <div className="boot-error-title">权限信息加载失败</div>
        <div className="boot-error-desc">暂时无法获取当前账号的菜单与权限，请检查网络后重试。</div>
        <button type="button" className="btn btn-primary" onClick={onRetry}>重新加载</button>
      </div>
    </div>
  )
}

/** 管理后台首页：按当前账号可见的后台面板落到第一个可用页面 */
function AdminHome({ menus }: { menus: MenuItem[] }) {
  return <Navigate to={adminHome(menus)} replace />
}

/** 已移植页统一外壳；登录页独立 */
function WithShell({ children, perm }: { children: React.ReactNode; perm?: string }) {
  const auth = useAuthStore()
  const navigate = useNavigate()
  const location = useLocation()
  useEffect(() => {
    if (!isLoggedIn()) { navigate('/login.html', { replace: true }); return }
    // 失败后不自动重试（由错误页的重试按钮触发），避免权限接口持续异常时请求死循环
    if (!auth.loaded && !auth.loading && !auth.loadError) void auth.loadPermissions()
  }, [auth, navigate])
  if (!isLoggedIn()) return null
  if (auth.loadError && !auth.loaded) return <BootError onRetry={() => void auth.loadPermissions()} />
  // 权限未加载完时菜单为空，直接渲染会闪一下「只有框架没有内容」的空白页；
  // 先给一个极简骨架，等 loaded 后再渲染真实界面。
  if (!auth.loaded) return <div className="app-boot"><div className="app-boot-spin" /><span>加载中…</span></div>

  const path = location.pathname
  if (path === '/admin.html') return <AdminHome menus={auth.menus} />
  // 后台个人中心：没有任何后台面板权限的账号回落工作台个人中心
  if (path === '/admin-profile.html' && !canEnterAdmin(auth.menus)) return <Navigate to="/profile.html" replace />

  // 服务端菜单是权威：菜单里标记 allowed=false 的页面一律拒绝，
  // 有其它后台面板权限时回落到首个可见面板，否则回个人中心；
  // perm 只在菜单里没有该页面时兜底，避免权限视图抖动造成误拦。
  const menu = findMenu(auth.menus, path)
  if (menu && !menu.allowed) {
    return <Navigate to={adminLanding(auth.menus) || '/profile.html'} replace />
  }
  if (!menu && auth.menus.length && perm && !auth.has(perm)) return <Navigate to="/profile.html" replace />
  return <Shell>{children}</Shell>
}

export default function App() {
  return (
    <Routes>
      <Route path="/login.html" element={<LoginPage />} />
      <Route path="/" element={<Navigate to="/index.html" replace />} />
      {/* 已移植页 */}
      <Route path="/settings.html" element={<WithShell><SettingsPage /></WithShell>} />
      <Route path="/profile.html" element={<WithShell><ProfilePage /></WithShell>} />
      <Route path="/search.html" element={<WithShell perm="search:use"><SearchPage /></WithShell>} />
      <Route path="/index.html" element={<WithShell perm="chat:use"><IndexPage /></WithShell>} />
      <Route path="/manage.html" element={<WithShell perm="doc:read"><ManagePage /></WithShell>} />
      {/* 后台 9 个面板 */}
      <Route path="/users.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/org.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/roles.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/perms.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/docs.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/models.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/sql-tools.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/usage.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/loginlogs.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/audit.html" element={<WithShell><AdminLayout /></WithShell>} />
      <Route path="/admin.html" element={<WithShell><AdminLayout /></WithShell>} />
      {/* 后台自己的个人中心：后台相对独立，头像不跳问答系统的 profile.html */}
      <Route path="/admin-profile.html" element={<WithShell><AdminLayout /></WithShell>} />
      {/* 未移植页：暂回退 static */}
      <Route path="/forgot.html" element={<ForgotPage />} />
      <Route path="*" element={<Navigate to="/index.html" replace />} />
    </Routes>
  )
}
