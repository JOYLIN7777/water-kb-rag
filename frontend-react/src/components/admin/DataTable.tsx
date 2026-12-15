/** 后台通用数据表格：统一表头/空态/行渲染，消除各面板重复的 table 模板。 */
import type { CSSProperties, HTMLAttributes, ReactNode } from 'react'

export interface DataColumn<T> {
  /** 列标题 */
  title: ReactNode
  /** 单元格渲染函数；不传时按 key 取字段 */
  render?: (row: T, index: number) => ReactNode
  /** 无 render 时的字段名，同时作为列 key */
  key?: string
  className?: string
  width?: number | string
  /** 单元格 title 悬浮提示 */
  cellTitle?: (row: T, index: number) => string | undefined
  /** 按行动态追加单元格 class */
  cellClassName?: (row: T, index: number) => string
  /** 按行动态设置单元格 style */
  cellStyle?: (row: T, index: number) => CSSProperties
}

export default function DataTable<T>({
  columns, rows, empty, rowKey, tableClassName, wrapClassName, wrapStyle, wrapProps, onRow, tbodyProps
}: {
  columns: Array<DataColumn<T>>
  rows: T[]
  /** 空数据时展示的文案/节点 */
  empty: ReactNode
  rowKey?: (row: T, index: number) => string | number
  tableClassName?: string
  wrapClassName?: string
  wrapStyle?: CSSProperties
  wrapProps?: HTMLAttributes<HTMLDivElement>
  onRow?: (row: T, index: number) => HTMLAttributes<HTMLTableRowElement>
  tbodyProps?: HTMLAttributes<HTMLTableSectionElement>
}) {
  return (
    <div className={'table-wrap' + (wrapClassName ? ' ' + wrapClassName : '')} style={wrapStyle} {...wrapProps}>
      <table className={'data-table' + (tableClassName ? ' ' + tableClassName : '')}>
        <thead><tr>
          {columns.map((c, i) => <th key={c.key ?? i} className={c.className}
            style={c.width != null ? { width: c.width } : undefined}>{c.title}</th>)}
        </tr></thead>
        <tbody {...tbodyProps}>
          {rows.length === 0
            ? <tr><td colSpan={columns.length} className="empty">{empty}</td></tr>
            : rows.map((row, ri) => <tr key={rowKey ? rowKey(row, ri) : ri} {...onRow?.(row, ri)}>
              {columns.map((c, ci) => <td key={c.key ?? ci}
                className={[c.className, c.cellClassName?.(row, ri)].filter(Boolean).join(' ') || undefined}
                style={c.cellStyle?.(row, ri)}
                title={c.cellTitle?.(row, ri)}>
                {c.render ? c.render(row, ri) : String((row as Record<string, unknown>)[c.key ?? ''] ?? '')}
              </td>)}
            </tr>)}
        </tbody>
      </table>
    </div>
  )
}
