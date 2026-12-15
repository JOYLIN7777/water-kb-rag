import { describe, expect, it } from 'vitest'
import type { MenuItem } from '@/types'
import { adminHome, adminLanding, canEnterAdmin, findMenu, isConsoleMenu, normalizeHref } from './perm'

function menu(partial: Partial<MenuItem> & { href: string }): MenuItem {
  return { name: partial.href, permissions: [], allowed: true, group: 'workbench:root', ...partial }
}

describe('菜单权限纯函数', () => {
  it('normalizeHref 统一补前导斜杠', () => {
    expect(normalizeHref('admin.html')).toBe('/admin.html')
    expect(normalizeHref('/admin.html')).toBe('/admin.html')
    expect(normalizeHref('')).toBe('')
  })

  it('isConsoleMenu 只认 console.* 分组且排除入口页/个人中心', () => {
    expect(isConsoleMenu(menu({ href: '/usage.html', group: 'console.biz:root' }))).toBe(true)
    expect(isConsoleMenu(menu({ href: '/admin.html', group: 'console.biz:root' }))).toBe(false)
    expect(isConsoleMenu(menu({ href: '/profile.html', group: 'console.biz:root' }))).toBe(false)
    expect(isConsoleMenu(menu({ href: '/index.html', group: 'workbench:root' }))).toBe(false)
  })

  it('adminLanding 取第一个 allowed 的后台面板', () => {
    const menus = [
      menu({ href: '/users.html', group: 'console.config:root', allowed: false }),
      menu({ href: '/usage.html', group: 'console.biz:root', allowed: true }),
      menu({ href: '/audit.html', group: 'console.log:root', allowed: true })
    ]
    expect(adminLanding(menus)).toBe('/usage.html')
    expect(adminLanding([menu({ href: '/index.html' })])).toBeNull()
  })

  it('findMenu 按文件名匹配，兼容带/不带斜杠的 href', () => {
    const menus = [menu({ href: 'users.html', group: 'console.config:root' })]
    expect(findMenu(menus, '/users.html')?.href).toBe('users.html')
    expect(findMenu(menus, '/other.html')).toBeUndefined()
  })

  it('canEnterAdmin：有后台面板或 admin:access 入口即可进入', () => {
    expect(canEnterAdmin([menu({ href: '/usage.html', group: 'console.biz:root' })])).toBe(true)
    expect(canEnterAdmin([menu({ href: '/admin.html', group: 'system:root', allowed: true })])).toBe(true)
    expect(canEnterAdmin([menu({ href: '/admin.html', group: 'system:root', allowed: false })])).toBe(false)
    expect(canEnterAdmin([menu({ href: '/index.html' })])).toBe(false)
  })

  it('adminHome：优先首个面板，没有面板时进后台个人中心或个人中心', () => {
    expect(adminHome([menu({ href: '/usage.html', group: 'console.biz:root' })])).toBe('/usage.html')
    expect(adminHome([menu({ href: '/admin.html', group: 'system:root', allowed: true })])).toBe('/admin-profile.html')
    expect(adminHome([])).toBe('/profile.html')
  })
})
