/** 后台页面公共头与错误提示：统一 page-head 结构与错误条的无障碍语义。 */
import type { ReactNode } from 'react'

export function PageHeader({ title, desc, children }: {
  title: ReactNode
  desc?: ReactNode
  children?: ReactNode
}) {
  return (
    <div className="page-head">
      <h1 className="page-title">{title}</h1>
      <p className="page-desc">{desc}{children}</p>
    </div>
  )
}

export function ErrorNotice({ msg, className }: { msg?: string; className?: string }) {
  if (!msg) return null
  return <div className={'msg err show' + (className ? ' ' + className : '')} role="alert">{msg}</div>
}
