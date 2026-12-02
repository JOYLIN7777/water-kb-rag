/** 弹框宽度分档：对齐旧版 modal-box 的 460 / 560(md) / 680(wide) / 820(分片预览) */
import { useRef, useState } from 'react'
import { Modal } from 'antd'
import type { ModalProps } from 'antd'

/** 旧版四档宽度（px） */
export const MODAL_W = { sm: 460, md: 560, wide: 680, chunk: 820 } as const
export type ModalSize = keyof typeof MODAL_W

type Props = ModalProps & { size?: ModalSize }

/**
 * 后台/问答统一弹框。
 *
 * <p>宽度通过 CSS 变量 --wb-modal-w 传给 .ant-modal（adapt.css 里用 !important 消费），
 * 避免依赖 AntD 内联 width 与自定义样式的加载顺序。</p>
 *
 * <p>内置确定防重：创建类接口非幂等，双击会重复提交。onOk 返回 Promise 时自动等待，
 * 期间确定按钮 loading 且拒绝再次触发。</p>
 */
export default function WbModal({ size = 'sm', style, cancelText, cancelButtonProps, onOk, okButtonProps, ...rest }: Props) {
  const [submitting, setSubmitting] = useState(false)
  const busyRef = useRef(false)
  const hideCancel = cancelText === null

  const handleOk = async () => {
    if (busyRef.current) return
    busyRef.current = true
    setSubmitting(true)
    try {
      await onOk?.(undefined as unknown as Parameters<NonNullable<Props['onOk']>>[0])
    } finally {
      busyRef.current = false
      setSubmitting(false)
    }
  }

  return (
    <Modal
      {...rest}
      onOk={handleOk}
      okButtonProps={{ ...(okButtonProps as object), loading: submitting, disabled: submitting }}
      cancelText={cancelText as string | undefined}
      cancelButtonProps={hideCancel
        ? { ...(cancelButtonProps || {}), style: { display: 'none' } }
        : cancelButtonProps}
      style={{ ['--wb-modal-w' as string]: `min(${MODAL_W[size]}px, 92vw)`, ...(style as object) }}
    />
  )
}
