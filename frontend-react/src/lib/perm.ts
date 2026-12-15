/** 菜单权限纯函数：菜单查找、后台落地页推导（App / Shell / AdminEntry 共用，可单测）。 */
import type { MenuItem } from '@/types'

/** 统一把菜单 href 规范成以 / 开头，避免 '/admin.html' 与 'admin.html' 比较永远不相等 */
export function normalizeHref(href?: string): string {
  const h = String(href || '').trim()
  if (!h) return ''
  return h.startsWith('/') ? h : '/' + h
}

/** 后台面板菜单：属于 console.* 分组且不是入口页/个人中心 */
export function isConsoleMenu(m: MenuItem): boolean {
  const href = normalizeHref(m.href)
  if (!href || href === '/admin.html' || href === '/profile.html') return false
  return /^console\./.test(String(m.group || ''))
}

/** 当前用户可进入的第一个后台面板（管理后台落地页）；没有则返回 null */
export function adminLanding(menus: MenuItem[]): string | null {
  const hit = (menus || []).find(m => m.allowed && isConsoleMenu(m))
  return hit ? normalizeHref(hit.href) : null
}

/** 按路由查找菜单（用于页面级权限判定） */
export function findMenu(menus: MenuItem[], pathname: string): MenuItem | undefined {
  const file = String(pathname || '').split('/').pop() || ''
  if (!file) return undefined
  return (menus || []).find(m => normalizeHref(m.href).replace(/^\//, '') === file)
}

/** 是否拥有进入管理后台的资格：可见的后台面板或 admin:access 入口至少有一个 */
export function canEnterAdmin(menus: MenuItem[]): boolean {
  if (adminLanding(menus)) return true
  const entry = findMenu(menus, '/admin.html')
  return !!entry?.allowed
}

/** 管理后台首页（/admin.html）应该落到哪里 */
export function adminHome(menus: MenuItem[]): string {
  return adminLanding(menus) || (findMenu(menus, '/admin.html')?.allowed ? '/admin-profile.html' : '/profile.html')
}
