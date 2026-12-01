/** 上下文窗口标准档位（tokens）：模型设置与问答页悬浮卡片共用 */
export const CONTEXT_WINDOW_OPTIONS = [32000, 64000, 128000, 256000, 512000, 960000] as const

/** 格式化为 K/M 显示 */
export function formatWindow(n: number): string {
  return n >= 1000000 ? (n / 1000000) + 'M' : Math.round(n / 1000) + 'K'
}
