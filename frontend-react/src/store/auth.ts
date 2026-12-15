/** 认证与权限状态：单一数据源。 */
import { create } from 'zustand'
import { authApi } from '@/api'
import { http } from '@/api/http'
import { getUser, clearSession, scope } from '@/api/auth'
import type { CurrentUser, PermissionsResponse, MenuItem, NavGroup, RoleItem } from '@/types'

interface AuthState {
  user: CurrentUser | null
  permissions: string[]
  allPermissions: string[]
  /** 角色码 → 中文名（服务端下发，仅用于展示） */
  roleNames: Record<string, string>
  menus: MenuItem[]
  navGroups: NavGroup[]
  roleMatrix: RoleItem[]
  loaded: boolean
  loading: boolean
  /** 权限接口加载失败：用于展示错误页 + 重试，避免无限重试 */
  loadError: boolean
  has: (perm: string | undefined) => boolean
  isAdmin: () => boolean
  /** 角色码 → 中文名：优先服务端角色名，回落权限矩阵，再回落原码。 */
  groupLabel: (code: string) => string
  loadPermissions: () => Promise<PermissionsResponse | null>
  landingPage: () => string
  reset: () => void
  updateProfile: (patch: { displayName?: string; gender?: string; phone?: string; avatar?: string }) => void
}

export const useAuthStore = create<AuthState>((set, get) => ({
  user: getUser(),
  permissions: [],
  allPermissions: [],
  roleNames: {},
  menus: [],
  navGroups: [],
  roleMatrix: [],
  loaded: false,
  loading: false,
  loadError: false,

  has: (perm) => {
    // 企业级默认拒绝：传空权限码说明调用方有 bug，不能当放行
    if (!perm) return false
    if (get().isAdmin()) return true
    return get().permissions.includes(perm)
  },
  // 超级管理员只认服务端下发的 admin 组标记；admin:access 只是「进入管理后台」入口权限，
  // 不再等同超管（勾给普通角色不会获得全量权限）
  isAdmin: () => !!get().user?.admin,

  groupLabel: (code) => {
    if (!code) return ''
    const named = get().roleNames[code]
    if (named) return named
    const hit = get().roleMatrix.find(r => r.role === code)
    return hit?.name || code
  },

  loadPermissions: async () => {
    if (get().loading) return null
    set({ loading: true, loadError: false })
    try {
      const j = await authApi.permissions()
      // 显示名/组织名从 /me 取（permissions 接口不返回 displayName）
      let me: { displayName?: string; tenant?: string; gender?: string; phone?: string; avatar?: string } | null = null
      try { me = await http.get<{ displayName?: string; tenant?: string }>('/api/auth/me') }
      catch { /* 失败时用 sessionStorage 里的旧值 */ }
      set({
        user: j.user ? {
          user: j.user,
          displayName: me?.displayName || j.displayName || get().user?.displayName || j.user,
          groups: j.groups || get().user?.groups || [],
          tenant: me?.tenant || j.tenant || get().user?.tenant || 'default',
          gender: me?.gender,
          phone: me?.phone,
          avatar: me?.avatar,
          admin: !!j.admin,
          anonymous: !!j.anonymous
        } : get().user,
        permissions: j.permissions || [],
        allPermissions: j.allPermissions || [],
        roleNames: j.roleNames || {},
        menus: j.menus || [],
        navGroups: j.navGroups || [],
        roleMatrix: j.roleMatrix || [],
        loaded: true,
        loadError: false
      })
      return j
    } catch {
      set({ loaded: false, loadError: true })
      return null
    } finally {
      set({ loading: false })
    }
  },

  /** 落地页：按服务端菜单顺序取第一个 allowed，问答优先 */
  landingPage: () => {
    const menus = get().menus
    for (const m of menus) {
      if (!m.allowed) continue
      const href = String(m.href || '').replace(/^\//, '')
      if (!href || href === 'profile.html' || href === 'login.html') continue
      return '/' + href
    }
    return '/profile.html'
  },

  reset: () => {
    clearSession()
    set({
      user: null, permissions: [], allPermissions: [], roleNames: {}, menus: [], navGroups: [],
      roleMatrix: [], loaded: false, loading: false, loadError: false
    })
  },

  /** 个人资料保存后立即同步全局用户态（侧栏头像等不用刷新页面） */
  updateProfile: (patch: { displayName?: string; gender?: string; phone?: string; avatar?: string }) => {
    set(s => s.user ? { user: { ...s.user, ...patch } } : {})
  }
}))

/** 账号级 localStorage key（切账号不串数据） */
export function scopedKey(name: string): string {
  return `${scope()}:${name}`
}
