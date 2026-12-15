/** 顶栏右上角管理后台入口：落地页由服务端菜单推导，前端不猜路径 */
import { useLocation, useNavigate } from 'react-router-dom'
import { useAuthStore } from '@/store/auth'
import { adminLanding, canEnterAdmin } from '@/lib/perm'

/** 后台页路径：命中即不重复显示入口 */
const ADMIN_PATHS = /admin\.html|admin-profile\.html|users\.html|org\.html|roles\.html|perms\.html|docs\.html|models\.html|sql-tools\.html|usage\.html|loginlogs\.html|audit\.html/

export default function AdminEntry() {
  const auth = useAuthStore()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const inAdmin = ADMIN_PATHS.test(pathname)
  // 有任一可见后台面板（或 admin:access 入口）才露入口；落地页取首个可见面板，没有则进入口页由路由分发
  const target = auth.loaded && canEnterAdmin(auth.menus) ? (adminLanding(auth.menus) || '/admin.html') : undefined

  if (inAdmin || !target) return <span id="adminEntrySlot" className="admin-slot" />
  return (
    <span id="adminEntrySlot" className="admin-slot">
      <a className="admin-entry-btn" href={target} title="进入管理后台"
        onClick={e => { e.preventDefault(); navigate(target) }}>⚙ 管理后台</a>
    </span>
  )
}
