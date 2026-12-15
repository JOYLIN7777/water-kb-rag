/**
 * 剪贴板复制（文字 + 图片）与图片 Blob 处理。
 * 从 IndexPage 抽离：Chrome clipboard.write 限制多，集中在此处理并保留注释。
 */
import { message } from 'antd'
import { logger } from '@/lib/logger'

/** data URL → Blob（atob 直接解码，避免 fetch 的跨域/MIME 丢失问题） */
export function dataUrlToBlob(dataUrl: string): Blob {
  const [head, b64] = dataUrl.split(',')
  const mime = head.match(/data:([^;]+)/)?.[1] || 'image/png'
  const bin = atob(b64 || '')
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
  return new Blob([bytes], { type: mime })
}

/**
 * data URL 转 PNG blob：Chrome 的 clipboard.write 只稳定接受 image/png，
 * 附图压缩后是 image/jpeg，直接写会报 "Type image/jpeg no"，必须先转 PNG。
 */
export async function dataUrlToPngBlob(dataUrl: string): Promise<Blob> {
  const img = await new Promise<HTMLImageElement>((resolve, reject) => {
    const im = new Image()
    im.onload = () => resolve(im)
    im.onerror = () => reject(new Error('图片解码失败'))
    im.src = dataUrl
  })
  const c = document.createElement('canvas')
  c.width = img.naturalWidth; c.height = img.naturalHeight
  c.getContext('2d')!.drawImage(img, 0, 0)
  return await new Promise<Blob>((resolve, reject) =>
    c.toBlob(b => b ? resolve(b) : reject(new Error('PNG 转换失败')), 'image/png'))
}

/**
 * 多张图拼成一张：Chrome 的 clipboard.write 一次只接受一个 ClipboardItem，
 * 且同一 MIME 只能放一个值；把多张图横向拼接才能全部带走。
 */
export async function mergeImagesToBlob(dataUrls: string[]): Promise<{ blob: Blob; type: string }> {
  const blobs: Blob[] = []
  for (const u of dataUrls) {
    // 等图片 decode 完再画，否则 canvas 画出来是空的
    await new Promise<void>((resolve, reject) => {
      const probe = new Image()
      probe.onload = () => resolve()
      probe.onerror = () => reject(new Error('图片解码失败'))
      probe.src = u
    })
    blobs.push(dataUrlToBlob(u))
  }
  const canvases = await Promise.all(blobs.map(b => new Promise<HTMLCanvasElement>((resolve, reject) => {
    const img = new Image()
    img.onload = () => {
      const c = document.createElement('canvas')
      c.width = img.naturalWidth; c.height = img.naturalHeight
      c.getContext('2d')!.drawImage(img, 0, 0)
      resolve(c)
    }
    img.onerror = () => reject(new Error('图片加载失败'))
    img.src = URL.createObjectURL(b)
  })))
  const totalW = canvases.reduce((s, c) => s + c.width, 0)
  const maxH = Math.max(...canvases.map(c => c.height))
  const merged = document.createElement('canvas')
  merged.width = totalW; merged.height = maxH
  const ctx = merged.getContext('2d')!
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, totalW, maxH)
  let x = 0
  for (const c of canvases) { ctx.drawImage(c, x, 0); x += c.width }
  const blob = await new Promise<Blob>((resolve, reject) =>
    merged.toBlob(b => b ? resolve(b) : reject(new Error('图片合成失败')), 'image/png'))
  return { blob, type: 'image/png' }
}

/**
 * 复制提问：文字 + 图片一起写入剪贴板。
 * Chrome 实测：clipboard.write 只接受单个 ClipboardItem（多个会报
 * "Support for multiple ClipboardItems is not implemented"），
 * 所以必须把 text/plain 和一张图片放进同一个 Item；多图先拼成一张。
 */
export async function copyWithImages(text: string, images?: string[]) {
  text = text.replace(/\uE000/g, '')   // 去掉图片位置占位符，不复制到剪贴板
  const hasImages = !!images?.length
  try {
    if (hasImages && typeof ClipboardItem !== 'undefined' && navigator.clipboard?.write) {
      let imgBlob: Blob
      if (images!.length === 1) {
        // 单图也必须转 PNG：附图压缩后是 JPEG，Chrome clipboard 不接受 image/jpeg
        imgBlob = await dataUrlToPngBlob(images![0])
      } else {
        const merged = await mergeImagesToBlob(images!)
        imgBlob = merged.blob
      }
      const imgType = 'image/png'   // Chrome clipboard.write 只稳定支持 PNG
      // 单个 ClipboardItem，同时放文字和图片（实测可行）
      const item = new ClipboardItem({
        'text/plain': new Blob([text], { type: 'text/plain' }),
        [imgType]: imgBlob
      })
      await navigator.clipboard.write([item])
      message.success(`提问和 ${images!.length} 张图片已复制`)
      return
    }
    await navigator.clipboard.writeText(text)
    message.success(hasImages ? '提问已复制（当前浏览器不支持复制图片）' : '提问已复制')
  } catch (e) {
    const detail = e instanceof Error ? e.message : String(e)
    logger.warn('复制图片失败：', detail)
    try {
      await navigator.clipboard.writeText(text)
      message.warning('图片复制失败（' + detail.slice(0, 60) + '），已复制文字')
    } catch {
      message.error('复制失败，请检查浏览器剪贴板权限')
    }
  }
}

/** 复制回答文本（回答本身一般无图片，保留简单实现） */
export async function copyAnswer(text: string) {
  try { await navigator.clipboard.writeText(text); message.success('回答已复制') }
  catch { message.error('复制失败') }
}
