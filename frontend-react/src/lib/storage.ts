/**
 * localStorage 安全封装：隐私模式/企业禁用存储时不抛异常、不白屏。
 * 存储失败只影响偏好，不影响主流程。
 */
export const safeGet = (key: string): string | null => {
  try { return localStorage.getItem(key) } catch { return null }
}

export const safeSet = (key: string, value: string): void => {
  try { localStorage.setItem(key, value) } catch { /* 存储不可用：忽略 */ }
}

export const safeRemove = (key: string): void => {
  try { localStorage.removeItem(key) } catch { /* 同上 */ }
}
